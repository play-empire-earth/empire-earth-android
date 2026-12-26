package com.aryanpoonacha.empireearth

import android.app.Application
import android.content.Context
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.util.concurrent.TimeUnit

/** Where everything lives inside the app's private storage. */
class Dirs internal constructor(val files: File, cache: File, val nativeLibs: File) {
    constructor(context: Context) : this(context.filesDir, context.cacheDir, File(context.applicationInfo.nativeLibraryDir))
    val rootfs = File(files, "rootfs")
    val ee = File(files, "ee")                    // mounted at /ee inside the rootfs
    val prefix = File(ee, "prefix")
    val game = File(prefix, "drive_c/Empire Earth")
    val launchDiag = File(files, "last-failure.txt")
    val frames = File(ee, "fb")
    val home = File(ee, "home")
    val logs = File(ee, "logs")
    val tmp = File(files, "x")                    // mounted at /tmp; short, because X socket paths are length-limited
    val parts = File(cache, "parts").apply { mkdirs() }
    val prootTmp = File(cache, "proot")
    val xSocket = File(tmp, ".X11-unix/X${Session.DISPLAY}")
    val framebuffer = File(frames, "Xvfb_screen0")
    val gpuState = File(files, "gpu-state")
    private val markers = File(files, "installed").apply { mkdirs() }

    val destinations = mapOf("runtime" to rootfs, "prefix" to prefix, "game" to game)

    fun verify(id: String, dir: File = destinations.getValue(id)) {
        val paths = when (id) {
            "runtime" -> listOf("usr/bin/Xvfb", "opt/ee/run-box64", "opt/ee/box64",
                "opt/ee/lib/ld-linux-aarch64.so.1", "opt/wine/bin/wine")
            "prefix" -> listOf("user.reg")
            "game" -> listOf("Empire Earth.exe")
            else -> error("Unknown pack: $id")
        }
        for (path in paths) {
            val file = File(dir, path)
            check(file.isFile && file.length() > 0 && file.canRead()) { "Missing or unreadable $path" }
            if (id == "runtime") check(file.canExecute()) { "$path is not executable" }
        }
        if (id == "game") check(File(dir, "redist").isDirectory) { "Missing redist/" }
    }

    fun installed(id: String): String? = runCatching {
        val marker = File(markers, id)
        if (marker.length() != 64L) return null
        verify(id)
        marker.readText().takeIf { sha -> sha.all { it in 'a'..'f' || it in '0'..'9' } }
    }.getOrNull()
    fun markInstalled(id: String, sha: String) = File(markers, id).writeText(sha)
    val ready get() = destinations.keys.all { installed(it) != null }
}

/**
 * Runs the original game: proot (from the APK's native libraries) enters the Ubuntu arm64 rootfs, where Xvfb
 * provides the display and Box64 runs Wine and `Empire Earth.exe` in a Wine virtual desktop.
 *
 * Four settings decide whether it works at all (docs/HOW-IT-WORKS.md): the virtual desktop, an audio output
 * device (ALSA into [GameAudio]'s FIFO), BOX64_DYNAREC_X87DOUBLE=1 and the game's music option off.
 */
