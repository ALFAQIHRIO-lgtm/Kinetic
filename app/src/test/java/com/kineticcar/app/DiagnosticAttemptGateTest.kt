package com.kineticcar.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticAttemptGateTest {
    @Test
    fun invalidatingAnAttemptPreventsStaleWorkFromPublishingState() {
        val gate = DiagnosticAttemptGate()
        val firstAttempt = gate.begin()

        assertTrue(gate.isCurrent(firstAttempt))

        gate.invalidate()
        assertFalse(gate.isCurrent(firstAttempt))

        val secondAttempt = gate.begin()
        assertFalse(gate.isCurrent(firstAttempt))
        assertTrue(gate.isCurrent(secondAttempt))
    }
}
