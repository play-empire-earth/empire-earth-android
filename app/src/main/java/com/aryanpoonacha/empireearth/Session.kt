package com.aryanpoonacha.empireearth

import android.content.Context
import android.system.Os
import android.system.OsConstants
import java.io.File

/** Where everything lives inside the app's private storage. */
class Dirs(context: Context) {
    val campaigns: String = context.assets.open("campaigns.tsv").bufferedReader().use { it.readText() }
    val files: File = context.filesDir
    val nativeLibs = File(context.applicationInfo.nativeLibraryDir)
    val rootfs = File(files, "rootfs")
    val ee = File(files, "ee")                    // mounted at /ee inside the rootfs
    val prefix = File(ee, "prefix")
    val frames = File(ee, "fb")
    val home = File(ee, "home")
    val logs = File(ee, "logs")
    val tmp = File(files, "x")                    // mounted at /tmp; short, because X socket paths are length-limited
    val parts = File(context.cacheDir, "parts").apply { mkdirs() }
    val prootTmp = File(context.cacheDir, "proot")
    val xSocket = File(tmp, ".X11-unix/X${Session.DISPLAY}")
    val framebuffer = File(frames, "Xvfb_screen0")
    private val markers = File(files, "installed").apply { mkdirs() }

    fun installed(id: String): String? = File(markers, id).takeIf { it.exists() }?.readText()
    fun markInstalled(id: String, sha: String) = File(markers, id).writeText(sha)
    val ready get() = listOf("runtime", "prefix", "game").all { installed(it) != null }
}

/**
 * Runs the original game: proot (from the APK's native libraries) enters the Ubuntu arm64 rootfs, where Xvfb
 * provides the display and Box64 runs Wine and `Empire Earth.exe` in a Wine virtual desktop.
 *
 * Four settings decide whether it works at all (docs/HOW-IT-WORKS.md): the virtual desktop, an audio output
 * device (ALSA into [GameAudio]'s FIFO), BOX64_DYNAREC_X87DOUBLE=1 and the game's music option off.
 */
class Session(private val dirs: Dirs) {
    companion object {
        const val DISPLAY = 94
        const val WIDTH = 1024
        const val HEIGHT = 768
    }

    val audio = GameAudio(File(dirs.tmp, "snd"))
    private var xvfb: Process? = null
    private var game: Process? = null
    @Volatile var exitCode: Int? = null; private set

    val running get() = game?.isAlive == true

    private fun proot(fakeRoot: Boolean, workdir: String, vararg command: String): ProcessBuilder {
        val args = mutableListOf(File(dirs.nativeLibs, "libproot.so").path, "--kill-on-exit")
        if (fakeRoot) args += "-0"
        args += listOf("-r", dirs.rootfs.path, "-b", "/dev", "-b", "/proc", "-b", "/sys",
            "-b", "${dirs.ee.path}:/ee", "-b", "${dirs.tmp.path}:/tmp", "-w", workdir)
        args += command
        val pb = ProcessBuilder(args)
        val env = pb.environment()
        env.clear()
        env.putAll(mapOf(
            "PROOT_LOADER" to File(dirs.nativeLibs, "libproot-loader.so").path,
            "PROOT_TMP_DIR" to dirs.prootTmp.path,
            "PATH" to "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "HOME" to "/ee/home", "TMPDIR" to "/tmp", "LANG" to "C.UTF-8",
            "DISPLAY" to ":$DISPLAY", "XDG_RUNTIME_DIR" to "/tmp", "XDG_CACHE_HOME" to "/ee/home/.cache",
            "FONTCONFIG_PATH" to "/etc/fonts",
            "GALLIUM_DRIVER" to "llvmpipe", "LIBGL_DRIVERS_PATH" to "/usr/lib/aarch64-linux-gnu/dri",
            // OpenGL only: skips loading a second LLVM for Vulkan (about 400 MB).
            "VK_DRIVER_FILES" to "/dev/null", "VK_ICD_FILENAMES" to "/dev/null",
            "BOX64_LOG" to "0", "BOX64_LD_LIBRARY_PATH" to "/opt/ee/x86_64",
            // x87 must be emulated with doubles: the float shortcut leaves the whole 3D world black.
            "BOX64_DYNAREC_X87DOUBLE" to "1",
            "BOX64_DYNAREC_FASTROUND" to "0", "BOX64_DYNAREC_FASTNAN" to "0", "BOX64_X87_NO80BITS" to "0",
            "WINEPREFIX" to "/ee/prefix", "WINEDEBUG" to "-all,err+all",
            "WINEDLLOVERRIDES" to "ddraw,wined3d=b;winemenubuilder.exe,mscoree,mshtml,iexplore.exe=d",
        ))
        return pb
    }