class Session(private val context: Application, private val dirs: Dirs) {
    companion object {
        const val DISPLAY = 94
        const val WIDTH = 1024
        const val HEIGHT = 768

        internal val BASE_ENV = mapOf(
            "PATH" to "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "HOME" to "/ee/home", "TMPDIR" to "/tmp", "LANG" to "C.UTF-8",
            "DISPLAY" to ":$DISPLAY", "XDG_RUNTIME_DIR" to "/tmp", "XDG_CACHE_HOME" to "/ee/home/.cache",
            "FONTCONFIG_PATH" to "/etc/fonts",
            "GALLIUM_DRIVER" to "llvmpipe", "LIBGL_DRIVERS_PATH" to "/usr/lib/aarch64-linux-gnu/dri",
            // Two glibc arenas cut native RSS (~30-54 MiB) across child processes.
            "MALLOC_ARENA_MAX" to "2",
            // OpenGL only: skips loading a second LLVM for Vulkan (about 400 MB).
            "VK_DRIVER_FILES" to "/dev/null", "VK_ICD_FILENAMES" to "/dev/null",
            "BOX64_LOG" to "0", "BOX64_LD_LIBRARY_PATH" to "/opt/ee/x86_64",
            // x87 must be emulated with doubles: the float shortcut leaves the whole 3D world black.
            "BOX64_DYNAREC_X87DOUBLE" to "1",
            "BOX64_DYNAREC_FASTROUND" to "0", "BOX64_DYNAREC_FASTNAN" to "0", "BOX64_X87_NO80BITS" to "0",
            "WINEPREFIX" to "/ee/prefix", "WINEDEBUG" to "-all,err+all",
            "WINEDLLOVERRIDES" to "ddraw,wined3d=b;winemenubuilder.exe,mscoree,mshtml,iexplore.exe=d",
        )

        // Drawing is the slowest part of a frame, so llvmpipe gets every core; its own count misses parked ones.
        internal fun env(cores: Int) = BASE_ENV + ("LP_NUM_THREADS" to "$cores")

        /**
         * The cores for everything but drawing: those faster than the slowest, because the game's threads hand
         * work to each other all the time and that is slow on the slow ones. All of them where fewer than four are
         * faster: with the game on two fast cores a match took almost twice as long to load.
         */
        internal fun fastCores(speeds: List<Int?>): Long {
            val slowest = speeds.minOf { it ?: 0 }
            val fast = speeds.indices.filter { slowest > 0 && speeds[it]!! > slowest }
            return (if (fast.size >= 4) fast else speeds.indices.toList()).fold(0L) { mask, core -> mask or (1L shl core) }
        }

        /** Our builds of three Wine files (tools/wine), kept in the APK so that a fix needs no new runtime pack. */
        private val WINE_FILES = listOf("bin/wineserver", "lib/wine/i386-windows/ddraw.dll", "lib/wine/i386-windows/wined3d.dll")
            .map { "opt/wine/$it" }
    }

    val audio = GameAudio(File(dirs.tmp, "snd"))
    private var xvfb: Process? = null
    private var game: Process? = null
    @Volatile var exitCode: Int? = null; private set
    @Volatile var crashed = false; private set

    @Volatile var quitting = false; private set
    @Volatile var ready = false; private set
    @Volatile var procDenied = false; private set
    @Volatile private var ended = false
    private val gpuLog = File(dirs.logs, "gpu.log")
    private val graphics = Graphics(dirs)
    private val cores = Runtime.getRuntime().availableProcessors()
    private val fastCores = java.lang.Long.toHexString(fastCores(List(cores) {
        runCatching { File("/sys/devices/system/cpu/cpu$it/cpufreq/cpuinfo_max_freq").readText().trim().toInt() }.getOrNull()
    }))
    private val runtimeEnv by lazy { env(cores) + ("EE_CORES" to fastCores) }
    @Volatile private var onGpu = false

    @Synchronized fun quit() {
        quitting = true
        dirs.launchDiag.delete()
    }

    @Synchronized fun end(failed: Boolean) {
        ended = true
        graphics.end(when {
            ready -> !failed
            quitting || procDenied -> null          // the player left early, or the phone hides the cursor: not the GPU's doing
            else -> false
        })
    }

    @Synchronized private fun phase(name: String) {
        if (!quitting && !ended) Launch.save(dirs, Launch.report(context, "Interrupted: $name"))
    }

    @Synchronized fun inputStatus(attached: Boolean, denied: Boolean) {
        if (ended || ready || quitting) return
        if (attached) {
            ready = true
            graphics.ready()
            if (!onGpu) spreadDrawing()
            dirs.launchDiag.delete()
        } else if (denied && !procDenied) phase("Android denied /proc access to the game cursor")
        procDenied = denied
    }

    private fun proot(fakeRoot: Boolean, workdir: String, vararg command: String, gpu: Boolean = false): ProcessBuilder {
        // While the app is in the background Android may allow it slow cores only; then this fails and the start goes on.
        val args = mutableListOf("/system/bin/sh", "-c", "/system/bin/taskset -p $fastCores \$\$ >/dev/null 2>&1; exec \"\$@\"", "sh",
            File(dirs.nativeLibs, "libproot.so").path, "--kill-on-exit")
        if (fakeRoot) args += "-0"
        args += listOf("-r", dirs.rootfs.path, "-b", "/dev", "-b", "/proc", "-b", "/sys",
            "-b", "${dirs.ee.path}:/ee", "-b", "${dirs.tmp.path}:/tmp")
        if (gpu) args += listOf("-b", "${dirs.nativeLibs.path}:${Graphics.MOUNT}")
        args += listOf("-w", workdir)
        args += command
        val pb = ProcessBuilder(args)
        val env = pb.environment()
        env.clear()
        env["PROOT_LOADER"] = File(dirs.nativeLibs, "libproot-loader.so").path
        env["PROOT_TMP_DIR"] = dirs.prootTmp.path
        env.putAll(runtimeEnv)
        if (gpu) env.putAll(Graphics.GPU_ENV)
        return pb
    }

