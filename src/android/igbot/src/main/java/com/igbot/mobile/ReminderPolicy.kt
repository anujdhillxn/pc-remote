package com.igbot.mobile

/** Notification backoff is separate from network retry backoff. No failed request advances it. */
object ReminderPolicy {
    const val HOUR = 60 * 60 * 1000L
    data class State(val nextAt: Long = 0, val step: Int = 0)
    fun due(total: Int, threshold: Int, now: Long, state: State): Boolean =
        total >= threshold.coerceAtLeast(1) && (now >= state.nextAt || state.nextAt > now + 8 * HOUR)
    fun afterNotification(now: Long, state: State): State =
        State(now + HOUR * (1L shl state.step.coerceIn(0, 3)), (state.step + 1).coerceIn(0, 3))
}
