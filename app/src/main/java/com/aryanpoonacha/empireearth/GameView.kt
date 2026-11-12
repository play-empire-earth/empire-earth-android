package com.aryanpoonacha.empireearth

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Shows the game: Xvfb keeps its screen in an XWD file (`-fbdir`), which is mapped here and uploaded as a texture
 * about 30 times a second, cropped to the game's window and letterboxed at 4:3. Touch goes to [Gestures].
 */
@SuppressLint("ViewConstructor")
open class GameView(context: Context, private val framebuffer: File, private val input: GameInput) : GLSurfaceView(context) {
    private val renderer = Renderer()
    private val gestures = Gestures(slop = 14f * resources.displayMetrics.density / 1.8f, emit = input::post,
        haptic = { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) })

    // Where the game is drawn inside this view, in view pixels.
    @Volatile private var left = 0f; @Volatile private var top = 0f; @Volatile private var scale = 1f

    private val ticker = object : Runnable {
        override fun run() {
            requestRender()
            gestures.tick(SystemClock.uptimeMillis())
            postDelayed(this, 33)
        }
    }

    init {
        setEGLContextClientVersion(2)
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
        isFocusable = true; isFocusableInTouchMode = true
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); post(ticker) }
    override fun onDetachedFromWindow() { removeCallbacks(ticker); super.onDetachedFromWindow() }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = e.actionIndex
        fun gx(k: Int) = (e.getX(k) - left) / scale
        fun gy(k: Int) = (e.getY(k) - top) / scale
        val t = SystemClock.uptimeMillis()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> gestures.down(e.getPointerId(i), gx(i), gy(i), t)
            MotionEvent.ACTION_MOVE -> for (k in 0 until e.pointerCount) gestures.move(e.getPointerId(k), gx(k), gy(k), t)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> gestures.up(e.getPointerId(i), gx(i), gy(i), t)
            MotionEvent.ACTION_CANCEL -> gestures.cancel()
        }
        return true
    }

    private inner class Renderer : GLSurfaceView.Renderer {
        private var program = 0
        private var texture = 0
        private var map: MappedByteBuffer? = null
        private var mappedInode = 0L
        private var frames = 0
        private var fbWidth = 0; private var fbHeight = 0; private var pixels = 0
        private var viewW = 1; private var viewH = 1
        private val quad = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            program = link(
                "attribute vec2 p; attribute vec2 t; varying vec2 v; void main(){ v=t; gl_Position=vec4(p,0.,1.); }",
                // X keeps pixels as B,G,R,X bytes; uploaded as RGBA they arrive swapped.
                "precision mediump float; varying vec2 v; uniform sampler2D s; void main(){ gl_FragColor=vec4(texture2D(s,v).bgr,1.); }")
            val ids = IntArray(1); GLES20.glGenTextures(1, ids, 0); texture = ids[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
            for ((k, v) in listOf(GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR,
                GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE))
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, k, v)
            map = null; fbWidth = 0
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            viewW = width; viewH = height; GLES20.glViewport(0, 0, width, height)
        }

        override fun onDrawFrame(gl: GL10?) {
            GLES20.glClearColor(0f, 0f, 0f, 1f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            // Every Xvfb start writes a new file; a map of the previous one would show a frozen picture.
            if (map != null && ++frames % 30 == 0 && inode() != mappedInode) map = null
            val m = map ?: open() ?: return
            val cw = input.gameWidth.coerceAtMost(fbWidth); val ch = input.gameHeight.coerceAtMost(fbHeight)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
            m.position(pixels)
            GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, fbWidth, ch, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, m)

            // Fit cw x ch into the view, centred.
            val s = minOf(viewW.toFloat() / cw, viewH.toFloat() / ch)
            val w = cw * s; val h = ch * s
            left = (viewW - w) / 2; top = (viewH - h) / 2; scale = s
            val x0 = -w / viewW; val y0 = h / viewH
            val u = cw.toFloat() / fbWidth; val v = ch.toFloat() / fbHeight
            quad.clear()
            quad.put(floatArrayOf(x0, y0, 0f, 0f, -x0, y0, u, 0f, x0, -y0, 0f, v, -x0, -y0, u, v)).position(0)
            GLES20.glUseProgram(program)
            val p = GLES20.glGetAttribLocation(program, "p"); val t = GLES20.glGetAttribLocation(program, "t")
            quad.position(0); GLES20.glVertexAttribPointer(p, 2, GLES20.GL_FLOAT, false, 16, quad); GLES20.glEnableVertexAttribArray(p)
            quad.position(2); GLES20.glVertexAttribPointer(t, 2, GLES20.GL_FLOAT, false, 16, quad); GLES20.glEnableVertexAttribArray(t)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        /** Maps the XWD file once Xvfb has written it; reads the header for size and pixel offset. */
        private fun open(): MappedByteBuffer? {
            if (framebuffer.length() < 100) return null
            mappedInode = inode()
            val m = RandomAccessFile(framebuffer, "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()) }
            m.order(ByteOrder.BIG_ENDIAN)
            val header = m.getInt(0); fbWidth = m.getInt(16); fbHeight = m.getInt(20)
            val bytesPerLine = m.getInt(48); val colors = m.getInt(76)
            if (bytesPerLine != fbWidth * 4) return null            // 24-bit depth is stored as 32-bit pixels
            pixels = header + colors * 12
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, fbWidth, fbHeight, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            map = m
            return m
        }

        private fun inode() = runCatching { android.system.Os.stat(framebuffer.path).st_ino }.getOrDefault(0L)

        private fun link(vs: String, fs: String): Int {
            fun shader(type: Int, src: String) = GLES20.glCreateShader(type).also { GLES20.glShaderSource(it, src); GLES20.glCompileShader(it) }
            return GLES20.glCreateProgram().also {
                GLES20.glAttachShader(it, shader(GLES20.GL_VERTEX_SHADER, vs))
                GLES20.glAttachShader(it, shader(GLES20.GL_FRAGMENT_SHADER, fs))
                GLES20.glBindAttribLocation(it, 0, "p"); GLES20.glBindAttribLocation(it, 1, "t")
                GLES20.glLinkProgram(it)
            }
        }
    }
}