    /** Starts the display and the game; returns once both processes exist. */
    private fun start() {
        phase("preparing runtime and display")
        for (name in listOf("libproot.so", "libproot-loader.so")) {
            val file = File(dirs.nativeLibs, name)
            check(file.isFile && file.length() > 0 && file.canExecute()) { "Missing or non-executable $name" }
        }
        dirs.destinations.keys.forEach { dirs.verify(it) }
        killChildren()
        check(!quitting)
        listOf(dirs.frames, dirs.home, dirs.logs, dirs.prootTmp, File(dirs.tmp, ".X11-unix")).forEach { it.mkdirs() }
        Os.chmod(File(dirs.tmp, ".X11-unix").path, "1777".toInt(8))
        dirs.xSocket.delete(); File(dirs.tmp, ".X$DISPLAY-lock").delete(); dirs.framebuffer.delete()
        Campaigns.install(dirs.game, context.assets.open("campaigns.tsv").bufferedReader().use { it.readText() })
        musicOff()
        servicesOff()
        File(dirs.rootfs, "etc/asound.conf").writeText(GameAudio.ASOUND)
        WINE_FILES.forEach(::installWineFile)
        audio.start()
        xvfb = proot(true, "/ee", "/usr/bin/Xvfb", ":$DISPLAY", "-screen", "0", "${WIDTH}x${HEIGHT}x24", "-nolisten", "tcp",
            "-nolock", "-fp", "built-ins", "-fbdir", "/ee/fb")
            .redirectErrorStream(true).redirectOutput(File(dirs.logs, "xvfb.log")).start()
        val deadline = SystemClock.elapsedRealtime() + 60_000
        val display = XClient(dirs.xSocket.path)
        while (true) {
            check(!quitting)
            check(xvfb!!.isAlive) { "the display did not start; see ${dirs.logs}/xvfb.log" }
            check(SystemClock.elapsedRealtime() < deadline) { "the display did not respond in time" }
            if (dirs.xSocket.exists() && runCatching { display.connect() }.also { display.close() }.isSuccess) break
            Thread.sleep(100)
        }
        check(!quitting && xvfb!!.isAlive) { "the display exited during startup" }
        exitCode = null
        phase("testing the GPU")
        gpuLog.writeText("Not tried: no Adreno GPU, switched off, or it failed before")
        onGpu = Graphics.available(dirs) && graphics.begin(::gpuWorks)
        check(!quitting)
        phase("launching game")
        // Without a virtual desktop the game finds no usable display mode and crashes before the menu. The full path
        // keeps Wine from starting explorer through start.exe, which would stay in memory as long as the game.
        game = proot(false, "/ee/prefix/drive_c/Empire Earth", "/opt/ee/run-box64", "/opt/wine/bin/wine", "C:\\windows\\explorer.exe", "/desktop=EE,${WIDTH}x$HEIGHT",
            "C:\\Empire Earth\\Empire Earth.exe", gpu = onGpu)
            .redirectErrorStream(true).redirectOutput(File(dirs.logs, "game.log")).start()
    }

    /** Draws a test picture on the GPU in the game's own environment; its one-line verdict goes to gpu.log. */
    private fun gpuWorks(): Boolean {
        for ((name, text) in Graphics.MANIFESTS) File(dirs.ee, name).writeText(text)
        val probe = proot(false, "/ee", Graphics.PROBE_PATH, gpu = true).redirectErrorStream(true).redirectOutput(gpuLog).start()
        // It ends itself after 15 s. If even that fails it is stuck in the driver: give up this start, which ends every
        // process, rather than run the game beside it. The next start then uses the CPU.
        val deadline = SystemClock.elapsedRealtime() + 30_000
        while (!probe.waitFor(100, TimeUnit.MILLISECONDS)) {
            check(!quitting)
            check(SystemClock.elapsedRealtime() < deadline) { "The GPU test did not finish. The next start draws on the CPU." }
        }
        return probe.exitValue() == 0
    }

