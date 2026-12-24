package com.aryanpoonacha.empireearth

import android.net.LocalSocket
import android.net.LocalSocketAddress
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A minimal X11 client over the display's Unix socket: XTEST input (buttons, keys, pointer motion), the window
 * queries that find the game's window inside the Wine desktop, and DAMAGE screen changes. Not thread-safe:
 * [GameInput] owns one for input, [ScreenChanges] another.
 */
class XClient(private val socketPath: String) {
    private companion object {
        const val SETTLE_MS = 4L
        val SYNC = byteArrayOf(43, 0, 1, 0)                                                                 // GetInputFocus
    }

    private var socket: LocalSocket? = null
    private lateinit var input: InputStream
    private lateinit var output: OutputStream
    private var root = 0
    private var resourceBase = 0
    var screenWidth = 0; private set
    var screenHeight = 0; private set
    private var xtest = 0

    val connected get() = socket != null

    fun connect() {
        val s = LocalSocket(LocalSocket.SOCKET_STREAM)
        socket = s
        try {
            s.connect(LocalSocketAddress(socketPath, LocalSocketAddress.Namespace.FILESYSTEM))
            s.soTimeout = 2000
            input = s.inputStream; output = s.outputStream
            output.write(le(12).put(0x6c).put(0).putShort(11).putShort(0).putShort(0).putShort(0).putShort(0).array())
            val head = read(8)
            if (head[0].toInt() != 1) throw IOException("X connection refused")
            val setup = ByteBuffer.wrap(read(u16(head, 6) * 4)).order(ByteOrder.LITTLE_ENDIAN)
            resourceBase = setup.getInt(4)
            val vendorLength = setup.getShort(16).toInt() and 0xffff
            val formats = setup.get(21).toInt() and 0xff
            val at = 32 + (vendorLength + 3) / 4 * 4 + 8 * formats
            root = setup.getInt(at)
            screenWidth = setup.getShort(at + 20).toInt() and 0xffff
            screenHeight = setup.getShort(at + 22).toInt() and 0xffff
            xtest = extension("XTEST").first
        } catch (e: IOException) { close(); throw e }
    }

    fun close() {
        socket?.let { runCatching { it.shutdownInput() }; runCatching { it.close() } }      // shutdown wakes a blocked read
        socket = null
    }

    /** Major opcode and first event of an X extension. */
    private fun extension(name: String): Pair<Int, Int> {
        val padded = (name.length + 3) / 4 * 4
        output.write(le(8 + padded).put(98).put(0).putShort((2 + padded / 4).toShort()).putShort(name.length.toShort()).putShort(0)
            .put(name.toByteArray()).array())
        val reply = reply()
        if (reply[8].toInt() == 0) throw IOException("the display has no $name")
        return (reply[9].toInt() and 0xff) to (reply[10].toInt() and 0xff)
    }

    /**
     * Blocks forever, calling [changed] once for each finished picture; ends by [close] or an IOException. The GPU
     * driver sends a frame in several pieces over a few milliseconds, so a picture counts as finished when nothing was
     * drawn for [SETTLE_MS], or after three such waits if drawing never pauses.
     */
    fun watchScreen(changed: () -> Unit) {
        val (damage, event) = extension("DAMAGE")
        output.write(le(12).put(damage.toByte()).put(0).putShort(3).putInt(1).putInt(1).array())            // QueryVersion
        reply()
        output.write(le(16).put(damage.toByte()).put(1).putShort(4).putInt(resourceBase).putInt(root)
            .put(3).put(ByteArray(3)).array())                                                              // Create, NonEmpty
        socket?.soTimeout = 0
        val rearm = le(16).put(damage.toByte()).put(3).putShort(4).putInt(resourceBase).putInt(0).putInt(0).array()  // Subtract
        changed()                                       // whatever was drawn before this watch began
        while (true) {
            while (true) when (read(32)[0].toInt() and 0x7f) { event -> break; 0 -> throw IOException("X refused to watch the screen") }
            var waits = 0
            do {
                output.write(rearm)
                Thread.sleep(SETTLE_MS)
                output.write(SYNC)                          // its reply comes after every notification so far
                var drawn = false
                while (true) when (read(32)[0].toInt() and 0x7f) { event -> drawn = true; 1 -> break; 0 -> throw IOException("X refused to watch the screen") }
                if (!drawn || ++waits % 3 == 0) changed()
            } while (drawn)
        }
    }

