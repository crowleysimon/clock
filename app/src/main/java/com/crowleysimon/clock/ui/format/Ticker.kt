package com.crowleysimon.clock.ui.format

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** Emits `now()` immediately and again after every interval (podcasts Ticker). */
internal fun nowTicker(now: () -> Long, intervalMs: Long): Flow<Long> = flow {
    while (true) {
        emit(now())
        delay(intervalMs)
    }
}
