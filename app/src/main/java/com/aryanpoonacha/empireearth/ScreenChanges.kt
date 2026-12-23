package com.aryanpoonacha.empireearth

import java.io.IOException

/** Calls [changed] on its own thread whenever the X screen has new contents; costs nothing while the picture stands still. */
internal class ScreenChanges(socketPath: String, private val changed: () -> Unit) {
    private val x = XClient(socketPath)
    @Volatile private var closed = false

    private val thread = Thread({
        while (!closed) {
            try { x.connect(); if (!closed) x.watchScreen(changed) } catch (_: IOException) { }
            x.close()
            try { Thread.sleep(500) } catch (_: InterruptedException) { }      // the display is still starting, or gone
        }
    }, "ee-screen").apply { start() }

    fun close() { closed = true; x.close(); thread.interrupt() }
}
