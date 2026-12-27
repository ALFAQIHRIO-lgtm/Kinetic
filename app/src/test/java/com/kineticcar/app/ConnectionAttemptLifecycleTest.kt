package com.kineticcar.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class ConnectionAttemptLifecycleTest {
    @Test
    fun onlyOneTerminalPathCanCompleteAnAttempt() {
        val lifecycle = ConnectionAttemptLifecycle()
        assertTrue(lifecycle.tryComplete())
        assertFalse(lifecycle.tryComplete())
        assertTrue(lifecycle.isCompleted())
    }

    @Test
    fun completionIsVisibleToWorkerBeforeStartingTransport() {
        val lifecycle = ConnectionAttemptLifecycle()
        lifecycle.tryComplete()
        var transportStarted = false

        if (!lifecycle.isCompleted()) transportStarted = true

        assertFalse(transportStarted)
    }

    @Test
    fun timeoutAndWorkerRaceHasExactlyOneWinner() {
        val lifecycle = ConnectionAttemptLifecycle()
        val ready = CountDownLatch(1)
        val finished = CountDownLatch(2)
        val winners = AtomicInteger(0)

        repeat(2) {
            Thread {
                ready.await()
                if (lifecycle.tryComplete()) winners.incrementAndGet()
                finished.countDown()
            }.start()
        }

        ready.countDown()
        finished.await()
        assertTrue(lifecycle.isCompleted())
        assertTrue(winners.get() == 1)
    }

    @Test
    fun cancelledAttemptCannotBeCompletedAgainByLateWorker() {
        val lifecycle = ConnectionAttemptLifecycle()
        assertTrue(lifecycle.tryComplete()) // cancellation/timeout wins
        assertFalse(lifecycle.tryComplete()) // late worker returns
    }
}