    // XTEST FakeInput types: 2 key press, 3 key release, 4 button press, 5 button release, 6 motion.
    fun button(button: Int, down: Boolean) = fake(if (down) 4 else 5, button)
    fun key(keycode: Int, down: Boolean) = fake(if (down) 2 else 3, keycode)
    fun moveBy(dx: Int, dy: Int) = fake(6, 1, dx, dy)
    fun moveTo(x: Int, y: Int) = fake(6, 0, x, y)

    private fun fake(type: Int, detail: Int, x: Int = 0, y: Int = 0) {
        output.write(le(36).put(xtest.toByte()).put(2).putShort(9).put(type.toByte()).put(detail.toByte()).putShort(0)
            .putInt(0).putInt(0).put(ByteArray(8)).putShort(x.toShort()).putShort(y.toShort()).put(ByteArray(8)).array())
    }

    /** Round trip (GetInputFocus), so everything sent so far has been processed. */
    fun sync() { output.write(SYNC); if (reply()[0].toInt() != 1) throw IOException("X refused a request") }

    /** Size of the game's window inside the Wine desktop, else the desktop's or the screen's. */
    fun gameSize(): Pair<Int, Int> {
        val desk = top(root)
        val game = desk?.let { top(it.first) }
        val found = game ?: desk
        return if (found != null) found.second to found.third else screenWidth to screenHeight
    }

    private fun top(parent: Int): Triple<Int, Int, Int>? {
        val tree = ask(15, parent) ?: return null
        val n = u16(tree, 16)
        var found: Triple<Int, Int, Int>? = null
        for (i in 0 until n) {
            val win = ByteBuffer.wrap(tree, 32 + 4 * i, 4).order(ByteOrder.LITTLE_ENDIAN).int
            val attr = ask(3, win) ?: continue
            val geo = ask(14, win) ?: continue
            if (attr[26].toInt() != 2) continue                     // not viewable
            val g = ByteBuffer.wrap(geo).order(ByteOrder.LITTLE_ENDIAN)
            val x = g.getShort(12).toInt(); val y = g.getShort(14).toInt()
            val w = g.getShort(16).toInt() and 0xffff; val h = g.getShort(18).toInt() and 0xffff
            // The game's own window is the smallest full-size one; Wine sometimes stacks a desktop-sized one above it.
            if (x == 0 && y == 0 && w >= 640 && h >= 480 && (found == null || w * h < found.second * found.third)) found = Triple(win, w, h)
        }
        return found
    }

    /** A one-window request; null on an X error (the window went away). */
    private fun ask(opcode: Int, window: Int): ByteArray? {
        output.write(le(8).put(opcode.toByte()).put(0).putShort(2).putInt(window).array())
        val r = reply()
        if (r[0].toInt() != 1) return null
        val extra = ByteBuffer.wrap(r, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
        return if (extra == 0) r else r + read(extra * 4)
    }

    /**
     * The next reply (1) or error (0). The server also sends events nobody asked for: the first key press of a session
     * brings two MappingNotify. Taken for replies, they gave the wrong window size, and the game was drawn too small.
     */
    private fun reply(): ByteArray {
        while (true) { val r = read(32); if (r[0].toInt() and 0x7f <= 1) return r }
    }

    private fun read(n: Int): ByteArray {
        val b = ByteArray(n); var got = 0
        while (got < n) { val r = input.read(b, got, n - got); if (r < 0) throw IOException("X closed"); got += r }
        return b
    }

    private fun le(n: Int) = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)
    private fun u16(b: ByteArray, at: Int) = (b[at].toInt() and 0xff) or ((b[at + 1].toInt() and 0xff) shl 8)
}
