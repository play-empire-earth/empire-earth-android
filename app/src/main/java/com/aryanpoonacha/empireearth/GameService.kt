package com.aryanpoonacha.empireearth

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log

/**
 * Keeps the game's processes alive while the app is in the background (Android freezes cached apps, children
 * included) and ends them when the game exits or the player stops it from the notification.
 */
class GameService : Service() {
    companion object {
        private const val CHANNEL = "game"
        private const val STOP = "stop"
        @Volatile var session: Session? = null; private set
        // Main thread only.
        private var lastDiagnostics: String? = null
        private var starting = false
        private var activityFailure: Throwable? = null
        private val listeners = mutableSetOf<() -> Unit>()

        val running get() = starting || session != null

        fun start(context: Context, dirs: Dirs): Boolean {
            if (running) return true
            starting = true; lastDiagnostics = null; activityFailure = null
            return try {
                Launch.save(dirs, Launch.report(context, "Interrupted: starting game service"))
                checkNotNull(context.startForegroundService(Intent(context, GameService::class.java)))
                true
            } catch (e: Throwable) {
                starting = false
                failed(context, dirs, e.toString(), null)
                false
            }
        }

        fun activityFailed(error: Throwable) {
            activityFailure = error
            session?.quit()
        }

        private fun failed(context: Context, dirs: Dirs, reason: String, code: Int?) {
            val details = Launch.report(context, reason, code) + Launch.logs(dirs)
            lastDiagnostics = details
            Launch.save(dirs, details)
        }

        fun consumeFailure(dirs: Dirs): String? {
            if (running) return null
            val saved = Launch.consume(dirs)
            return (lastDiagnostics ?: saved).also { lastDiagnostics = null }
        }

        fun stop(context: Context) { context.startService(Intent(context, GameService::class.java).setAction(STOP)) }
        fun onExit(l: () -> Unit) = synchronized(listeners) { listeners += l }
        fun removeOnExit(l: () -> Unit) = synchronized(listeners) { listeners -= l }
        private fun exited() = synchronized(listeners) { listeners.toList() }.forEach { it() }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private val dirs by lazy { Dirs(this) }
    private val main = Handler(Looper.getMainLooper())

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            val current = session
            if (current == null) stopSelf(startId) else current.quit()
            return START_NOT_STICKY
        }
        if (session != null) return START_NOT_STICKY
        starting = false
        try {
            startForeground(1, notification())
            activityFailure?.let { throw it }
            val current = Session(application, dirs)
            session = current
            Thread({
                val error = runCatching { Log.i("EE", "game exited with ${current.run()}") }.exceptionOrNull()
                main.post { finishSession(error) }
            }, "ee-session").start()
        } catch (e: Throwable) { finishSession(e) }
        return START_NOT_STICKY
    }

    private fun finishSession(error: Throwable?) {
        val current = session
        session = null
        val reason = Launch.failure(current?.ready == true, current?.quitting == true && activityFailure == null,
            current?.exitCode, activityFailure ?: error, current?.procDenied == true, current?.crashed == true)
        current?.end(failed = reason != null)      // the input thread must not overwrite or delete the final report
        if (reason == null) dirs.launchDiag.delete() else {
            Log.e("EE", reason, error)
            failed(this, dirs, reason, current?.exitCode)
        }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
        exited()
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Game running", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, GameActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, GameService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Empire Earth is running")
            .setContentText("Tap to return to the game")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Quit game", stop).build())
            .setOngoing(true)
            .build()
    }
}
