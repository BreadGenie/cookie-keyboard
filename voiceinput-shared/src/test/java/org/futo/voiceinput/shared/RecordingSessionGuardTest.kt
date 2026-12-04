package org.futo.voiceinput.shared

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

/**
 * A failure observed after reset()/cancel() closed the feed queue belongs to an ended
 * session: it must not report modelLoadingFailed on top of the outcome that already won.
 */
class RecordingSessionGuardTest {
    private class QueuedDispatcher : CoroutineDispatcher() {
        private val callbacks = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            callbacks.addLast(block)
        }

        fun drain() {
            while (callbacks.isNotEmpty()) callbacks.removeFirst().run()
        }
    }

    @Test
    fun queuedFinalCannotPublishAfterResetEvenWhenANewSessionFinishes() = runBlocking {
        val dispatcher = QueuedDispatcher()
        val guard = RecordingSessionGuard(dispatcher)
        val reports = mutableListOf<String>()
        val earlier = guard.begin()
        launch(start = CoroutineStart.UNDISPATCHED) {
            guard.report(earlier) { reports.add("stale final") }
        }

        val current = guard.begin()
        launch(start = CoroutineStart.UNDISPATCHED) {
            guard.report(current) { reports.add("current final") }
        }
        dispatcher.drain()

        assertEquals(listOf("current final"), reports)
    }

    @Test
    fun finalAndFailureCompeteForTheSameTerminalReport() = runBlocking {
        val dispatcher = QueuedDispatcher()
        val guard = RecordingSessionGuard(dispatcher)
        val reports = mutableListOf<String>()
        val epoch = guard.begin()
        launch(start = CoroutineStart.UNDISPATCHED) {
            guard.report(epoch) { reports.add("failure") }
        }
        launch(start = CoroutineStart.UNDISPATCHED) {
            guard.report(epoch) { reports.add("final") }
        }
        dispatcher.drain()

        assertEquals(listOf("failure"), reports)
    }

    @Test
    fun cancellingModelJobSuppressesItsQueuedFinal() = runBlocking {
        val dispatcher = QueuedDispatcher()
        val guard = RecordingSessionGuard(dispatcher)
        val epoch = guard.begin()
        var delivered = false
        val modelJob = launch(start = CoroutineStart.UNDISPATCHED) {
            guard.report(epoch) { delivered = true }
        }
        modelJob.cancel()
        dispatcher.drain()
        modelJob.join()

        assertFalse(delivered)
    }

    @Test
    fun currentSessionReportsItsOwnFailureExactlyOnce() {
        val guard = RecordingSessionGuard()
        val epoch = guard.begin()
        assertTrue(guard.claim(epoch))
        assertFalse(guard.claim(epoch))
    }

    @Test
    fun resetOrCancelMakesALateFailureStale() {
        val guard = RecordingSessionGuard()
        val recording = guard.begin()
        guard.begin() // reset()/cancel() closed the feed queue
        assertFalse(guard.claim(recording))
    }

    @Test
    fun aNewSessionReportsEvenAfterAnEarlierSessionWasSuppressed() {
        val guard = RecordingSessionGuard()
        val first = guard.begin()
        guard.begin()
        assertFalse(guard.claim(first))
        val second = guard.current()
        assertTrue(guard.claim(second))
    }

    @Test
    fun resetDuringAReportedFailureEndsTheSession() {
        val guard = RecordingSessionGuard()
        val epoch = guard.begin()
        assertTrue(guard.claim(epoch))
        guard.begin() // the failure handler itself calls reset()
        assertFalse(guard.claim(epoch))
    }

    @Test
    fun concurrentPreloadAndRecorderFailuresReportExactlyOneTerminalOutcome() {
        val guard = RecordingSessionGuard()
        repeat(50) {
            val epoch = guard.begin()
            val start = CountDownLatch(1)
            val winners = AtomicInteger()
            val threads = (0 until 4).map {
                Thread {
                    start.await()
                    if(guard.claim(epoch)) winners.incrementAndGet()
                }
            }
            threads.forEach { it.start() }
            start.countDown()
            threads.forEach { it.join() }
            assertEquals(1, winners.get())
        }
    }
}
