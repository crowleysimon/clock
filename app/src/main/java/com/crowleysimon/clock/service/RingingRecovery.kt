package com.crowleysimon.clock.service

/** State needed to recover a consumed alarm without duplicating its transition. */
data class AlarmFire(
    val id: String,
    val firedAtEpochMs: Long,
    val autoStopAtEpochMs: Long? = null,
    val isOneShot: Boolean = false,
    val wasEnabled: Boolean = true,
    val transitionComplete: Boolean = false,
    val wasSnoozed: Boolean = false,
)

data class RingingRecovery(
    val active: AlarmFire? = null,
    val pending: List<AlarmFire> = emptyList(),
)
