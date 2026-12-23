package com.aryanpoonacha.empireearth

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.lang.ref.WeakReference

/** First run: confirm ownership, download and install the packs. Afterwards: Play. */
class MainActivity : Activity() {
    private lateinit var dirs: Dirs
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var own: CheckBox
    private lateinit var gpu: CheckBox
    private lateinit var action: Button
    private val onExit = { refresh(); showFailure() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dirs = Dirs(this)
        debugOptions(intent)
        showOverLockForTests(this)

        val gold = getColor(R.color.ee_gold); val parchment = getColor(R.color.ee_parchment)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            val p = dp(28); setPadding(p, dp(56), p, p)
        }
        fun text(s: String, size: Float, color: Int = parchment, bold: Boolean = false) = TextView(this).apply {
            text = s; textSize = size; setTextColor(color); gravity = Gravity.CENTER
            if (bold) typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            setLineSpacing(0f, 1.15f)
        }
        col.addView(text("EMPIRE EARTH", 34f, gold, bold = true))
        col.addView(text("The original 2001 game, on your phone", 15f).apply { setPadding(0, dp(6), 0, dp(28)) })

        own = CheckBox(this).apply {
            text = "I own a legitimate copy of Empire Earth"; setTextColor(parchment); textSize = 15f
            buttonTintList = android.content.res.ColorStateList.valueOf(gold)
            setOnCheckedChangeListener { _, _ -> refresh() }
        }
        gpu = CheckBox(this).apply {
            text = "Draw on the graphics chip (fast). Untick if the picture is wrong or freezes."
            setTextColor(parchment); textSize = 14f
            buttonTintList = android.content.res.ColorStateList.valueOf(gold)
            setOnClickListener { Graphics(dirs).enabled = isChecked }
        }
        action = Button(this).apply {
            textSize = 18f; setTextColor(0xFF1B140A.toInt()); isAllCaps = false
            background = GradientDrawable().apply { cornerRadius = dp(26).toFloat(); setColor(gold) }
            setOnClickListener { onAction() }
        }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; visibility = View.GONE
            progressTintList = android.content.res.ColorStateList.valueOf(gold)
        }
        status = text("", 14f).apply { setPadding(0, dp(12), 0, 0) }
        val help = text(HELP, 14f).apply { setPadding(0, dp(28), 0, 0); gravity = Gravity.START }
        val about = text("About and licences", 14f, gold).apply {
            setPadding(0, dp(24), 0, dp(8)); setOnClickListener { showAbout() }
        }

        col.addView(own)
        col.addView(action, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56)).apply { topMargin = dp(16) })
        col.addView(progress, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(12)).apply { topMargin = dp(18) })
        col.addView(status)
        col.addView(gpu)
        col.addView(help)
        col.addView(about)
        setContentView(ScrollView(this).apply { addView(col) })
        refresh()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        debugOptions(intent)
    }

    private fun debugOptions(intent: Intent) {
        if (!BuildConfig.DEBUG) return
        val edit = prefs().edit()
        intent.getStringExtra("packs")?.let { edit.putString("packs", it) }   // testing a pack server
        if (intent.hasExtra("overLock")) edit.putBoolean("overLock", intent.getBooleanExtra("overLock", false))
        edit.apply()
    }

    override fun onResume() {
        super.onResume()
        active = WeakReference(this)
        GameService.onExit(onExit)
        refresh(); showFailure()
    }

    override fun onPause() {
        if (active.get() === this) active.clear()
        GameService.removeOnExit(onExit)
        super.onPause()
    }

    private fun showFailure() {
        val details = GameService.consumeFailure(dirs) ?: return
        AlertDialog.Builder(this).setTitle("Empire Earth stopped").setMessage(details)
            .setPositiveButton("Retry") { _, _ -> if (dirs.ready || own.isChecked) onAction() else own.requestFocus() }
            .setNeutralButton("Copy") { _, _ ->
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Launch details", details))
            }.setNegativeButton("Close", null).show()
    }

    private fun refresh() {
        val downloading = installing != null
        if (downloading) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        progress.visibility = if (downloading) View.VISIBLE else View.GONE
        val ready = GameService.running || !downloading && dirs.ready
        own.visibility = if (ready) View.GONE else View.VISIBLE
        gpu.visibility = if (!GameService.running && ready && Graphics.available(dirs)) View.VISIBLE else View.GONE
        gpu.isChecked = Graphics(dirs).enabled
        status.text = installStatus
        when {
            installing != null -> { action.text = "Cancel"; action.isEnabled = true; action.alpha = 1f }
            ready -> {
                action.text = if (GameService.running) "Return to the game" else "Play"
                action.isEnabled = true; action.alpha = 1f
            }
            else -> {
                action.text = "Download (570 MB)"
                action.isEnabled = own.isChecked; action.alpha = if (own.isChecked) 1f else 0.5f
                if (status.text.isEmpty()) status.text = "Needs about 2.5 GB of free space. Wi-Fi recommended."
            }
        }
    }

    private fun onAction() {
        installing?.let { it.cancelled = true; return }
        if (dirs.ready || GameService.running) {
            if (!GameService.start(this, dirs)) { showFailure(); return }
            try { startActivity(Intent(this, GameActivity::class.java)) } catch (e: Throwable) { GameService.activityFailed(e) }
            return
        }
        val override = if (BuildConfig.DEBUG) prefs().getString("packs", null) else null
        install(Packs(dirs, override ?: BuildConfig.PACKS_URL))
        refresh()
    }

    private fun showAbout() {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("About")
            .setMessage(ABOUT)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun prefs() = prefs(this)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private var active = WeakReference<MainActivity>(null)
        private var installing: Packs? = null
        private var installStatus = ""

        private fun install(packs: Packs) {
            installing = packs; installStatus = "Connecting…"
            val main = Handler(Looper.getMainLooper())
            Thread({
                val result = runCatching {
                    packs.install(packs.manifest()) { step, done, total ->
                        main.post {
                            installStatus = "$step…  ${done * 100 / maxOf(total, 1)}%"
                            active.get()?.let {
                                it.progress.progress = (done * 1000 / maxOf(total, 1)).toInt()
                                it.status.text = installStatus
                            }
                        }
                    }
                }
                main.post {
                    installing = null
                    installStatus = result.exceptionOrNull()?.let {
                        if (packs.cancelled) "Paused. Downloaded parts are kept." else "Could not finish: ${it.message}. Try again to resume."
                    } ?: "Installed. Tap Play."
                    active.get()?.refresh()
                }
            }, "ee-install").start()
        }

        fun prefs(a: Activity) = a.getSharedPreferences("ee", MODE_PRIVATE)!!

        /** Debug builds only: lets automated tests drive a locked phone. Release builds never show over the lock. */
        fun showOverLockForTests(a: Activity) {
            if (BuildConfig.DEBUG && prefs(a).getBoolean("overLock", false)) { a.setShowWhenLocked(true); a.setTurnScreenOn(true) }
        }

        const val HELP = "How to play\n" +
            "• Tap: select, press buttons\n" +
            "• Touch and hold: command — move, gather, attack\n" +
            "• Drag: box-select units\n" +
            "• Two fingers: drag to move the map, pinch to zoom\n" +
            "• Back or Menu: the game menu; hold Menu to quit; ⌨ opens the keyboard\n" +
            "Single player only: the game's Multiplayer screen can freeze here."
        const val ABOUT = "Empire Earth for Android runs the original Empire Earth (2001) on your phone: Box64 runs " +
            "Wine on an Ubuntu arm64 userland under proot, with Mesa drawing on the GPU (Adreno) or the CPU.\n\n" +
            "This is an independent, non-commercial project. It is not affiliated with, endorsed by or sponsored by " +
            "the publishers or rights holders of Empire Earth. Use requires a legitimately obtained copy of the game.\n\n" +
            "Open-source components: proot (GPL-2.0), talloc (LGPL-3.0), libandroid-shmem (BSD-3-Clause), " +
            "Box64 (MIT), Wine (LGPL-2.1), Mesa (MIT), X.Org Xvfb (MIT/X11), glibc (LGPL-2.1), Ubuntu packages " +
            "(their own licences), zstd-jni (BSD-2-Clause). Source: the projects' public repositories; the versions " +
            "used are listed in the app's repository, and the notices of Mesa and Wine are in this APK under assets/licences.\n\nSingle player only. The game's music stays off; sound effects and voices play."
    }
}