    /** Blocks until the game exits, then takes the display down with it. */
    fun run(): Int {
        try {
            start()
            val process = checkNotNull(game)
            while (!process.waitFor(250, TimeUnit.MILLISECONDS)) {
                if (quitting) return -1
                check(xvfb?.isAlive == true) { "the display exited unexpectedly" }
            }
            crashed = Launch.crashed(dirs)
            return process.exitValue().also { exitCode = it }
        } finally { stopAll() }
    }

    private fun installWineFile(path: String) {
        val ours = context.assets.open("rootfs/$path").use { it.readBytes() }
        val target = File(dirs.rootfs, path)
        if (target.isFile && target.readBytes().contentEquals(ours)) return
        // Box64 would run its old translation of a new file that happens to have the same length.
        File(dirs.home, ".cache/box64").deleteRecursively()
        val temp = File(target.path + ".new")
        temp.writeBytes(ours)
        Os.chmod(temp.path, "755".toInt(8))
        check(temp.renameTo(target)) { "Cannot install $path" }
    }

    /**
     * Under Box64, Wine's DirectMusic releases the game's music performance twice a few minutes into a match
     * (page fault in dmime performance_Release), so the game's own "Music Enabled" option stays off. The game
     * writes its options back on exit, so this runs before every start, while Wine is not running.
     */
    private fun musicOff() = editRegistry("user.reg") {
        it.replace("\"Music Enabled\"=dword:00000001", "\"Music Enabled\"=dword:00000000")
    }

    /** Wine starts these with every program; the game needs none of them. Each is a process or two of its own. */
    private fun servicesOff() = editRegistry("system.reg", ::disableServices)

    private fun editRegistry(name: String, edit: (String) -> String) {
        val reg = File(dirs.prefix, name)
        check(reg.isFile && reg.canRead() && reg.length() > 0) { "Missing or empty $name" }
        val text = reg.readText(Charsets.ISO_8859_1)
        val fixed = edit(text)
        if (fixed != text) {
            val tmp = File(dirs.prefix, "$name.new")
            tmp.writeText(fixed, Charsets.ISO_8859_1)
            check(tmp.renameTo(reg)) { "Cannot update $name" }
        }
    }

    /** Ends the game and everything it started: every process of this app except the app itself. */
    private fun stopAll() {
        try { if (quitting) saveTranslations(); killChildren() } finally {
            game?.destroyForcibly(); xvfb?.destroyForcibly()
            xvfb = null; game = null
            audio.stop()
        }
    }

    /**
     * Box64 writes the code it translated to its cache when a program exits by itself or gets SIGQUIT, never on
     * SIGTERM. Without this the next start translates the game and Wine's Direct3D all over again.
     */
    private fun saveTranslations() {
        val game = gameProcess() ?: return
        runCatching { Os.kill(game.name.toInt(), OsConstants.SIGQUIT) }
        val deadline = SystemClock.elapsedRealtime() + 5_000
        while (runsGame(game) && SystemClock.elapsedRealtime() < deadline) Thread.sleep(50)
    }

    /**
     * Our wineserver keeps the game on [fastCores] (docs/HOW-IT-WORKS.md). llvmpipe's drawing threads inherit that, but
     * they gain from every core.
     */
    private fun spreadDrawing() {
        val all = java.lang.Long.toHexString((1L shl cores) - 1)
        File(gameProcess() ?: return, "task").listFiles()?.forEach { thread ->
            runCatching {
                if (File(thread, "comm").readText().startsWith("llvmpipe-"))
                    ProcessBuilder("/system/bin/taskset", "-p", all, thread.name).start().waitFor()
            }
        }
    }

    private fun gameProcess() = File("/proc").listFiles { f -> f.name.all(Char::isDigit) }?.firstOrNull(::runsGame)

    /** Only the game itself maps its program file; Wine's helpers just name it. A process that has ended maps nothing. */
    private fun runsGame(process: File) = runCatching {
        Os.stat(process.path).st_uid == Os.getuid() && File(process, "maps").readText().contains("/Empire Earth.exe")
    }.getOrDefault(false)

    private fun killChildren() {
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
    }
}

private val UNUSED_SERVICE = Regex("""(\\\\Services\\\\(?:Eventlog|PlugPlay|NDIS|nsiproxy)\][^\[]*?"Start"=dword:)0000000[0-3]""")

/** Sets the start type of the services in system.reg that a game does not need to 4, "disabled". */
internal fun disableServices(registry: String) = UNUSED_SERVICE.replace(registry, "$1" + "00000004")
