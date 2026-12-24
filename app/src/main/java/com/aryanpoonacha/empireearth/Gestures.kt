package com.aryanpoonacha.empireearth

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln

/** What a gesture asks the game to do, in game-window pixels. */
sealed interface Action {
    data class Point(val x: Float, val y: Float) : Action          // put the cursor here
    data class Press(val button: Int, val down: Boolean) : Action
    data class Click(val button: Int) : Action                     // at the cursor
    data class Pan(val dx: Float, val dy: Float) : Action           // fingers moved by dx,dy
    data object PanEnd : Action
    data class Zoom(val steps: Int) : Action                       // > 0 zooms in
}

/**
 * Touch to RTS mouse, direct-touch style:
 *  - tap: left click where the finger is (select, press a button)
 *  - touch and hold: right click there (move, gather, attack, set a rally point)
 *  - drag one finger: left-button drag (box select)
 *  - two fingers: drag to pan the map, pinch to zoom, quick two-finger tap = right click
 * Pure logic: coordinates come in already mapped to game pixels; time in milliseconds.
 */
class Gestures(private val slop: Float, private val emit: (Action) -> Unit, private val haptic: () -> Unit = {}) {
    companion object {
        const val HOLD_MS = 420L
        const val TWO_FINGER_TAP_MS = 280L
        const val ZOOM_STEP = 0.18           // log-span change per wheel notch
    }

    private enum class State { IDLE, PENDING, DRAGGING, HELD, TWO, DONE }

    private var state = State.IDLE
    private val points = LinkedHashMap<Int, FloatArray>()     // pointer id -> x, y
    private var startX = 0f; private var startY = 0f; private var startT = 0L
    private var twoStartT = 0L
    private var lastCx = 0f; private var lastCy = 0f
    private var zoomBase = 0.0
    private var panned = false; private var zoomed = false

    val idle get() = state == State.IDLE

    fun down(id: Int, x: Float, y: Float, t: Long) {
        points[id] = floatArrayOf(x, y)
        when (state) {
            State.IDLE -> {
                state = State.PENDING; startX = x; startY = y; startT = t
                emit(Action.Point(x, y))
            }
            State.PENDING, State.DRAGGING -> {
                if (state == State.DRAGGING) emit(Action.Press(1, false))
                beginTwo(t)
            }
            else -> {}
        }
    }

    fun move(id: Int, x: Float, y: Float, t: Long) {
        val p = points[id] ?: return
        p[0] = x; p[1] = y
        when (state) {
            State.PENDING -> if (hypot(x - startX, y - startY) > slop) {
                state = State.DRAGGING
                emit(Action.Press(1, true)); emit(Action.Point(x, y))
            }
            State.DRAGGING -> emit(Action.Point(x, y))
            else -> {}
        }
    }

    /** Call after [move] was called for every finger of one touch event: two fingers only make sense together. */
    fun moved() { if (state == State.TWO) two() }

    fun up(id: Int, x: Float, y: Float, t: Long) {
        points[id]?.let { it[0] = x; it[1] = y }
        when (state) {
            State.PENDING -> emit(Action.Click(1))
            State.DRAGGING -> { emit(Action.Point(x, y)); emit(Action.Press(1, false)) }
            State.TWO -> {
                if (panned) emit(Action.PanEnd)
                else if (!zoomed && t - twoStartT <= TWO_FINGER_TAP_MS) {
                    emit(Action.Point(startX, startY)); emit(Action.Click(3))
                }
                state = State.DONE
            }
            else -> {}
        }
        points.remove(id)
        if (points.isEmpty()) state = State.IDLE
        else if (state != State.IDLE && state != State.TWO) state = State.DONE
    }

    /** Lets a still finger turn into a right click; call regularly while touching. */
    fun tick(t: Long) {
        if (state == State.PENDING && t - startT >= HOLD_MS) {
            state = State.HELD; haptic(); emit(Action.Click(3))
        }
    }

    fun cancel() {
        if (state == State.DRAGGING) emit(Action.Press(1, false))
        if (state == State.TWO && panned) emit(Action.PanEnd)
        points.clear(); state = State.IDLE
    }

    private fun beginTwo(t: Long) {
        state = State.TWO; twoStartT = t; panned = false; zoomed = false
        val (cx, cy, span) = centroid()
        lastCx = cx; lastCy = cy; zoomBase = ln(span.toDouble().coerceAtLeast(1.0))
    }

    private fun two() {
        val (cx, cy, span) = centroid()
        val dx = cx - lastCx; val dy = cy - lastCy
        if (panned || hypot(dx, dy) > slop) {
            if (!panned) { panned = true }
            emit(Action.Pan(dx, dy)); lastCx = cx; lastCy = cy
        }
        val z = ln(span.toDouble().coerceAtLeast(1.0)) - zoomBase
        if (abs(z) >= ZOOM_STEP) {
            val steps = (z / ZOOM_STEP).toInt()
            zoomed = true; emit(Action.Zoom(steps)); zoomBase += steps * ZOOM_STEP
        }
    }

    private fun centroid(): Triple<Float, Float, Float> {
        val ps = points.values.take(2)
        if (ps.size < 2) return Triple(ps[0][0], ps[0][1], 1f)
        return Triple((ps[0][0] + ps[1][0]) / 2, (ps[0][1] + ps[1][1]) / 2, hypot(ps[0][0] - ps[1][0], ps[0][1] - ps[1][1]))
    }
}
