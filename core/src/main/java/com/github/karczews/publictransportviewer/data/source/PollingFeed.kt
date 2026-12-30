package com.github.karczews.publictransportviewer.data.source

import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Polls a GTFS Realtime feed on a fixed cadence.
 *
 * Fetches immediately, then waits [interval] after each emission. A successful fetch updates the cached value; any
 * non-cancellation failure invokes [onFailure] and falls back to the last cached value (or [initialValue] before the
 * first success). [CancellationException] is rethrown so cancellation stops the feed instead of falling back — note
 * this includes `TimeoutCancellationException` from a `withTimeout` inside [observe]'s fetch, which terminates the feed
 * rather than falling back; do not wrap a fetch in `withTimeout` expecting the cached value. Each collector runs its
 * own loop, while the fallback cache is shared across collectors of the same instance and only advances to values from
 * later-started fetches, so a slow earlier fetch finishing late cannot regress it.
 */
class PollingFeed<T>(
    private val interval: Duration,
    private val initialValue: T,
    private val onFailure: (Throwable) -> Unit = {},
) {
    init {
        require(interval > Duration.ZERO) { "Polling interval must be positive, was $interval" }
    }

    @Volatile private var lastValue: T = initialValue
    private val cacheLock = Any()
    private var lastWriteSeq = -1L
    private val fetchSeq = AtomicLong(0)

    // Any non-cancellation fetch failure (network, parse, or enrichment DB) falls back to the cached value.
    @Suppress("TooGenericExceptionCaught")
    fun observe(fetch: suspend () -> T): Flow<T> = flow {
        while (true) {
            val seq = fetchSeq.incrementAndGet()
            val value =
                try {
                    val fetched = fetch()
                    synchronized(cacheLock) {
                        if (seq > lastWriteSeq) {
                            lastValue = fetched
                            lastWriteSeq = seq
                        }
                    }
                    fetched
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onFailure(e)
                    lastValue
                }
            emit(value)
            delay(interval)
        }
    }
}
