package com.appblocker.timelock

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

data class Schedule(
    val startMinute: Int,
    val endMinute: Int,
    val startDate: Long = 0L,   // epoch millis, 0 = no start limit
    val endDate: Long = 0L,     // epoch millis, 0 = no end limit
    val activeDays: Set<Int> = emptySet() // Calendar.MONDAY..SUNDAY; empty = all days
) {
    /** True if current time-of-day falls in [startMinute..endMinute], handles overnight. */
    fun contains(nowMinute: Int): Boolean {
        return if (startMinute <= endMinute) {
            nowMinute in startMinute..endMinute
        } else {
            nowMinute >= startMinute || nowMinute <= endMinute
        }
    }

    /** True if today's date is within the date range AND is an active day-of-week. */
    fun isActiveToday(): Boolean {
        val cal = Calendar.getInstance()
        val now = cal.timeInMillis

        // Date range check
        if (startDate != 0L) {
            val start = Calendar.getInstance().apply {
                timeInMillis = startDate
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            if (now < start) return false
        }
        if (endDate != 0L) {
            val end = Calendar.getInstance().apply {
                timeInMillis = endDate
                set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59)
                set(Calendar.SECOND, 59); set(Calendar.MILLISECOND, 999)
            }.timeInMillis
            if (now > end) return false
        }

        // Day of week check
        if (activeDays.isNotEmpty()) {
            val todayDow = cal.get(Calendar.DAY_OF_WEEK)
            if (todayDow !in activeDays) return false
        }

        return true
    }

    fun format(): String {
        fun fmtTime(m: Int) = String.format("%02d:%02d", m / 60, m % 60)
        val sdf = SimpleDateFormat("dd MMM yyyy", Locale.getDefault())

        val timePart = "${fmtTime(startMinute)} - ${fmtTime(endMinute)}"

        val dayNames = mapOf(
            Calendar.MONDAY to "Mon", Calendar.TUESDAY to "Tue",
            Calendar.WEDNESDAY to "Wed", Calendar.THURSDAY to "Thu",
            Calendar.FRIDAY to "Fri", Calendar.SATURDAY to "Sat",
            Calendar.SUNDAY to "Sun"
        )
        val daysPart = if (activeDays.isEmpty()) "Every day"
        else activeDays.sortedBy { if (it == Calendar.SUNDAY) 8 else it }
            .mapNotNull { dayNames[it] }.joinToString(", ")

        val datePart = when {
            startDate != 0L && endDate != 0L ->
                "${sdf.format(Date(startDate))} → ${sdf.format(Date(endDate))}"
            startDate != 0L -> "From ${sdf.format(Date(startDate))}"
            endDate != 0L -> "Until ${sdf.format(Date(endDate))}"
            else -> ""
        }

        return buildString {
            append(timePart)
            append(" · $daysPart")
            if (datePart.isNotEmpty()) append("\n$datePart")
        }
    }
}

object BlockRepository {

    private const val PREFS = "app_blocker_prefs"
    private const val KEY_ALWAYS = "always_blocked"
    private const val KEY_SCHEDULES = "schedules"
    private const val KEY_PREVENT_REINSTALL = "prevent_reinstall"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getAlwaysBlocked(context: Context): MutableSet<String> {
        val raw = prefs(context).getString(KEY_ALWAYS, "[]") ?: "[]"
        val arr = JSONArray(raw)
        val set = mutableSetOf<String>()
        for (i in 0 until arr.length()) set.add(arr.getString(i))
        return set
    }

    fun setAlwaysBlocked(context: Context, pkg: String, blocked: Boolean) {
        val set = getAlwaysBlocked(context)
        if (blocked) set.add(pkg) else set.remove(pkg)
        val arr = JSONArray()
        set.forEach { arr.put(it) }
        prefs(context).edit().putString(KEY_ALWAYS, arr.toString()).apply()
    }

