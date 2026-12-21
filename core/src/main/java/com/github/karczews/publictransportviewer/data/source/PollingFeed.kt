package com.github.karczews.publictransportviewer.data.source

import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Polls a GTFS Realtime feed on a fixed cadence.
 *
 * Fetches immediately, then waits [interval] after each emission. A successful fetch updates the cached value; any
 * non-cancellation failure falls back to the last cached value (or [initialValue] before the first success).
 * [CancellationException] is rethrown so cancellation (including per-fetch timeouts) stops the feed instead of falling
 * back. Each collector runs its own loop, while the cache is shared across collectors of the same instance.
 */
class PollingFeed<T>(
    private val interval: Duration,
    private val initialValue: T,
) {
    init {
        require(interval > Duration.ZERO) { "Polling interval must be positive, was $interval" }
    }

    @Volatile private var lastValue: T = initialValue

    fun observe(fetch: suspend () -> T): Flow<T> = flow {
        while (true) {
            val value =
                try {
                    fetch().also { lastValue = it }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    lastValue
                }
            emit(value)
            delay(interval)
        }
    }
}
