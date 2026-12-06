package com.nightlock.app

import android.app.Application
import com.nightlock.app.data.LockRepository
import com.nightlock.app.data.TrustedClock

class NightLockApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Order matters: TrustedClock reads the lock state.
        LockRepository.init(this)
        TrustedClock.init(this)
    }
}
