package com.aryanpoonacha.empireearth

import org.junit.Assert.assertEquals
import org.junit.Test

class GesturesTest {
    private val actions = mutableListOf<Action>()
    private var buzzed = 0
    private val g = Gestures(slop = 10f, emit = { actions += it }, haptic = { buzzed++ })

    @Test fun tapClicksWhereTheFingerIs() {
        g.down(0, 100f, 200f, 0); g.up(0, 101f, 201f, 90)
        assertEquals(listOf(Action.Point(100f, 200f), Action.Click(1)), actions)
    }

    @Test fun holdingStillRightClicksOnceWithHaptics() {
        g.down(0, 50f, 60f, 0); g.tick(200); g.tick(Gestures.HOLD_MS); g.tick(Gestures.HOLD_MS + 100); g.up(0, 50f, 60f, 900)
        assertEquals(listOf(Action.Point(50f, 60f), Action.Click(3)), actions)
        assertEquals(1, buzzed)
    }

    @Test fun dragBoxSelectsWithTheLeftButton() {
        g.down(0, 10f, 10f, 0); g.move(0, 40f, 30f, 50); g.move(0, 80f, 70f, 100); g.tick(Gestures.HOLD_MS + 1); g.up(0, 90f, 80f, 600)
        assertEquals(listOf(Action.Point(10f, 10f), Action.Press(1, true), Action.Point(40f, 30f), Action.Point(80f, 70f),
            Action.Point(90f, 80f), Action.Press(1, false)), actions)
    }

    @Test fun quickTwoFingerTapRightClicksAtTheFirstFinger() {
        g.down(0, 100f, 100f, 0); g.down(1, 200f, 100f, 30); g.up(1, 200f, 100f, 150); g.up(0, 100f, 100f, 160)
        assertEquals(listOf(Action.Point(100f, 100f), Action.Point(100f, 100f), Action.Click(3)), actions)
    }

    @Test fun twoFingerDragPansAndEnds() {
        g.down(0, 100f, 100f, 0); g.down(1, 200f, 100f, 10)
        g.move(0, 130f, 100f, 50); g.move(1, 230f, 100f, 50); g.moved()
        g.up(0, 130f, 100f, 400); g.up(1, 230f, 100f, 410)
        assertEquals(Action.Point(100f, 100f), actions.first())
        val pans = actions.filterIsInstance<Action.Pan>()
        assertEquals(30f, pans.sumOf { it.dx.toDouble() }.toFloat(), 0.01f)
        assertEquals(Action.PanEnd, actions.last())
        assertEquals(0, actions.count { it is Action.Click || it is Action.Zoom })
    }

    @Test fun pinchOutZoomsIn() {
        g.down(0, 100f, 100f, 0); g.down(1, 120f, 100f, 10)
        g.move(1, 160f, 100f, 60); g.move(0, 60f, 100f, 60); g.moved()
        g.up(0, 60f, 100f, 400); g.up(1, 160f, 100f, 400)
        val zoom = actions.filterIsInstance<Action.Zoom>().sumOf { it.steps }
        assert(zoom > 0) { "zoom $zoom" }
        assertEquals(0, actions.count { it is Action.Click })
    }

    @Test fun secondFingerEndsADrag() {
        g.down(0, 10f, 10f, 0); g.move(0, 50f, 10f, 40); g.down(1, 200f, 200f, 80)
        assertEquals(Action.Press(1, false), actions.last())
        g.cancel()
        assert(g.idle)
    }
}
