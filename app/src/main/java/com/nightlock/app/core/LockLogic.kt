package com.nightlock.app.core

import com.nightlock.app.data.LockState
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Pure time/window maths. No Android dependencies on the hot path except Calendar. */
object LockLogic {
    private const val MIN_MS = 60_000L

    data class Interval(val start: Long, val end: Long)

    /** Length of the night window in minutes. start == end is treated as a full 24h window. */
    fun windowMinutes(s: LockState): Int {
        val d = ((s.endMin - s.startMin) % 1440 + 1440) % 1440
        return if (d == 0) 1440 else d
    }

    fun crossesMidnight(s: LockState) = s.endMin <= s.startMin

    /**
     * Concrete night windows from yesterday to ~8 days ahead.
     * A window belongs to the weekday it STARTS on, so "Fri 22:00 -> Sat 06:00" is a Friday window.
     */
    fun windows(s: LockState, now: Long): List<Interval> {
        if (s.days.isEmpty()) return emptyList()
        val dur = windowMinutes(s) * MIN_MS
        val out = ArrayList<Interval>(10)
        for (off in -1..8) {
            val c = Calendar.getInstance().apply {
                timeInMillis = now
                add(Calendar.DAY_OF_YEAR, off)
                set(Calendar.HOUR_OF_DAY, s.startMin / 60)
                set(Calendar.MINUTE, s.startMin % 60)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            if (c.get(Calendar.DAY_OF_WEEK) in s.days) {
                out += Interval(c.timeInMillis, c.timeInMillis + dur)
            }
        }
        return out
    }

    fun periodActive(s: LockState, now: Long) = s.lockEndMs > now

    fun inWindow(s: LockState, now: Long) = windows(s, now).any { now >= it.start && now < it.end }

    /** True when selected apps must be blocked at this very moment. */
    fun blockingNow(s: LockState, now: Long) =
        periodActive(s, now) && s.targets.isNotEmpty() && inWindow(s, now)

    fun currentWindowEnd(s: LockState, now: Long): Long? =
        windows(s, now).firstOrNull { now >= it.start && now < it.end }?.end

    fun nextWindowStart(s: LockState, now: Long): Long? =
        windows(s, now).map { it.start }.filter { it > now }.minOrNull()

    /** Next moment the blocking state can change (window start/end or lock end). */
    fun nextTransition(s: LockState, now: Long): Long? {
        if (!periodActive(s, now)) return null
        val t = windows(s, now).flatMap { listOf(it.start, it.end) }.filter { it > now }.minOrNull()
        return listOfNotNull(t, s.lockEndMs).minOrNull()
    }

    fun formatRemaining(ms: Long): String {
        val t = maxOf(0L, ms) / 1000
        val d = t / 86_400
        val h = (t % 86_400) / 3_600
        val m = (t % 3_600) / 60
        val sec = t % 60
        return when {
            d > 0 -> "${d}d ${h}h ${m}m"
            h > 0 -> "${h}h ${m}m ${sec}s"
            else -> "${m}m ${sec}s"
        }
    }

    fun minutesToText(min: Int) = "%02d:%02d".format(min / 60, min % 60)

    fun timeText(ms: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

    fun dayTimeText(ms: Long): String = SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(Date(ms))

    fun statusLine(s: LockState, now: Long): String {
        val rem = formatRemaining(s.lockEndMs - now)
        if (blockingNow(s, now)) {
            val end = currentWindowEnd(s, now)?.let { " until ${timeText(it)}" } ?: ""
            return "Blocking now$end · lock ends in $rem"
        }
        val next = nextWindowStart(s, now)?.takeIf { it < s.lockEndMs }
        return if (next != null) "Next block ${dayTimeText(next)} · lock ends in $rem"
        else "Lock ends in $rem"
    }
}
