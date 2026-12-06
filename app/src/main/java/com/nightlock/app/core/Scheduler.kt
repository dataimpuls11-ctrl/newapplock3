package com.nightlock.app.core

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.nightlock.app.data.LockRepository
import com.nightlock.app.data.TrustedClock
import com.nightlock.app.receiver.AlarmReceiver

/**
 * Wakes the app at the next window boundary (start / end / lock end), even if the
 * process was killed. While the accessibility service is alive it also uses an
 * in-process timer for sub-second accuracy; this alarm is the safety net.
 */
object Scheduler {
    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(
            ctx, 1, Intent(ctx, AlarmReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val s = LockRepository.state
        val now = TrustedClock.now()
        val next = LockLogic.nextTransition(s, now)
        if (next == null) {
            am.cancel(pi)
            return
        }
        val triggerAt = System.currentTimeMillis() + (next - now)
        try {
            val exactOk = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
            if (exactOk) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        } catch (_: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
    }
}
