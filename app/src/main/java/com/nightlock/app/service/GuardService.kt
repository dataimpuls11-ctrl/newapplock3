package com.nightlock.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.nightlock.app.core.DeviceOwnerGuard
import com.nightlock.app.core.LockLogic
import com.nightlock.app.core.Perms
import com.nightlock.app.core.Scheduler
import com.nightlock.app.data.LockRepository
import com.nightlock.app.data.TrustedClock
import com.nightlock.app.ui.MainActivity

/**
 * Foreground service that keeps NightLock's process alive and, every 15 s while a lock
 * runs: re-plans the alarm, re-applies Device Owner hardening (if any), and nags loudly
 * if Accessibility or Device Admin protection has been switched off.
 * It is NOT the blocker - blocking is event-driven in [BlockerAccessibilityService].
 */
class GuardService : Service() {

    companion object {
        private const val CH_STATUS = "nightlock_status"
        private const val CH_ALERT = "nightlock_alert"
        private const val ID_STATUS = 1
        private const val ID_ALERT = 2

        fun start(ctx: Context) {
            try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, GuardService::class.java))
            } catch (_: Exception) {
                // Background-start restrictions; the accessibility service and alarms still run.
            }
        }

        fun alert(ctx: Context, text: String) {
            ensureChannels(ctx)
            val n = NotificationCompat.Builder(ctx, CH_ALERT)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle("NightLock protection warning")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(openApp(ctx))
                .build()
            try {
                NotificationManagerCompat.from(ctx).notify(ID_ALERT, n)
            } catch (_: SecurityException) {
            }
        }

        private fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        private fun ensureChannels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CH_STATUS, "Lock status", NotificationManager.IMPORTANCE_LOW)
            )
            nm.createNotificationChannel(
                NotificationChannel(CH_ALERT, "Protection warnings", NotificationManager.IMPORTANCE_HIGH)
            )
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val loop = object : Runnable {
        override fun run() {
            tick()
            handler.postDelayed(this, 15_000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, ID_STATUS, buildStatus(), type)
        handler.removeCallbacks(loop)
        handler.post(loop)
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun buildStatus(): Notification {
        val s = LockRepository.state
        val now = TrustedClock.now()
        val text = if (s.lockEndMs > now) LockLogic.statusLine(s, now) else "No lock running"
        return NotificationCompat.Builder(this, CH_STATUS)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("NightLock is guarding your nights")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(this))
            .build()
    }

    private fun tick() {
        val s = LockRepository.state
        val now = TrustedClock.now()
        if (s.lockEndMs <= now) {
            DeviceOwnerGuard.apply(this, false)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        DeviceOwnerGuard.apply(this, true)
        Scheduler.schedule(this)
        BlockerAccessibilityService.instance?.onTransition()

        if (!Perms.accessibilityEnabled(this)) {
            alert(this, "Accessibility is OFF - blocking is not working. Turn NightLock back on.")
        } else if (!Perms.adminActive(this)) {
            alert(this, "Device admin is OFF - NightLock can now be uninstalled. Re-enable it.")
        }
        NotificationManagerCompat.from(this).let {
            try {
                it.notify(ID_STATUS, buildStatus())
            } catch (_: SecurityException) {
            }
        }
    }
}
