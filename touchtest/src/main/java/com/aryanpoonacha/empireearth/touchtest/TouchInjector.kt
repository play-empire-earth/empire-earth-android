package com.aryanpoonacha.empireearth.touchtest

import android.app.Instrumentation
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent

/**
 * Real multi-finger touch for on-device checks (adb's `input` has one finger only). Injects through the system input
 * pipeline in screen coordinates:
 *   am instrument -w -e gesture pan -e args "x1,y1,x2,y2,dx,dy" com.aryanpoonacha.empireearth.touchtest/.TouchInjector
 *   gesture pinch: args "cx,cy,d0,d1"   gesture tap2: args "x1,y1,x2,y2"
 */
class TouchInjector : Instrumentation() {
    private var args = Bundle()

    override fun onCreate(arguments: Bundle) { args = arguments; start() }

    override fun onStart() {
        val a = args.getString("args", "").split(',').filter { it.isNotBlank() }.map { it.toFloat() }
        when (args.getString("gesture")) {
            "pan" -> twoFingers(a[0], a[1], a[2], a[3]) { f -> floatArrayOf(a[0] + a[4] * f, a[1] + a[5] * f, a[2] + a[4] * f, a[3] + a[5] * f) }
            "pinch" -> twoFingers(a[0] - a[2] / 2, a[1], a[0] + a[2] / 2, a[1]) { f ->
                val d = a[2] + (a[3] - a[2]) * f; floatArrayOf(a[0] - d / 2, a[1], a[0] + d / 2, a[1])
            }
            "tap2" -> twoFingers(a[0], a[1], a[2], a[3], steps = 0) { floatArrayOf(a[0], a[1], a[2], a[3]) }
        }
        finish(0, Bundle())
    }

    private fun twoFingers(x1: Float, y1: Float, x2: Float, y2: Float, steps: Int = 24, at: (Float) -> FloatArray) {
        val down = SystemClock.uptimeMillis()
        val props = Array(2) { MotionEvent.PointerProperties().apply { id = it; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        fun send(action: Int, p: FloatArray) {
            val coords = Array(2) { MotionEvent.PointerCoords().apply { x = p[2 * it]; y = p[2 * it + 1]; pressure = 1f; size = 1f } }
            val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 2, props, coords, 0, 0, 1f, 1f, 0, 0,
                InputDevice.SOURCE_TOUCHSCREEN, 0)
            uiAutomation.injectInputEvent(e, true); e.recycle()
        }
        fun one(action: Int, x: Float, y: Float) {
            val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            e.source = InputDevice.SOURCE_TOUCHSCREEN; uiAutomation.injectInputEvent(e, true); e.recycle()
        }
        one(MotionEvent.ACTION_DOWN, x1, y1)
        val start = floatArrayOf(x1, y1, x2, y2)
        send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), start)
        var last = start
        for (i in 1..steps) { SystemClock.sleep(16); last = at(i.toFloat() / steps); send(MotionEvent.ACTION_MOVE, last) }
        SystemClock.sleep(if (steps == 0) 60 else 120)
        send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), last)
        val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, last[0], last[1], 0)
        e.source = InputDevice.SOURCE_TOUCHSCREEN; uiAutomation.injectInputEvent(e, true); e.recycle()
    }
}
