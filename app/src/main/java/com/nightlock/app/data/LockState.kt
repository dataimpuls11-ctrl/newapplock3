package com.nightlock.app.data

import java.util.Calendar

/**
 * Everything the blocker needs. Immutable snapshot, cached in memory so the
 * accessibility service never touches disk on the hot path.
 *
 * @param days     Calendar.DAY_OF_WEEK values (1=Sunday..7=Saturday) on which a night window STARTS.
 *                 A window that crosses midnight belongs to the day it starts on.
 * @param startMin night window start, minutes after midnight (0..1439)
 * @param endMin   night window end, minutes after midnight. If endMin <= startMin the window crosses midnight.
 * @param lockStartMs / lockEndMs  the lock period. lockEndMs == 0 means no lock has been started.
 */
data class LockState(
    val targets: Set<String> = emptySet(),
    val days: Set<Int> = setOf(
        Calendar.SUNDAY, Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY,
        Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY
    ),
    val startMin: Int = 22 * 60,
    val endMin: Int = 6 * 60,
    val lockStartMs: Long = 0L,
    val lockEndMs: Long = 0L,
)
