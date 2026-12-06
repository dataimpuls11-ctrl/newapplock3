package com.nightlock.app.data

import android.content.Context
import android.content.SharedPreferences

/**
 * Single source of truth. Every mutator enforces the "while locked" rules itself,
 * so the UI cannot be used (or bypassed) to weaken an active lock.
 *
 * While a lock period is running you can only make things STRICTER:
 *  - add apps (never remove)
 *  - add days (never remove)
 *  - extend the lock (the longest end time always wins)
 *  - the night window is frozen
 */
object LockRepository {
    const val DAY_MS = 24L * 60L * 60L * 1000L

    private lateinit var prefs: SharedPreferences

    @Volatile
    var state: LockState = LockState()
        private set

    /** Set by the accessibility service so it can refresh caches / timers on any change. */
    @Volatile
    var onChanged: (() -> Unit)? = null

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences("nightlock_state", Context.MODE_PRIVATE)
        val defaults = LockState()
        state = LockState(
            targets = prefs.getStringSet("targets", emptySet())!!.toSet(),
            days = prefs.getStringSet("days", null)?.mapNotNull { it.toIntOrNull() }?.toSet() ?: defaults.days,
            startMin = prefs.getInt("startMin", defaults.startMin),
            endMin = prefs.getInt("endMin", defaults.endMin),
            lockStartMs = prefs.getLong("lockStart", 0L),
            lockEndMs = prefs.getLong("lockEnd", 0L),
        )
    }

    private fun persist(s: LockState) {
        state = s
        prefs.edit()
            .putStringSet("targets", HashSet(s.targets))
            .putStringSet("days", HashSet(s.days.map { it.toString() }))
            .putInt("startMin", s.startMin)
            .putInt("endMin", s.endMin)
            .putLong("lockStart", s.lockStartMs)
            .putLong("lockEnd", s.lockEndMs)
            .commit() // synchronous: must survive a crash/reboot right after
        onChanged?.invoke()
    }

    private fun periodActive() = state.lockEndMs > TrustedClock.now()

    /** @return false if refused because a lock is running and the change would weaken it. */
    fun setTarget(pkg: String, on: Boolean): Boolean {
        if (!on && periodActive()) return false
        val s = state
        persist(s.copy(targets = if (on) s.targets + pkg else s.targets - pkg))
        return true
    }

    fun setDay(day: Int, on: Boolean): Boolean {
        if (!on && periodActive()) return false
        val s = state
        persist(s.copy(days = if (on) s.days + day else s.days - day))
        return true
    }

    fun setWindow(startMin: Int, endMin: Int): Boolean {
        if (periodActive()) return false
        persist(state.copy(startMin = startMin.coerceIn(0, 1439), endMin = endMin.coerceIn(0, 1439)))
        return true
    }

    /**
     * Start a lock of [days] days from now, or extend a running one.
     * If a lock is already running the LONGEST end time wins - it can never be shortened.
     */
    fun activate(days: Long): Boolean {
        if (days <= 0) return false
        val now = TrustedClock.now()
        val s = state
        val running = s.lockEndMs > now
        val newEnd = now + days * DAY_MS
        persist(
            s.copy(
                lockStartMs = if (running) s.lockStartMs else now,
                lockEndMs = maxOf(s.lockEndMs, newEnd),
            )
        )
        return true
    }
}

/**
 * A clock that never runs backwards while a lock is active, so rolling the system
 * date/time back can't be used to step out of a night window or stretch the schedule.
 * (Changing time forward is handled by blocking the Date & time settings screen.)
 */
object TrustedClock {
    private lateinit var prefs: SharedPreferences
    private var highWater = 0L
    private var lastPersist = 0L

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences("nightlock_clock", Context.MODE_PRIVATE)
        highWater = prefs.getLong("high", 0L)
    }

    @Synchronized
    fun now(): Long {
        val wall = System.currentTimeMillis()
        val lockEnd = LockRepository.state.lockEndMs
        if (lockEnd <= highWater) {
            highWater = wall            // nothing to protect: follow the real clock
        } else if (wall > highWater) {
            highWater = wall            // lock running: only ever move forward
        }
        if (highWater - lastPersist > 60_000L || highWater < lastPersist) {
            lastPersist = highWater
            prefs.edit().putLong("high", highWater).apply()
        }
        return highWater
    }
}
