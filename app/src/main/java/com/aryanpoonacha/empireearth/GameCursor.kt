package com.aryanpoonacha.empireearth

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Empire Earth reads a relative DirectInput mouse and draws its own cursor, so an X pointer position means nothing
 * to it. The cursor itself is a pair of floats in game-window pixels: `Empire Earth.exe` 2.00 keeps a pointer to
 * the cursor object at 0x9197a8 and the position at +4. Writing them through /proc/PID/mem puts the cursor exactly
 * under the finger. Box64 maps the 32-bit game at its own addresses, so the same offsets hold on the phone.
 * [pan] moves the game's camera the same way.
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

    /**
     * Moves the map with the fingers by [dx], [dy] game-window pixels. The game's own grab scroll moves in jumps of several
     * pixels, at most about 26 a second. It stays in charge ([Pan.NO], nothing changed) when no match is open, when the game
     * moves the camera by itself, and close to the ground, where it also follows the hills.
     */
    fun pan(dx: Float, dy: Float, gameWidth: Int): Pan {
        val f = mem ?: return Pan.NO
        return runCatching {
            f.seek(CAMERA + 0x78); val b = ByteArray(0x87); f.readFully(b)      // +0x78 .. +0xfe
            val c = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            fun at(offset: Int) = offset - 0x78
            val follows = c.getInt(at(0xd0)) != 0 || c.getInt(at(0xd4)) != 0 || c.getFloat(at(0xc4)) != NO_TARGET
            if (follows || c.getInt(at(0xf4)) == 3 || c.get(at(0xfe)) != 0.toByte()) return Pan.NO
            f.seek(SCRIPTED); if (f.read() != 0) return Pan.NO
            if (c.getFloat(at(0xe0)) * EYE_DISTANCE < 10) return Pan.NO
            if (c.getFloat(at(0xd8)) < 1) return Pan.LATER                      // gliding to a new zoom or place, some 40 ms
            f.seek(MAP); val map = readInt(f).toLong() and 0xffffffffL
            if (map !in 0x10000L..0x7fff0000L) return Pan.NO
            f.seek(map + 0xcac); val size = Float.fromBits(readInt(f))
            val (x, z) = moveCamera(
                c.getFloat(at(0x78)), c.getFloat(at(0x7c)), c.getFloat(at(0x84)), c.getFloat(at(0x94)),
                c.getFloat(at(0xa8)), c.getFloat(at(0xe0)), size, dx * 800 / gameWidth, dy * 800 / gameWidth) ?: return Pan.NO
            f.seek(CAMERA + 0x78); f.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putFloat(x).putFloat(z).array())
            f.seek(CAMERA + 0xfc); f.write(1)                                   // "the view changed"
            Pan.MOVED
        }.onFailure { detach() }.getOrDefault(Pan.NO)
    }

    enum class Pan { MOVED, LATER, NO }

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

    companion object {
        const val POINTER = 0x9197a8L
        /**
         * The camera: +0x78 the map point it looks at, +0x84 its matrix, +0xc4 a place it flies to, +0xd0 and +0xd4 units it
         * follows, +0xd8 how much of a move is done, +0xe0 the zoom, +0xfc "changed", +0xfe locked.
         */
        private const val CAMERA = 0x918cd0L
        private const val NO_TARGET = -10000f
        private const val EYE_DISTANCE = 20.5f       // tiles, at zoom 1
        private const val SCRIPTED = 0x918ea0L       // set while a scenario moves the camera
        /** Pointer to the map, whose four edges start at +0xca8; the first runs from (size / 2, size). */
        private const val MAP = 0x9183bcL
        private const val PIXELS_PER_TILE = 73.5f    // sideways, 800 pixels wide, zoom 1

        /**
         * The look-at point after the fingers moved [dx], [dy] pixels of an 800-pixel-wide view. [rightX], [rightZ] is the
         * screen's right on the map, [tilt] how much the view shortens the map from top to bottom. The point stays inside
         * the diamond the game allows. Null when the numbers cannot be a match's camera.
         */
        internal fun moveCamera(
            x: Float, z: Float, rightX: Float, rightZ: Float, tilt: Float, zoom: Float, size: Float, dx: Float, dy: Float,
        ): Pair<Float, Float>? {
            if (!(size in 16f..2000f && x in 0f..size && z in 0f..size && zoom in .1f..10f && abs(tilt) in .1f..1f)) return null
            if (!(abs(rightX * rightX + rightZ * rightZ - 1) <= .02f)) return null       // NaN too
            val across = -dx * zoom / PIXELS_PER_TILE; val down = -dy * zoom / PIXELS_PER_TILE / abs(tilt)
            val nx = x + across * rightX + down * rightZ; val nz = z + across * rightZ - down * rightX
            val sum = (nx + nz).coerceIn(size / 2, size * 3 / 2); val difference = (nx - nz).coerceIn(-size / 2, size / 2)
            return (sum + difference) / 2 to (sum - difference) / 2
        }
    }
}