    fun getSchedules(context: Context): MutableMap<String, Schedule> {
        val raw = prefs(context).getString(KEY_SCHEDULES, "{}") ?: "{}"
        val obj = JSONObject(raw)
        val map = mutableMapOf<String, Schedule>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val pkg = keys.next()
            val entry = obj.getJSONObject(pkg)
            val daysArr = entry.optJSONArray("days")
            val days = mutableSetOf<Int>()
            if (daysArr != null) for (i in 0 until daysArr.length()) days.add(daysArr.getInt(i))
            map[pkg] = Schedule(
                startMinute = entry.getInt("start"),
                endMinute = entry.getInt("end"),
                startDate = entry.optLong("startDate", 0L),
                endDate = entry.optLong("endDate", 0L),
                activeDays = days
            )
        }
        return map
    }

    // ── Master PIN ───────────────────────────────────────────────────────────
    private const val KEY_MASTER_PIN = "master_pin"

    /** Returns existing PIN or generates a new 6-digit one. Never shown until all blocks expire. */
    fun getOrCreatePin(context: Context): String {
        val p = prefs(context)
        var pin = p.getString(KEY_MASTER_PIN, null)
        if (pin == null) {
            pin = (100000..999999).random().toString()
            p.edit().putString(KEY_MASTER_PIN, pin).apply()
        }
        return pin
    }

    /**
     * Returns the PIN only when ALL blocks have expired:
     * - No always-blocked apps
     * - Every schedule has a non-zero endDate that is in the past
     */
    fun getPinIfAllExpired(context: Context): String? {
        if (getAlwaysBlocked(context).isNotEmpty()) return null
        val schedules = getSchedules(context)
        if (schedules.isEmpty()) return null
        val now = System.currentTimeMillis()
        for ((_, schedule) in schedules) {
            if (schedule.endDate == 0L || schedule.endDate > now) return null
        }
        return prefs(context).getString(KEY_MASTER_PIN, null)
    }

    /** True if any app is still in an active block period. */
    fun hasAnyActiveBlock(context: Context): Boolean {
        if (getAlwaysBlocked(context).isNotEmpty()) return true
        val now = System.currentTimeMillis()
        return getSchedules(context).any { (_, s) -> s.endDate == 0L || s.endDate > now }
    }

    fun clearPin(context: Context) {
        prefs(context).edit().remove(KEY_MASTER_PIN).apply()
    }
    // ────────────────────────────────────────────────────────────────────────

    fun setSchedule(context: Context, pkg: String, schedule: Schedule?) {
        val map = getSchedules(context)
        if (schedule == null) map.remove(pkg) else {
            map[pkg] = schedule
            getOrCreatePin(context) // ensure PIN exists whenever a schedule is added
        }
        val obj = JSONObject()
        map.forEach { (p, s) ->
            val entry = JSONObject()
            entry.put("start", s.startMinute)
            entry.put("end", s.endMinute)
            entry.put("startDate", s.startDate)
            entry.put("endDate", s.endDate)
            val daysArr = JSONArray()
            s.activeDays.forEach { daysArr.put(it) }
            entry.put("days", daysArr)
            obj.put(p, entry)
        }
        prefs(context).edit().putString(KEY_SCHEDULES, obj.toString()).apply()
    }

    fun getPreventReinstall(context: Context): MutableSet<String> {
        val raw = prefs(context).getString(KEY_PREVENT_REINSTALL, "[]") ?: "[]"
        val arr = JSONArray(raw)
        val set = mutableSetOf<String>()
        for (i in 0 until arr.length()) set.add(arr.getString(i))
        return set
    }

    fun setPreventReinstall(context: Context, pkg: String, prevent: Boolean) {
        val set = getPreventReinstall(context)
        if (prevent) set.add(pkg) else set.remove(pkg)
        val arr = JSONArray()
        set.forEach { arr.put(it) }
        prefs(context).edit().putString(KEY_PREVENT_REINSTALL, arr.toString()).apply()
    }

    fun shouldPreventReinstall(context: Context, pkg: String): Boolean =
        getPreventReinstall(context).contains(pkg)

    fun isBlockedNow(context: Context, pkg: String): Boolean {
        if (getAlwaysBlocked(context).contains(pkg)) return true
        val schedule = getSchedules(context)[pkg] ?: return false
        if (!schedule.isActiveToday()) return false
        val cal = Calendar.getInstance()
        val nowMinute = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return schedule.contains(nowMinute)
    }
}
