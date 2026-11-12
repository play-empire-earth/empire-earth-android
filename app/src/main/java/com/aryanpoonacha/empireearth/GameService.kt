package com.aryanpoonacha.empireearth

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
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
        @Volatile var lastError: String? = null; private set
        private val listeners = mutableSetOf<() -> Unit>()

        val running get() = session?.running == true

        fun start(context: Context) { context.startForegroundService(Intent(context, GameService::class.java)) }
        fun stop(context: Context) { context.startService(Intent(context, GameService::class.java).setAction(STOP)) }
        fun onExit(l: () -> Unit) = synchronized(listeners) { listeners += l }
        fun removeOnExit(l: () -> Unit) = synchronized(listeners) { listeners -= l }
        private fun exited() = synchronized(listeners) { listeners.toList() }.forEach { it() }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, notification())
        if (intent?.action == STOP) {
            Thread { session?.stopAll() }.start()
            return START_NOT_STICKY
        }
        if (session?.running == true) return START_NOT_STICKY
        val s = Session(Dirs(this)); session = s; lastError = null
        Thread({
            try { s.start(); Log.i("EE", "game exited with ${s.waitForExit()}") }
            catch (e: Exception) { lastError = e.message; Log.e("EE", "start failed", e); s.stopAll() }
            session = null
            exited()
            stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
        }, "ee-session").start()
        return START_NOT_STICKY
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
