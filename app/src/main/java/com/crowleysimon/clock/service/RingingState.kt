package com.crowleysimon.clock.service

/**
 * Something is ringing right now (a timer or an alarm); `id` identifies which.
 * `detail` is the alarm's set time (HH:MM) or the timer's original duration.
 */
data class RingingState(
    val id: String,
    val isAlarm: Boolean,
    val detail: String = "",
)
