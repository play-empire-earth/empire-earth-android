package com.aryanpoonacha.empireearth

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** The game screen: the picture in the middle, a few keys in the side bars that a 4:3 game leaves on a phone. */
class GameActivity : Activity() {
    private lateinit var dirs: Dirs
    private lateinit var input: GameInput
    private lateinit var view: GameView
    private lateinit var loading: TextView
    private lateinit var readiness: Runnable
    private val onExit = { runOnUiThread { finish() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!GameService.running) { finish(); return }
        try { showGame() } catch (e: Throwable) {
            GameService.activityFailed(e)
            finish()
        }
    }

    private fun showGame() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        volumeControlStream = AudioManager.STREAM_MUSIC           // the volume keys set the game's sound
        MainActivity.showOverLockForTests(this)
        dirs = Dirs(this)
        input = GameInput(dirs.xSocket.path)
        view = KeyboardGameView(this)

        loading = TextView(this).apply {
            text = "Starting Empire Earth…\nThe first screen takes about a minute."
            setTextColor(getColor(R.color.ee_parchment)); textSize = 16f; gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
        }
        val root = FrameLayout(this)
        root.addView(view)
        root.addView(loading)
        root.addView(column(Gravity.START, listOf(
            key("Menu", "F10: the game menu. Hold to quit the game", onHold = ::confirmQuit) { input.tap(KEY_F10) },
            key("⌨", "Keyboard") { toggleKeyboard() },
            key("Enter", "Enter") { input.tap(KEY_ENTER) },
        )))
        root.addView(column(Gravity.END, listOf(
            key("+", "Zoom in") { input.post(Action.Zoom(1)) },
            key("−", "Zoom out") { input.post(Action.Zoom(-1)) },
            key("H", "Capitol (H)") { input.tap(KEY_H) },
        )))
        val details = Button(this).apply {
            text = "Quit / Details"
            visibility = View.GONE
            setOnClickListener {
                val reason = if (input.procDenied) "Android denied /proc access to the game cursor" else "Still waiting for game input"
                android.app.AlertDialog.Builder(this@GameActivity).setTitle("Starting Empire Earth")
                    .setMessage(Launch.report(this@GameActivity, reason) + Launch.logs(dirs))
                    .setPositiveButton("Quit") { _, _ -> GameService.stop(this@GameActivity) }
                    .setNegativeButton("Keep waiting", null).show()
            }
        }
        root.addView(details, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(16) })
        setContentView(root)
        immersive()
        GameService.onExit(onExit)
        val deadline = SystemClock.elapsedRealtime() + 180_000
        readiness = object : Runnable {
            override fun run() {
                if (input.ready) {
                    details.visibility = View.GONE
                    loading.animate().alpha(0f).withEndAction { loading.visibility = View.GONE }
                    return
                }
                if (SystemClock.elapsedRealtime() >= deadline || input.procDenied)
                    details.visibility = View.VISIBLE
                view.postDelayed(this, 500)
            }
        }
        view.post(readiness)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        immersive()
    }

    private fun immersive() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Api30.immersive(window)
        else legacyImmersive()
    }

    @Suppress("DEPRECATION")
    private fun legacyImmersive() {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
    }

    @TargetApi(Build.VERSION_CODES.R)
    private object Api30 {
        fun immersive(window: android.view.Window) {
            window.insetsController?.apply {
                hide(WindowInsets.Type.systemBars())
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
    }

    override fun onResume() { super.onResume(); view.onResume(); GameService.session?.audio?.muted = false }
    override fun onPause() { GameService.session?.audio?.muted = true; view.onPause(); super.onPause() }

    override fun onDestroy() {
        GameService.removeOnExit(onExit)
        if (::readiness.isInitialized) view.removeCallbacks(readiness)
        if (::input.isInitialized) input.close()
        super.onDestroy()
    }

    @Deprecated("Back opens the game's own menu")
    override fun onBackPressed() { input.tap(KEY_ESCAPE) }

    @Suppress("DEPRECATION")      // showSoftInput fails until the IME has bound the view; toggling is the only fallback
    private fun toggleKeyboard() {
        val imm = getSystemService(InputMethodManager::class.java)
        view.requestFocus()
        if (!imm.isActive(view) || !imm.showSoftInput(view, 0)) imm.toggleSoftInput(InputMethodManager.SHOW_FORCED, 0)
    }

    private fun column(gravity: Int, keys: List<View>) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val pad = dp(14); setPadding(pad, pad, pad, pad)
        keys.forEach { addView(it, LinearLayout.LayoutParams(dp(64), dp(52)).apply { bottomMargin = dp(12) }) }
        layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            gravity or Gravity.CENTER_VERTICAL)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun confirmQuit() {
        android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Quit Empire Earth?")
            .setMessage("Unsaved progress is lost.")
            .setPositiveButton("Quit") { _, _ -> GameService.stop(this) }
            .setNegativeButton("Keep playing", null)
            .show()
    }

    private fun key(label: String, description: String, onHold: (() -> Unit)? = null, action: () -> Unit) = TextView(this).apply {
        text = label; contentDescription = description
        setTextColor(getColor(R.color.ee_parchment)); textSize = 17f; gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat(); setColor(0x55302010); setStroke(dp(1), 0xAAD9B45A.toInt())
        }
        var held = false
        val hold = Runnable { held = true; alpha = 1f; performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); onHold?.invoke() }
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    held = false; v.alpha = 0.6f; v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                    if (onHold != null) v.postDelayed(hold, 800)
                }
                MotionEvent.ACTION_UP -> { v.removeCallbacks(hold); v.alpha = 1f; if (!held) action() }
                MotionEvent.ACTION_CANCEL -> { v.removeCallbacks(hold); v.alpha = 1f }
            }
            true
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** The game view doubles as a text field for the soft keyboard: typed text becomes X key presses. */
    private inner class KeyboardGameView(context: Context) : GameView(context, dirs.framebuffer, input, dirs.xSocket.path) {
        override fun onCheckIsTextEditor() = true
        override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
            outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            return object : BaseInputConnection(this, false) {
                override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
                    text.forEach { c -> Keys.forChar(c)?.let { (code, shift) -> type(code, shift) } }
                    return true
                }
                override fun deleteSurroundingText(before: Int, after: Int): Boolean {
                    repeat(maxOf(before, 1)) { input.tap(KEY_BACKSPACE) }; return true
                }
                override fun sendKeyEvent(event: KeyEvent): Boolean {
                    if (event.action == KeyEvent.ACTION_DOWN) Keys.forAndroid(event.keyCode)?.let { input.tap(it) }
                    return true
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = if (event.keyCode == KeyEvent.KEYCODE_BACK) null else Keys.forAndroid(event.keyCode)
        if (code != null) {
            when (event.action) {
                KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) input.key(code, true)
                KeyEvent.ACTION_UP -> input.key(code, false)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun type(code: Int, shift: Boolean) {
        if (shift) input.key(Keys.SHIFT, true)
        input.tap(code)
        if (shift) input.key(Keys.SHIFT, false)
    }

    companion object {
        const val KEY_ESCAPE = 9; const val KEY_F10 = 76; const val KEY_ENTER = 36; const val KEY_BACKSPACE = 22; const val KEY_H = 43
    }
}
