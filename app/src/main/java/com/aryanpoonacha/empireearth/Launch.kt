package com.aryanpoonacha.empireearth

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.io.RandomAccessFile

internal object Launch {
    /** Wine's desktop exits with 0 even when the game in it crashed; only its log tells. */
    fun crashed(dirs: Dirs) = runCatching {
        File(dirs.logs, "game.log").useLines { lines -> lines.any { "wine: Unhandled" in it || ":err:seh:NtRaiseException" in it } }
    }.getOrDefault(false)

    fun failure(ready: Boolean, quit: Boolean, code: Int?, error: Throwable?, denied: Boolean, crashed: Boolean = false): String? = when {
        quit -> null
        error != null -> "${error.javaClass.name}: ${error.message.orEmpty().take(1024)}"
        !ready && denied -> "Android denied /proc access to the game cursor"
        !ready -> "Game exited before input was ready"
        code != 0 || crashed -> "Game exited unexpectedly"
        else -> null
    }

    fun memory(context: Context) = ActivityManager.MemoryInfo().also {
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(it)
    }

    fun report(context: Context, phase: String, code: Int? = null): String {
        val ram = memory(context)
        return "$phase\nEmpire Earth ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n" +
            "${Build.MANUFACTURER} ${Build.MODEL}, ${Build.SUPPORTED_ABIS.joinToString()}, API ${Build.VERSION.SDK_INT}\n" +
            "RAM ${ram.totalMem shr 20} MiB total, ${ram.availMem shr 20} MiB available\n" +
            "Storage ${context.filesDir.usableSpace shr 20} MiB free; exit code: ${code ?: "unknown"}"
    }

    private fun tail(dirs: Dirs, name: String) = runCatching {
        RandomAccessFile(File(dirs.logs, name), "r").use { file ->
            val size = file.length()
            val bytes = ByteArray(minOf(size, 4096).toInt())
            file.seek(size - bytes.size); file.readFully(bytes)
            String(bytes, Charsets.UTF_8).trimEnd().lines().takeLast(20).joinToString("\n")
        }
    }.getOrDefault("unavailable")

    fun logs(dirs: Dirs) = listOf("xvfb.log", "gpu.log", "game.log").joinToString("") { "\n\n$it:\n${tail(dirs, it)}" }

    fun save(dirs: Dirs, text: String) {
        runCatching {
            val temp = File(dirs.files, ".launch.tmp")
            temp.writeText(text)
            check(temp.renameTo(dirs.launchDiag)) { "Cannot save launch details" }
        }.onFailure { Log.w("EE", "Cannot save launch details", it) }
    }

    fun consume(dirs: Dirs): String? {
        val text = runCatching { dirs.launchDiag.readText() }.getOrNull() ?: return null
        dirs.launchDiag.delete()
        return if (text.startsWith("Interrupted:")) text + logs(dirs) else text
    }
}
