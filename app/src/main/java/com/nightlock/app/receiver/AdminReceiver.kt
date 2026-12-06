package com.nightlock.app.receiver

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import com.nightlock.app.data.LockRepository
import com.nightlock.app.data.TrustedClock
import com.nightlock.app.service.GuardService

class AdminReceiver : DeviceAdminReceiver() {

    private fun locked() = LockRepository.state.lockEndMs > TrustedClock.now()

    /** Shown in the system's "deactivate admin" confirmation. It can warn, but Android doesn't let us veto it. */
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence? =
        if (locked()) "NightLock is protecting your night schedule right now. Turning this off breaks your own lock." else null

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        if (locked()) {
            GuardService.alert(context, "Device admin protection was turned off during an active lock. Re-enable it in NightLock.")
        }
    }
}
