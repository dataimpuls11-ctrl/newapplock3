package com.nightlock.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.nightlock.app.core.Scheduler
import com.nightlock.app.data.LockRepository
import com.nightlock.app.data.TrustedClock
import com.nightlock.app.service.BlockerAccessibilityService
import com.nightlock.app.service.GuardService

/** Boot, app update, clock/timezone change: restore the guard and re-plan the alarms. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (LockRepository.state.lockEndMs > TrustedClock.now()) {
            GuardService.start(context)
        }
        Scheduler.schedule(context)
        BlockerAccessibilityService.instance?.onTransition()
    }
}
