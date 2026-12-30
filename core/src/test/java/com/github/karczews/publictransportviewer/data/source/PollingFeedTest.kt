package com.github.karczews.publictransportviewer.data.source

import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PollingFeedTest {

    private val interval = 5.seconds

    @Test
    fun `emits immediately then on each interval tick`() = runTest {
        var fetchCount = 0
        val feed = PollingFeed(interval, initialValue = emptyList<Int>())
        val values = mutableListOf<List<Int>>()
        val job = backgroundScope.launch {
            feed
                .observe {
                    fetchCount++
                    listOf(fetchCount)
                }
                .collect { values += it }
        }

        runCurrent()
        assertEquals(listOf(listOf(1)), values)
        assertEquals(1, fetchCount)

        advanceTimeBy(interval.inWholeMilliseconds - 1)
        runCurrent()
        assertEquals(1, fetchCount)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, fetchCount)
        assertEquals(listOf(listOf(1), listOf(2)), values)

        advanceTimeBy(interval.inWholeMilliseconds)
        runCurrent()
        assertEquals(3, fetchCount)
        assertEquals(listOf(listOf(1), listOf(2), listOf(3)), values)

        job.cancel()
    }

    @Test
    fun `falls back to cached value on failure and emits every tick without deduping`() = runTest {
        var calls = 0
        var fail = false
        val feed = PollingFeed(interval, initialValue = emptyList<Int>())
        val values = mutableListOf<List<Int>>()
        backgroundScope.launch {
            feed
                .observe {
                    calls++
                    if (fail) throw IOException("offline")
                    listOf(calls)
                }
                .collect { values += it }
        }

        runCurrent()
        assertEquals(listOf(listOf(1)), values)

        fail = true
        advanceTimeBy(interval.inWholeMilliseconds)
        runCurrent()
        assertEquals(listOf(listOf(1), listOf(1)), values)

        fail = false
        advanceTimeBy(interval.inWholeMilliseconds)
        runCurrent()
        assertEquals(listOf(listOf(1), listOf(1), listOf(3)), values)

        fail = true
        advanceTimeBy(interval.inWholeMilliseconds)
        runCurrent()
        assertEquals(listOf(listOf(1), listOf(1), listOf(3), listOf(3)), values)
        assertEquals(4, calls)
    }

    @Test
    fun `emits initial value when the first fetch fails`() = runTest {
        val feed = PollingFeed(interval, initialValue = listOf(-1))
        val values = mutableListOf<List<Int>>()
        backgroundScope.launch {
            feed.observe { throw IOException("offline") }.collect { values += it }
        }

        runCurrent()

        assertEquals(listOf(listOf(-1)), values)
    }

    @Test
    fun `cache survives re-collection`() = runTest {
        var calls = 0
        var fail = false
        val feed = PollingFeed(interval, initialValue = emptyList<Int>())

        val first =
            feed
                .observe {
                    calls++
                    if (fail) throw IOException("offline")
                    listOf(calls)
                }
                .first()
        assertEquals(listOf(1), first)

        fail = true
        val second = feed.observe { throw IOException("offline") }.first()
        assertEquals(listOf(1), second)
    }

    @Test
    fun `waits interval after a slow fetch completes`() = runTest {
        val fetchStartTimes = mutableListOf<Long>()
        val feed = PollingFeed(interval, initialValue = emptyList<Int>())
        backgroundScope.launch {
            feed
                .observe {
                    fetchStartTimes += testScheduler.currentTime
                    delay(2.seconds)
                    listOf(1)
                }
                .collect {}
        }

        runCurrent()
        assertEquals(listOf(0L), fetchStartTimes)

        advanceTimeBy(2_000)
        runCurrent()
        advanceTimeBy(4_999)
        runCurrent()
        assertEquals(listOf(0L), fetchStartTimes)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(0L, 7_000L), fetchStartTimes)
    }

    @Test
    fun `shares cached value across concurrent collectors`() = runTest {
        val feed = PollingFeed(interval, initialValue = emptyList<Int>())
        val values = mutableListOf<List<Int>>()
        backgroundScope.launch {
            feed.observe { listOf(1) }.collect { values += it }
        }
        runCurrent()

        backgroundScope.launch {
            feed.observe { throw IOException("offline") }.collect { values += it }
        }
        runCurrent()

        assertEquals(listOf(listOf(1), listOf(1)), values)
    }

    @Test
    fun `rethrows cancellation from fetch`() = runTest {
        val feed = PollingFeed(interval, initialValue = emptyList<Int>())

        val error = runCatching {
            feed.observe { throw CancellationException("cancelled") }.collect {}
        }
            .exceptionOrNull()

        assertTrue(error is CancellationException)
        assertEquals("cancelled", error?.message)
    }

    @Test
    fun `cancelling the collector stops polling`() = runTest {
        var fetchCount = 0
        val feed = PollingFeed(interval, initialValue = emptyList<Int>())
        val job = backgroundScope.launch {
            feed
                .observe {
                    fetchCount++
                    listOf(fetchCount)
                }
                .collect {}
        }

        runCurrent()
        assertEquals(1, fetchCount)

        job.cancel()
        advanceTimeBy(interval.inWholeMilliseconds * 3)
        runCurrent()

        assertEquals(1, fetchCount)
    }

    @Test
    fun `rejects non-positive interval`() {
        assertThrows(IllegalArgumentException::class.java) {
            PollingFeed(Duration.ZERO, emptyList<Int>())
        }
        assertThrows(IllegalArgumentException::class.java) {
            PollingFeed((-1).seconds, emptyList<Int>())
        }
    }

    @Test
    fun `invokes onFailure and falls back to cached value on failure`() = runTest {
        val failures = mutableListOf<Throwable>()
        val feed = PollingFeed(interval, initialValue = listOf(-1), onFailure = { failures += it })
        val values = mutableListOf<List<Int>>()
        backgroundScope.launch {
            feed.observe { throw IOException("offline") }.collect { values += it }
        }

        runCurrent()

        assertEquals(listOf(listOf(-1)), values)
        assertEquals(1, failures.size)
        assertTrue(failures[0] is IOException)
    }

    @Test
    fun `later-started fetch wins cache over earlier slow fetch`() = runTest {
        val feed = PollingFeed(60.seconds, emptyList<Int>())
        backgroundScope.launch {
            feed
                .observe {
                    delay(10.seconds)
                    listOf(1)
                }
                .collect {}
        }
        runCurrent()

        backgroundScope.launch {
            feed
                .observe {
                    delay(1.seconds)
                    listOf(2)
                }
                .collect {}
        }
        runCurrent()

        advanceTimeBy(1_000)
        runCurrent()
        advanceTimeBy(9_000)
        runCurrent()

        val cached = feed.observe { throw IOException("offline") }.first()
        assertEquals(listOf(2), cached)
    }
}
