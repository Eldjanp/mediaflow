package com.mediaflow.mobile

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/** Keeps downloads and conversions running when the app is in the background. */
class WorkService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    private var wake: android.os.PowerManager.WakeLock? = null

    override fun onDestroy() { try { wake?.takeIf { it.isHeld }?.release() } catch (_: Exception) {}; wake = null; super.onDestroy() }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // keep the processor awake while work runs (waits and transfers must go on with the screen off)
        if (wake == null) try {
            wake = (getSystemService(POWER_SERVICE) as android.os.PowerManager).newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "MediaFlow:work").apply { setReferenceCounted(false); acquire(8 * 3600_000L) }
        } catch (_: Exception) {}
        val n = build(this, intent?.getStringExtra("text") ?: "Working…", intent?.getIntExtra("progress", -1) ?: -1)
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(ID, n)
        return START_NOT_STICKY
    }

    companion object {
        private const val ID = 7
        private var running = false

        private fun build(ctx: Context, text: String, progress: Int): Notification {
            val pi = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            return NotificationCompat.Builder(ctx, MediaFlowApp.CHANNEL)
                .setSmallIcon(R.drawable.ic_notify).setContentTitle("MediaFlow").setContentText(text)
                .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(pi)
                .apply { if (progress in 0..100) setProgress(100, progress, false) else setProgress(0, 0, true) }
                .build()
        }

        fun update(ctx: Context, text: String, progress: Int) {
            try {
                if (!running) {
                    running = true
                    val i = Intent(ctx, WorkService::class.java).putExtra("text", text).putExtra("progress", progress)
                    if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
                } else NotificationManagerCompat.from(ctx).notify(ID, build(ctx, text, progress))
            } catch (_: SecurityException) {} catch (_: Exception) {}
        }

        fun stop(ctx: Context) {
            if (!running) return
            running = false
            ctx.stopService(Intent(ctx, WorkService::class.java))
        }

        fun done(ctx: Context, title: String, text: String) {
            try {
                val pi = PendingIntent.getActivity(ctx, 1, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
                val n = NotificationCompat.Builder(ctx, MediaFlowApp.CHANNEL_DONE).setSmallIcon(R.drawable.ic_notify)
                    .setContentTitle(title).setContentText(text).setAutoCancel(true).setContentIntent(pi).build()
                NotificationManagerCompat.from(ctx).notify((System.currentTimeMillis() % 100000).toInt() + 100, n)
            } catch (_: SecurityException) {}
        }
    }
}
