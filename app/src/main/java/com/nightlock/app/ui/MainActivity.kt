package com.nightlock.app.ui

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.nightlock.app.core.Perms
import com.nightlock.app.core.Scheduler
import com.nightlock.app.data.LockRepository
import com.nightlock.app.data.LockState
import com.nightlock.app.data.TrustedClock
import com.nightlock.app.service.GuardService
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NightLockTheme {
                Root()
            }
        }
    }

    @Composable
    private fun Root() {
        var state by remember { mutableStateOf(LockRepository.state) }
        var now by remember { mutableLongStateOf(TrustedClock.now()) }
        var perms by remember { mutableStateOf(Perms.read(this)) }

        // Live updates: 1 Hz tick for the countdown, and re-read state/perms.
        LaunchedEffect(Unit) {
            while (true) {
                state = LockRepository.state
                now = TrustedClock.now()
                perms = Perms.read(this@MainActivity)
                delay(1000)
            }
        }
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
            state = LockRepository.state
            perms = Perms.read(this)
        }

        val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
        LaunchedEffect(Unit) {
            if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        MainScreen(
            state = state,
            now = now,
            perms = perms,
            onStartLock = { days ->
                val ok = LockRepository.activate(days)
                if (ok) {
                    GuardService.start(this)
                    Scheduler.schedule(this)
                }
                ok
            },
            activity = this,
        )
    }
}

internal fun LockState.isLocked(now: Long) = lockEndMs > now
