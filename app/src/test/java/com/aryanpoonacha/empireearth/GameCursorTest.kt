package com.aryanpoonacha.empireearth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Numbers measured in a match on a 116-tile map at 800x600. */
class GameCursorTest {
    private val r = .7071f
    private fun move(x: Float, z: Float, dx: Float, dy: Float, zoom: Float = 1f, tilt: Float = -.574f, size: Float = 116f) =
        GameCursor.moveCamera(x, z, r, r, tilt, zoom, size, dx, dy)
    private fun check(x: Float, z: Float, p: Pair<Float, Float>?) { assertEquals(x, p!!.first, .03f); assertEquals(z, p.second, .03f) }

    @Test fun theMapFollowsTheFingers() {
        check(55f, 26f, move(54f, 25f, -103.9f, 0f))                                  // one tile in x and z moved the picture 103 px left
        check(55f, 24f, move(54f, 25f, 0f, -59.7f))                                   // and 57 to 60 px up
        check(54.7f, 25.7f, move(54f, 25f, -103.9f, 0f, zoom = .7f, tilt = -.438f))   // closer: fewer tiles for the same finger way
    }

    @Test fun theViewStaysInsideTheGamesOwnLimits() {
        check(29f, 29f, move(30f, 30f, 9000f, 0f)); check(87f, 87f, move(80f, 80f, -9000f, 0f))
        check(58f, 116f, move(50f, 100f, -9000f, 9000f)); check(116f, 58f, move(100f, 50f, -9000f, -9000f))
    }

    @Test fun numbersThatAreNotAMatchsCameraChangeNothing() {
        assertNull(move(54f, 25f, 1f, 1f, size = 0f)); assertNull(move(-1f, 25f, 1f, 1f)); assertNull(move(54f, 25f, 1f, 1f, zoom = Float.NaN))
        assertNull(GameCursor.moveCamera(54f, 25f, Float.NaN, r, -.574f, 1f, 116f, 1f, 1f))
    }
}
