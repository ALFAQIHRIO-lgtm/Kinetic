package com.kineticcar.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallbackGenerationGateTest {
    @Test
    fun disconnectInvalidatesQueuedSuccessCallback() {
        val gate = CallbackGenerationGate()
        val attempt = gate.advance()
        gate.advance()
        var delivered = false

        assertFalse(gate.runIfCurrent(attempt) { delivered = true })
        assertFalse(delivered)
    }

    @Test
    fun newerAttemptInvalidatesOlderFailureCallback() {
        val gate = CallbackGenerationGate()
        val oldAttempt = gate.advance()
        val newAttempt = gate.advance()
        var delivered = false

        assertFalse(gate.runIfCurrent(oldAttempt) { delivered = true })
        assertTrue(gate.runIfCurrent(newAttempt) { delivered = true })
        assertTrue(delivered)
    }

    @Test
    fun timeoutFailureRemainsDeliverableUntilAnotherAttemptStarts() {
        val gate = CallbackGenerationGate()
        val timedOutAttempt = gate.advance()
        var deliveries = 0

        assertTrue(gate.runIfCurrent(timedOutAttempt) { deliveries++ })
        assertEquals(1, deliveries)

        gate.advance()
        assertFalse(gate.runIfCurrent(timedOutAttempt) { deliveries++ })
        assertEquals(1, deliveries)
    }

    @Test
    fun callbackCanReenterGateToStartANewGeneration() {
        val gate = CallbackGenerationGate()
        val attempt = gate.advance()
        var nextGeneration = 0L

        assertTrue(gate.runIfCurrent(attempt) { nextGeneration = gate.advance() })
        assertTrue(gate.isCurrent(nextGeneration))
        assertFalse(gate.isCurrent(attempt))
    }
}
