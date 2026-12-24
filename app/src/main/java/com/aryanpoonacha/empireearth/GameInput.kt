package com.aryanpoonacha.empireearth

import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log

/**
 * Carries out [Action]s and key presses on one background thread: the cursor goes through [GameCursor], buttons
 * and keys through XTEST. Also polls the game window's size for the view's crop.
 */
class GameInput(socketPath: String) {
    companion object {
        private const val TAG = "EEInput"
        private const val CLICK_MS = 110L        // the game samples the buttons once per frame
        private const val SETTLE_MS = 80L        // let a frame see the new cursor before pressing
        private const val EDGE = 3f              // keep the cursor off the edge, where the map scrolls by itself
        // Pixels of X pointer motion per game pixel of finger motion while the middle button grabs the map.
        private const val PAN_GAIN = 0.24f
    }

    private val thread = HandlerThread("ee-input").apply { start() }
    private val handler = Handler(thread.looper)
    private val x = XClient(socketPath)
    private val cursor = GameCursor()

    @Volatile var gameWidth = Session.WIDTH; private set
    @Volatile var gameHeight = Session.HEIGHT; private set
    @Volatile var onResize: () -> Unit = {}
    /** True once the game's cursor is found: the game is up and touch lands exactly. */
    @Volatile var ready = false; private set
    val procDenied get() = cursor.procDenied

    private var lastX = 0f; private var lastY = 0f
    private var pointedAt = 0L
    private var panning = false
    private var panRestX = 0f; private var panRestY = 0f
    private var panX = 0f; private var panY = 0f
    private var waitingX = 0f; private var waitingY = 0f        // finger motion the camera could not take yet
    private var pointerX = 0; private var pointerY = 0
    private var nextAttach = 0L

    init { handler.post(::poll) }

    fun post(a: Action) { handler.post { safely { run(a) } } }
    fun key(code: Int, down: Boolean) { handler.post { safely { connected(); x.key(code, down); x.sync() } } }
    fun tap(code: Int) { handler.post { safely { connected(); x.key(code, true); x.sync(); SystemClock.sleep(CLICK_MS); x.key(code, false); x.sync() } } }

    fun close() { handler.post { cursor.detach(); x.close(); thread.quitSafely() } }

    private fun poll() {
        safely {
            connected()
            val (w, h) = x.gameSize()
            if (w != gameWidth || h != gameHeight) { gameWidth = w; gameHeight = h; onResize() }
            val now = SystemClock.uptimeMillis()
            if (!cursor.attached && now >= nextAttach) { nextAttach = now + 2000; cursor.attach() }
            ready = cursor.attached && cursor.get() != null
            GameService.session?.inputStatus(ready, procDenied)
        }
        handler.postDelayed(::poll, 1000)
    }

    private fun connected() {
        if (!x.connected) {
            x.connect()
            pointerX = x.screenWidth / 2; pointerY = x.screenHeight / 2
        }
    }

    private fun run(a: Action) {
        connected()
        when (a) {
            is Action.Point -> point(a.x, a.y)
            is Action.Press -> { settle(); x.button(a.button, a.down); x.sync() }
            is Action.Click -> {
                settle(); x.button(a.button, true); x.sync()
                SystemClock.sleep(CLICK_MS)
                x.button(a.button, false); x.sync()
            }
            is Action.Zoom -> repeat(kotlin.math.abs(a.steps)) {
                val b = if (a.steps > 0) 4 else 5
                x.button(b, true); x.button(b, false); x.sync(); SystemClock.sleep(40)
            }
            is Action.Pan -> pan(a.dx, a.dy)
            Action.PanEnd -> {
                waitingX = 0f; waitingY = 0f
                if (panning) {
                    x.button(2, false); x.sync(); panning = false
                    point(panRestX, panRestY)               // the grab also moved the cursor; put it back
                }
            }
        }
    }

    private fun point(px: Float, py: Float) {
        lastX = px.coerceIn(EDGE, gameWidth - 1 - EDGE); lastY = py.coerceIn(EDGE, gameHeight - 1 - EDGE)
        if (!cursor.set(lastX, lastY) && SystemClock.uptimeMillis() >= nextAttach) {
            nextAttach = SystemClock.uptimeMillis() + 2000
            if (cursor.attach()) cursor.set(lastX, lastY)
        }
        pointedAt = SystemClock.uptimeMillis()
    }

    private fun settle() {
        val wait = pointedAt + SETTLE_MS - SystemClock.uptimeMillis()
        if (wait > 0) SystemClock.sleep(wait)
    }

    /** Moves the camera itself, else uses the game's "grab scroll": the map follows the mouse while the middle button is held. */
    private fun pan(fingerX: Float, fingerY: Float) {
        val dx = fingerX + waitingX; val dy = fingerY + waitingY
        waitingX = 0f; waitingY = 0f
        if (!panning) when (cursor.pan(dx, dy, gameWidth)) {
            GameCursor.Pan.MOVED -> return
            GameCursor.Pan.LATER -> { waitingX = dx; waitingY = dy; return }
            GameCursor.Pan.NO -> {}
        }
        if (!panning) {
            panRestX = lastX; panRestY = lastY; panX = 0f; panY = 0f
            recentre(); x.button(2, true); x.sync(); panning = true
        }
        panX -= dx * PAN_GAIN; panY -= dy * PAN_GAIN
        val mx = panX.toInt(); val my = panY.toInt()
        if (mx == 0 && my == 0) return
        panX -= mx; panY -= my
        val margin = 40
        if (pointerX + mx !in margin until x.screenWidth - margin || pointerY + my !in margin until x.screenHeight - margin) {
            x.button(2, false); x.sync(); recentre(); x.button(2, true); x.sync()
        }
        x.moveBy(mx, my); x.sync(); pointerX += mx; pointerY += my
    }

    private fun recentre() {
        pointerX = x.screenWidth / 2; pointerY = x.screenHeight / 2
        x.moveTo(pointerX, pointerY); x.sync()
    }

    private inline fun safely(block: () -> Unit) {
        try { block() } catch (e: Exception) {
            Log.w(TAG, "input: ${e.message}"); x.close(); ready = false
        }
    }
}
