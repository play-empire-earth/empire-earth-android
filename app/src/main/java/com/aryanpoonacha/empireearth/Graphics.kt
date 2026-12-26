package com.aryanpoonacha.empireearth

import java.io.File

/**
 * Chooses how each start draws: on the phone's Adreno GPU (Mesa zink on Turnip, talking to /dev/kgsl-3d0) or on the
 * CPU (Mesa llvmpipe), which works everywhere. The GPU is used only after tools/gpu/probe.c has drawn a test picture
 * in this runtime and read the right pixels back from the screen.
 *
 * A start on the GPU that fails the test, ends in a crash or never reaches the game makes the next start use the CPU. The
 * GPU then gets one more chance, because the game can also crash by itself; a second failure keeps the CPU until the next
 * update. So a phone without a working GPU stops paying for the test after two starts.
 * The player can switch either way on the first screen, for what no test sees: a wrong or frozen picture.
 */
internal class Graphics(private val state: File, private val version: String) {
    constructor(dirs: Dirs) : this(dirs.gpuState, BuildConfig.VERSION_CODE.toString())

    companion object {
        private const val DEVICE = "/dev/kgsl-3d0"
        /** Where the driver from tools/gpu, packed as the APK's native libraries, appears inside the rootfs. */
        const val MOUNT = "/opt/ee/gpu"
        private const val PROBE = "libgpu-probe.so"
        const val PROBE_PATH = "$MOUNT/$PROBE"

        fun available(dirs: Dirs) = File(DEVICE).exists() && File(dirs.nativeLibs, PROBE).canExecute()

        private fun manifest(library: String) =
            """{"file_format_version": "1.0.0", "ICD": {"library_path": "$MOUNT/$library", "api_version": "1.3.0"}}"""

        /** The files that point GLVND and the Vulkan loader at the driver. */
        val MANIFESTS = mapOf("gpu-egl.json" to manifest("libEGL_mesa.so"), "gpu-vulkan.json" to manifest("libvulkan_freedreno.so"))

        val GPU_ENV = mapOf(
            "GALLIUM_DRIVER" to "zink", "MESA_LOADER_DRIVER_OVERRIDE" to "zink",
            "__EGL_VENDOR_LIBRARY_FILENAMES" to "/ee/gpu-egl.json",
            "VK_DRIVER_FILES" to "/ee/gpu-vulkan.json", "VK_ICD_FILENAMES" to "/ee/gpu-vulkan.json",
            // Xvfb has no DRI3 and Android no System V shared memory: finished frames are copied over the X socket.
            // Without LIBGL_KOPPER_DRI2 or "sw", frames are drawn but never reach the window.
            "LIBGL_KOPPER_DRI2" to "1", "MESA_VK_WSI_DEBUG" to "sw,noshm",
        )
    }

    private enum class Trust { FULL, SKIP_ONCE, LAST_CHANCE, NONE }

    private var trust: Trust
        get() = runCatching { state.readText().split(' ') }.getOrNull()
            ?.takeIf { it.size == 2 && it[0] == version }
            ?.let { saved -> Trust.entries.find { it.name == saved[1] } } ?: Trust.FULL
        set(value) { if (value == Trust.FULL) state.delete() else state.writeText("$version $value") }

    private var before: Trust? = null       // set while a GPU start is in progress

    var enabled: Boolean
        get() = trust != Trust.NONE
        set(on) { trust = if (on) Trust.FULL else Trust.NONE }

    /** Decides this start. [works] runs the self-test. */
    fun begin(works: () -> Boolean): Boolean {
        val now = trust
        if (now == Trust.SKIP_ONCE) trust = Trust.LAST_CHANCE
        if (now == Trust.SKIP_ONCE || now == Trust.NONE) return false
        before = now
        failed()                             // stands if the test fails, or the app or the phone dies before the game is up
        if (works()) return true
        before = null
        return false
    }

    /** The game reached its menu, so an app that Android ends from here on says nothing about the GPU. */
    fun ready() { before?.let { trust = it } }

    /** [worked] is null when the game ended for a reason that says nothing about the GPU. */
    fun end(worked: Boolean?) {
        val start = before ?: return
        when (worked) { true -> trust = Trust.FULL; false -> failed(); null -> trust = start }
        before = null
    }

    private fun failed() { trust = if (before == Trust.FULL) Trust.SKIP_ONCE else Trust.NONE }
}
