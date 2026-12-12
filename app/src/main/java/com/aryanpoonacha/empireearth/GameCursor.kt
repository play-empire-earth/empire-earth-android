package com.aryanpoonacha.empireearth

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Empire Earth reads a relative DirectInput mouse and draws its own cursor, so an X pointer position means nothing
 * to it. The cursor itself is a pair of floats in game-window pixels: `Empire Earth.exe` 2.00 keeps a pointer to
 * the cursor object at 0x9197a8 and the position at +4. Writing them through /proc/PID/mem puts the cursor exactly
 * under the finger. Box64 maps the 32-bit game at its own addresses, so the same offsets hold on the phone.
 */
class GameCursor {
    private var mem: RandomAccessFile? = null
    @Volatile var procDenied = false; private set

    val attached get() = mem != null

    /** Finds the game process; false while it is not running yet. */
    fun attach(): Boolean {
        detach()
        val candidates = File("/proc").listFiles { f -> f.name.all(Char::isDigit) } ?: run { procDenied = true; return false }
        var denied = false
        for (p in candidates) {
            if (runCatching { Os.stat(p.path).st_uid }.getOrNull() != Os.getuid()) continue
            val maps = runCatching { File(p, "maps").readText() }.onFailure {
                if (permissionDenied(it) && runCatching { File(p, "cmdline").readText().contains("Empire Earth.exe") }.getOrDefault(false)) denied = true
            }.getOrNull() ?: continue
            if (!maps.contains("/Empire Earth.exe")) continue
            val file = runCatching { RandomAccessFile(File(p, "mem"), "rw") }
                .onFailure { if (permissionDenied(it)) denied = true }.getOrNull() ?: continue
            val obj = runCatching { file.seek(POINTER); readInt(file).toLong() and 0xffffffffL }
                .onFailure { if (permissionDenied(it)) denied = true }.getOrDefault(0)
            if (obj in 0x10000L..0x7fff0000L) { mem = file; procDenied = false; return true }
            file.close()
        }
        procDenied = denied
        return false
    }

    // libcore chains the ErrnoException behind every IOException from open and read.
    private fun permissionDenied(error: Throwable) = generateSequence(error) { it.cause }
        .any { it is ErrnoException && (it.errno == OsConstants.EACCES || it.errno == OsConstants.EPERM) }

    fun detach() { runCatching { mem?.close() }; mem = null }

    fun set(x: Float, y: Float): Boolean {
        val f = mem ?: return false
        return runCatching {
            f.seek(position(f))
            f.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putFloat(x).putFloat(y).array())
        }.onFailure { detach() }.isSuccess
    }

    fun get(): Pair<Float, Float>? {
        val f = mem ?: return null
        return runCatching {
            f.seek(position(f)); val b = ByteArray(8); f.readFully(b)
            val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN); bb.float to bb.float
        }.onFailure { detach() }.getOrNull()
    }

    /** The cursor object can be replaced (menu to match), so follow the pointer every time. */
    private fun position(f: RandomAccessFile): Long {
        f.seek(POINTER)
        val obj = readInt(f).toLong() and 0xffffffffL
        check(obj in 0x10000L..0x7fff0000L) { "no cursor object" }
        return obj + 4
    }

    private fun readInt(f: RandomAccessFile): Int {
        val b = ByteArray(4); f.readFully(b); return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).int
    }

    companion object { const val POINTER = 0x9197a8L }
}
