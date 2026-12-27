package com.kineticcar.app

import org.junit.Assert.*
import org.junit.Test

class CallbackGenerationGateTest {
    @Test fun disconnectInvalidatesQueuedSuccess() { val gate = CallbackGenerationGate(); val token = gate.advance(); gate.advance(); assertFalse(gate.isCurrent(token)) }
    @Test fun newAttemptInvalidatesOldFailure() { val gate = CallbackGenerationGate(); val old = gate.advance(); val current = gate.advance(); assertFalse(gate.isCurrent(old)); assertTrue(gate.isCurrent(current)) }
    @Test fun timeoutFailureRemainsCurrentUntilNextAttempt() { val gate = CallbackGenerationGate(); val timedOut = gate.advance(); assertTrue(gate.isCurrent(timedOut)); gate.advance(); assertFalse(gate.isCurrent(timedOut)) }
    @Test fun disconnectInvalidatesAllQueuedCallbacks() { val gate = CallbackGenerationGate(); val attempt = gate.advance(); assertTrue(gate.isCurrent(attempt)); gate.advance(); assertFalse(gate.isCurrent(attempt)) }
}
