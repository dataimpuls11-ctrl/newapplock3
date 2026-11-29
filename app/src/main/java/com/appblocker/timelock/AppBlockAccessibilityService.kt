package com.appblocker.timelock

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent

class AppBlockAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var lastHandledPackage: String? = null
    private var lastHandledAt: Long = 0L
    private var pushBackRunnable: Runnable? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceInfo = serviceInfo.also { info ->
            info.eventTypes =
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            info.notificationTimeout = 50
            info.flags = AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (pkg == packageName) return

        if (BlockRepository.isBlockedNow(this, pkg)) {
            val now = System.currentTimeMillis()
            // 300ms debounce — but still re-trigger the push-back loop
            if (pkg == lastHandledPackage && now - lastHandledAt < 300) return
            lastHandledPackage = pkg
            lastHandledAt = now

            blockApp(pkg)
        }
    }

    private fun blockApp(pkg: String) {
        // Cancel any previous push-back loop
        pushBackRunnable?.let { handler.removeCallbacks(it) }

        // Show overlay immediately
        showOverlay(pkg)
        performGlobalAction(GLOBAL_ACTION_HOME)
        BlockNotifier.show(this, pkg)

        // Keep pushing HOME every 200ms for 3 seconds so spam-open won't work
        var count = 0
        val maxCount = 15 // 15 × 200ms = 3 seconds
        pushBackRunnable = object : Runnable {
            override fun run() {
                if (count >= maxCount) return
                count++
                // If still the blocked pkg is in foreground, push home again
                performGlobalAction(GLOBAL_ACTION_HOME)
                handler.postDelayed(this, 200)
            }
        }
        handler.postDelayed(pushBackRunnable!!, 200)
    }

    private fun showOverlay(pkg: String) {
        val intent = Intent(this, BlockedOverlayActivity::class.java).apply {
            putExtra(BlockedOverlayActivity.EXTRA_PACKAGE, pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(intent)
    }

    override fun onInterrupt() {
        pushBackRunnable?.let { handler.removeCallbacks(it) }
    }
}
