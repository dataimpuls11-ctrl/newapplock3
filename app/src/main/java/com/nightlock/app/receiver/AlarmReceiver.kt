package com.nightlock.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.nightlock.app.core.Scheduler
import com.nightlock.app.data.LockRepository
import com.nightlock.app.data.TrustedClock
import com.nightlock.app.service.BlockerAccessibilityService
import com.nightlock.app.service.GuardService

/** Fires exactly when a night window starts/ends or the lock expires. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (LockRepository.state.lockEndMs > TrustedClock.now()) {
            GuardService.start(context)
        }
        // If the user is already inside a blocked app when the window opens, cover it immediately.
        BlockerAccessibilityService.instance?.onTransition()
        Scheduler.schedule(context)
    }
}
