package com.nightlock.app.service

import android.accessibilityservice.AccessibilityService
import android.app.ActivityManager
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.nightlock.app.R
import com.nightlock.app.core.LockLogic
import com.nightlock.app.core.Scheduler
import com.nightlock.app.core.homePackages
import com.nightlock.app.data.LockRepository
import com.nightlock.app.data.LockState
import com.nightlock.app.data.TrustedClock

/**
 * The heart of NightLock.
 *
 * INSTANT BLOCKING
 *  - Declared with notificationTimeout=0 and no package filter, so every window event arrives unbatched.
 *  - onAccessibilityEvent does ZERO disk/IO work: lock state is an in-memory snapshot and the
 *    overlay view is pre-built, so the reaction is: addView(overlay) -> GLOBAL_ACTION_HOME, all inside
 *    the same callback on the main thread.
 *  - TYPE_VIEW_CLICKED on the launcher / recents lets us cover the screen on the TAP, before the
 *    target app has even started drawing.
 *  - TYPE_WINDOW_STATE_CHANGED + TYPE_WINDOWS_CHANGED catch everything else: recents, notifications,
 *    deep links, split-screen, PiP.
 *
 * TAMPER RESISTANCE (whole lock period, not just at night)
 *  - Settings / package-installer screens about NightLock (App info, Uninstall, Device admin,
 *    Accessibility, Date & time, Developer options, Factory reset) are bounced to Home instantly.
 */
class BlockerAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: BlockerAccessibilityService? = null

        private const val SYSTEM_UI = "com.android.systemui"

        private val SETTINGS_PKGS = setOf(
            "com.android.settings", "com.google.android.settings", "com.samsung.android.settings",
            "com.android.settings.intelligence", "com.miui.securitycenter", "com.coloros.safecenter",
            "com.oplus.safecenter", "com.huawei.systemmanager",
        )
        private val INSTALLER_PKGS = setOf(
            "com.android.packageinstaller", "com.google.android.packageinstaller",
            "com.samsung.android.packageinstaller", "com.miui.packageinstaller",
            "com.android.permissioncontroller", "com.google.android.permissioncontroller",
        )
        private val PROTECTED_PKGS = SETTINGS_PKGS + INSTALLER_PKGS

        // Screens that are always bounced during a lock (inside Settings packages).
        private val ALWAYS_BLOCK_CLASS_KEYS = listOf(
            "deviceadmin", "accessibility", "datetime", "dateandtime",
            "developer", "development", "masterclear", "factoryreset", "resetdashboard",
        )
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager

    private class Overlay(val root: FrameLayout, val title: TextView, val body: TextView)

    private var overlay: Overlay? = null
    private var overlayShown = false
    private var minVisibleUntil = 0L
    private var lastProtect = 0L
    private var lastContentScan = 0L
    private var ownLabel = "nightlock"

    @Volatile
    private var launcherPkgs: Set<String> = emptySet()

    @Volatile
    private var labelToPkg: Map<String, String> = emptyMap()

    @Volatile
    private var pkgToLabel: Map<String, String> = emptyMap()

    // ---------------------------------------------------------------- lifecycle

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        ownLabel = getString(R.string.app_name).lowercase()
        buildOverlay()
        refreshCaches()
        LockRepository.onChanged = {
            handler.post {
                refreshCaches()
                onTransition()
                Scheduler.schedule(this)
            }
        }
        if (LockRepository.state.lockEndMs > TrustedClock.now()) GuardService.start(this)
        Scheduler.schedule(this)
        onTransition()
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        cleanup()
        if (LockRepository.state.lockEndMs > TrustedClock.now()) {
            GuardService.alert(this, "Accessibility was turned off during an active lock. Turn NightLock back on.")
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        instance = null
        LockRepository.onChanged = null
        handler.removeCallbacksAndMessages(null)
        hideOverlay()
    }

    // ---------------------------------------------------------------- events (hot path)

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val s = LockRepository.state
        val now = TrustedClock.now()
        if (s.lockEndMs <= now) return
        val blocking = LockLogic.blockingNow(s, now)

        // Split-screen / floating windows / PiP: this event often has no package name.
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            if (blocking) findVisibleBlocked(s)?.let { block(it, s, now, 0L) }
            return
        }

        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return // our own UI / overlay

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (pkg in PROTECTED_PKGS && guardOwnSettings(pkg, event.className?.toString())) return
                if (blocking && pkg in s.targets) block(pkg, s, now, 0L)
            }

            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                if (blocking) handleClick(pkg, event, s, now)
            }

            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                if (pkg in PROTECTED_PKGS) {
                    // Settings screens load their text after the window opens - re-check, throttled.
                    val t = SystemClock.uptimeMillis()
                    if (t - lastContentScan > 120) {
                        lastContentScan = t
                        if (rootMentionsUs()) protect()
                    }
                } else if (blocking && pkg in s.targets) {
                    block(pkg, s, now, 0L)
                }
            }
        }
    }

    /** Tap on a launcher icon / recents card whose label matches a blocked app: cover the screen NOW. */
    private fun handleClick(pkg: String, e: AccessibilityEvent, s: LockState, now: Long) {
        if (pkg !in launcherPkgs && pkg != SYSTEM_UI) return
        val candidates = ArrayList<String>(4)
        e.contentDescription?.let { candidates += it.toString() }
        e.text?.forEach { candidates += it.toString() }
        try {
            e.source?.let { src ->
                src.text?.let { candidates += it.toString() }
                src.contentDescription?.let { candidates += it.toString() }
            }
        } catch (_: Exception) {
        }
        val map = labelToPkg
        for (c in candidates) {
            // Launchers append things like ", 3 notifications" to the label.
            val key = c.split(',', ':', '\n').first().trim().lowercase()
            val target = map[key] ?: continue
            // Keep the overlay up a moment: the app's window hasn't appeared yet.
            block(target, s, now, 900L)
            return
        }
    }

    // ---------------------------------------------------------------- blocking

    private fun block(pkg: String, s: LockState, now: Long, minVisibleMs: Long) {
        val label = pkgToLabel[pkg] ?: pkg
        val until = LockLogic.currentWindowEnd(s, now)?.let { " until ${LockLogic.timeText(it)}" } ?: ""
        // 1) cover it, 2) send it home - same callback, no waiting.
        showOverlay("🔒 $label is blocked", "Blocked by NightLock$until.\n\nTime to wind down.", null)
        performGlobalAction(GLOBAL_ACTION_HOME)
        minVisibleUntil = SystemClock.uptimeMillis() + minVisibleMs
        handler.removeCallbacks(watch)
        handler.postDelayed(watch, 300)
        handler.postDelayed({ killBackground(pkg) }, 700)
    }

    /** Keeps the overlay up (and re-sends Home) until no blocked app is visible any more. */
    private val watch = object : Runnable {
        override fun run() {
            if (!overlayShown) return
            val s = LockRepository.state
            val now = TrustedClock.now()
            val stillBlocked = LockLogic.blockingNow(s, now) && findVisibleBlocked(s) != null
            when {
                stillBlocked -> {
                    performGlobalAction(GLOBAL_ACTION_HOME)
                    handler.postDelayed(this, 400)
                }

                SystemClock.uptimeMillis() < minVisibleUntil -> handler.postDelayed(this, 150)
                else -> hideOverlay()
            }
        }
    }

    private fun findVisibleBlocked(s: LockState): String? {
        try {
            val ws = windows
            if (ws.isNullOrEmpty()) {
                val p = rootInActiveWindow?.packageName?.toString()
                return if (p != null && p in s.targets) p else null
            }
            for (w in ws) {
                if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val p = w.root?.packageName?.toString() ?: continue
                if (p in s.targets) return p
            }
        } catch (_: Exception) {
        }
        return null
    }

    private fun killBackground(pkg: String) {
        try {
            (getSystemService(ACTIVITY_SERVICE) as ActivityManager).killBackgroundProcesses(pkg)
        } catch (_: Exception) {
        }
    }

    /**
     * Called by alarms, the guard service and state changes: re-evaluates immediately and then
     * keeps a self-rescheduling check going - exact at window boundaries, 1.5 s as a safety net
     * while blocking (catches e.g. an app that was already open when the window started).
     */
    fun onTransition() {
        handler.removeCallbacks(safety)
        handler.post(safety)
    }

    private val safety = object : Runnable {
        override fun run() {
            val s = LockRepository.state
            val now = TrustedClock.now()
            if (s.lockEndMs <= now) {
                if (overlayShown) hideOverlay()
                return
            }
            val blocking = LockLogic.blockingNow(s, now)
            if (blocking) findVisibleBlocked(s)?.let { block(it, s, now, 0L) }
            val untilNext = (LockLogic.nextTransition(s, now) ?: (now + 30_000L)) - now
            val delay = if (blocking) minOf(1_500L, untilNext.coerceAtLeast(250L))
            else untilNext.coerceIn(250L, 30_000L)
            handler.postDelayed(this, delay)
        }
    }

    // ---------------------------------------------------------------- tamper protection

    private fun guardOwnSettings(pkg: String, cls: String?): Boolean {
        val c = cls?.lowercase().orEmpty()
        val hit = (pkg in SETTINGS_PKGS && ALWAYS_BLOCK_CLASS_KEYS.any { c.contains(it) }) || rootMentionsUs()
        if (hit) protect()
        return hit
    }

    private fun protect() {
        val t = SystemClock.uptimeMillis()
        performGlobalAction(GLOBAL_ACTION_HOME)
        if (t - lastProtect < 250) return
        lastProtect = t
        showOverlay("🛡 Protected", "NightLock's settings are locked until your lock period ends.", 1200L)
    }

    /** True if the foreground Settings/installer screen shows NightLock's name or package. */
    private fun rootMentionsUs(): Boolean {
        return try {
            val root = rootInActiveWindow ?: return false
            val p = root.packageName?.toString() ?: return false
            if (p !in PROTECTED_PKGS) return false
            val sb = StringBuilder()
            collectText(root, sb, 0, IntArray(1))
            val t = sb.toString().lowercase()
            t.contains(ownLabel) || t.contains(packageName.lowercase())
        } catch (_: Exception) {
            false
        }
    }

    private fun collectText(n: AccessibilityNodeInfo?, sb: StringBuilder, depth: Int, count: IntArray) {
        if (n == null || depth > 25 || count[0] > 600) return
        count[0]++
        n.text?.let { sb.append(it).append('\n') }
        n.contentDescription?.let { sb.append(it).append('\n') }
        for (i in 0 until n.childCount) collectText(n.getChild(i), sb, depth + 1, count)
    }

    // ---------------------------------------------------------------- overlay

    private fun buildOverlay() {
        val d = resources.displayMetrics.density
        val root = FrameLayout(this).apply {
            setBackgroundColor(0xFF0B1220.toInt())
            isClickable = true // swallow every touch
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((32 * d).toInt(), 0, (32 * d).toInt(), 0)
        }
        val title = TextView(this).apply {
            textSize = 26f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
        }
        val body = TextView(this).apply {
            textSize = 16f
            setTextColor(0xFFB8C2D6.toInt())
            gravity = Gravity.CENTER
            setPadding(0, (16 * d).toInt(), 0, (32 * d).toInt())
        }
        val home = Button(this).apply {
            text = "Go to Home"
            setOnClickListener {
                performGlobalAction(GLOBAL_ACTION_HOME)
                handler.removeCallbacks(watch)
                handler.post(watch)
            }
        }
        column.addView(title)
        column.addView(body)
        column.addView(home)
        root.addView(
            column,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
            )
        )
        overlay = Overlay(root, title, body)
    }

    private val autoHide = Runnable { hideOverlay() }

    private fun overlayParams(type: Int) = WindowManager.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
        type,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 28) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun tryAdd(o: Overlay, type: Int): Boolean = try {
        wm.addView(o.root, overlayParams(type))
        true
    } catch (_: Exception) {
        false
    }

    private fun showOverlay(title: String, body: String, autoHideMs: Long?) {
        val o = overlay ?: return
        o.title.text = title
        o.body.text = body
        if (!overlayShown) {
            // Accessibility overlays need no extra permission and sit above app overlays.
            overlayShown = tryAdd(o, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY) ||
                    (Settings.canDrawOverlays(this) &&
                            tryAdd(o, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY))
        }
        handler.removeCallbacks(autoHide)
        if (autoHideMs != null) handler.postDelayed(autoHide, autoHideMs)
    }

    private fun hideOverlay() {
        handler.removeCallbacks(autoHide)
        if (!overlayShown) return
        overlayShown = false
        try {
            overlay?.let { wm.removeViewImmediate(it.root) }
        } catch (_: Exception) {
        }
    }

    // ---------------------------------------------------------------- caches (built off the main thread)

    @Suppress("DEPRECATION")
    fun refreshCaches() {
        Thread {
            try {
                launcherPkgs = homePackages()
                val pm = packageManager
                val byLabel = HashMap<String, String>()
                val byPkg = HashMap<String, String>()
                for (pkg in LockRepository.state.targets) {
                    try {
                        val label = pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString()
                        byLabel[label.trim().lowercase()] = pkg
                        byPkg[pkg] = label
                    } catch (_: Exception) {
                    }
                }
                labelToPkg = byLabel
                pkgToLabel = byPkg
            } catch (_: Exception) {
            }
        }.start()
    }
}
