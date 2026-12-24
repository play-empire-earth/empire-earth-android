package com.aryanpoonacha.empireearth

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import java.io.File
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Shows the game: Xvfb keeps its screen in an XWD file (`-fbdir`), which is read here and uploaded as a texture
 * whenever [ScreenChanges] reports a new picture (at most once per display refresh), cropped to the game's window and
 * letterboxed at 4:3. Touch goes to [Gestures].
 */
@SuppressLint("ViewConstructor")
open class GameView(context: Context, private val framebuffer: File, private val input: GameInput, private val xSocket: String) :
    GLSurfaceView(context) {
    private val renderer = Renderer()
    private val gestures = Gestures(slop = 14f * resources.displayMetrics.density / 1.8f, emit = input::post,
        haptic = { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) })

    // Where the game is drawn inside this view, in view pixels.
    @Volatile private var left = 0f; @Volatile private var top = 0f; @Volatile private var scale = 1f

    private val holdCheck = Runnable { gestures.tick(SystemClock.uptimeMillis()) }
    private var changes: ScreenChanges? = null

    init {
        setEGLContextClientVersion(2)
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
        input.onResize = ::requestRender
        isFocusable = true; isFocusableInTouchMode = true
    }

    override fun onResume() {
        super.onResume()
        if (changes == null) changes = ScreenChanges(xSocket, ::requestRender)
    }

    override fun onPause() {
        changes?.close(); changes = null
        removeCallbacks(holdCheck); gestures.cancel()
        super.onPause(); renderer.close()
    }

    override fun onDetachedFromWindow() { removeCallbacks(holdCheck); gestures.cancel(); super.onDetachedFromWindow(); renderer.close() }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = e.actionIndex
        fun gx(k: Int) = (e.getX(k) - left) / scale
        fun gy(k: Int) = (e.getY(k) - top) / scale
        val t = SystemClock.uptimeMillis()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                gestures.down(e.getPointerId(i), gx(i), gy(i), t)
                removeCallbacks(holdCheck); postDelayed(holdCheck, Gestures.HOLD_MS)
            }
            MotionEvent.ACTION_MOVE -> {
                for (k in 0 until e.pointerCount) gestures.move(e.getPointerId(k), gx(k), gy(k), t)
                gestures.moved()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> gestures.up(e.getPointerId(i), gx(i), gy(i), t)
            MotionEvent.ACTION_CANCEL -> gestures.cancel()
        }
        return true
    }

    private inner class Renderer : GLSurfaceView.Renderer {
        private var program = 0
        private var texture = 0
        private var file: FileDescriptor? = null
        private var inode = 0L
        private val header = ByteBuffer.allocateDirect(100).order(ByteOrder.BIG_ENDIAN)
        private var frame = ByteBuffer.allocateDirect(0)
        private var fbWidth = 0; private var fbHeight = 0; private var pixels = 0
        private var viewW = 1; private var viewH = 1
        private var cropW = 0; private var cropH = 0
        private val vertices = FloatArray(16)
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
            close(); fbWidth = 0
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            if (width != viewW || height != viewH) cropW = 0
            viewW = width; viewH = height; GLES20.glViewport(0, 0, width, height)
        }

        override fun onDrawFrame(gl: GL10?) {
            GLES20.glClearColor(0f, 0f, 0f, 1f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            if (viewW <= 0 || viewH <= 0) return
            // Every Xvfb start writes a new file; reading the previous one would show a frozen picture.
            try {
                if (file != null && Os.stat(framebuffer.path).st_ino != inode) close()
                if (file == null && !open()) { close(); return }
                val cw = input.gameWidth.coerceIn(1, fbWidth); val ch = input.gameHeight.coerceIn(1, fbHeight)
                val bytes = fbWidth * 4 * ch
                frame.clear(); frame.limit(bytes)
                if (Os.pread(file!!, frame, pixels.toLong()) != bytes) { close(); return }
                if (cw != cropW || ch != cropH) fit(cw, ch)
            } catch (_: Exception) { close(); return }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
            frame.position(0)
            GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, fbWidth, cropH, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, frame)
            GLES20.glUseProgram(program)
            quad.position(0); GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 16, quad); GLES20.glEnableVertexAttribArray(0)
            quad.position(2); GLES20.glVertexAttribPointer(1, 2, GLES20.GL_FLOAT, false, 16, quad); GLES20.glEnableVertexAttribArray(1)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        private fun fit(cw: Int, ch: Int) {
            // Fit cw x ch into the view, centred.
            cropW = cw; cropH = ch
            val s = minOf(viewW.toFloat() / cw, viewH.toFloat() / ch)
            val w = cw * s; val h = ch * s
            left = (viewW - w) / 2; top = (viewH - h) / 2; scale = s
            val x0 = -w / viewW; val y0 = h / viewH
            val u = cw.toFloat() / fbWidth; val v = ch.toFloat() / fbHeight
            vertices[0] = x0; vertices[1] = y0
            vertices[4] = -x0; vertices[5] = y0; vertices[6] = u
            vertices[8] = x0; vertices[9] = -y0; vertices[11] = v
            vertices[12] = -x0; vertices[13] = -y0; vertices[14] = u; vertices[15] = v
            quad.clear(); quad.put(vertices).position(0)
        }

        /** Opens the XWD file once Xvfb has written it; reads the header for size and pixel offset. */
        private fun open(): Boolean {
            if (framebuffer.length() < 100) return false
            val fd = Os.open(framebuffer.path, OsConstants.O_RDONLY, 0)
            file = fd
            val stat = Os.fstat(fd)
            header.clear()
            if (Os.pread(fd, header, 0) != 100) return false
            pixels = pixelOffset(header, stat.st_size) ?: return false
            inode = stat.st_ino
            val width = header.getInt(16); val height = header.getInt(20)
            if (width != fbWidth || height != fbHeight) {
                val size = width * height * 4
                if (frame.capacity() < size) frame = ByteBuffer.allocateDirect(size)
                fbWidth = width; fbHeight = height; cropW = 0
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, width, height, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            }
            return true
        }

        fun close() {
            file?.let { runCatching { Os.close(it) } }
            file = null
        }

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

internal fun pixelOffset(header: ByteBuffer, capacity: Long): Int? {
    if (header.limit() < 100) return null
    val size = header.getInt(0); val width = header.getInt(16); val height = header.getInt(20)
    val stride = header.getInt(48); val colors = header.getInt(76)
    if (size < 100 || width !in 1..4096 || height !in 1..4096 || colors < 0) return null
    if (stride != width * 4) return null            // 24-bit depth is stored as 32-bit pixels
    val offset = size + colors * 12L
    if (offset + stride.toLong() * height > minOf(capacity, Int.MAX_VALUE.toLong())) return null
    return offset.toInt()
}