    /** Starts the display and the game; returns once both processes exist. */
    fun start() {
        stopAll()
        listOf(dirs.frames, dirs.home, dirs.logs, dirs.prootTmp, File(dirs.tmp, ".X11-unix")).forEach { it.mkdirs() }
        Os.chmod(File(dirs.tmp, ".X11-unix").path, "1777".toInt(8))
        dirs.xSocket.delete(); File(dirs.tmp, ".X$DISPLAY-lock").delete(); dirs.framebuffer.delete()
        Campaigns.install(File(dirs.prefix, "drive_c/Empire Earth"), dirs.campaigns)
        musicOff()
        File(dirs.rootfs, "etc/asound.conf").writeText(GameAudio.ASOUND)
        audio.start()
        xvfb = proot(true, "/ee", "/usr/bin/Xvfb", ":$DISPLAY", "-screen", "0", "${WIDTH}x${HEIGHT}x24", "-nolisten", "tcp",
            "-nolock", "-fp", "built-ins", "-fbdir", "/ee/fb")
            .redirectErrorStream(true).redirectOutput(File(dirs.logs, "xvfb.log")).start()
        val deadline = System.currentTimeMillis() + 60_000
        while (!dirs.xSocket.exists()) {
            check(xvfb!!.isAlive) { "the display did not start; see ${dirs.logs}/xvfb.log" }
            check(System.currentTimeMillis() < deadline) { "the display did not start in time" }
            Thread.sleep(100)
        }
        exitCode = null
        // Without a virtual desktop the game finds no usable display mode and crashes before the menu.
        game = proot(false, "/ee/prefix/drive_c/Empire Earth", "/opt/ee/run-box64", "/opt/wine/bin/wine", "explorer", "/desktop=EE,${WIDTH}x$HEIGHT",
            "C:\\Empire Earth\\Empire Earth.exe")
            .redirectErrorStream(true).redirectOutput(File(dirs.logs, "game.log")).start()
    }

    /** Blocks until the game exits, then takes the display down with it. */
    fun waitForExit(): Int {
        val code = game?.waitFor() ?: -1
        exitCode = code
        stopAll()
        return code
    }

    /**
     * Under Box64, Wine's DirectMusic releases the game's music performance twice a few minutes into a match
     * (page fault in dmime performance_Release), so the game's own "Music Enabled" option stays off. The game
     * writes its options back on exit, so this runs before every start, while Wine is not running.
     */
    private fun musicOff() {
        val reg = File(dirs.prefix, "user.reg")
        val text = reg.readText(Charsets.ISO_8859_1)
        val fixed = text.replace("\"Music Enabled\"=dword:00000001", "\"Music Enabled\"=dword:00000000")
        if (fixed != text) reg.writeText(fixed, Charsets.ISO_8859_1)
    }

    /** Ends the game and everything it started: every process of this app except the app itself. */
    fun stopAll() {
        val me = Os.getpid()
        val uid = Os.getuid()
        repeat(2) { round ->
            File("/proc").listFiles { f -> f.name.all(Char::isDigit) }?.forEach { p ->
                val pid = p.name.toInt()
                if (pid == me) return@forEach
                val owner = runCatching { File(p, "status").readLines().first { it.startsWith("Uid:") }.split(Regex("\\s+"))[1].toInt() }.getOrNull()
                if (owner == uid) runCatching { Os.kill(pid, if (round == 0) OsConstants.SIGTERM else OsConstants.SIGKILL) }
            }
            if (round == 0) Thread.sleep(800)
        }
        xvfb = null; game = null
        audio.stop()
    }
}
