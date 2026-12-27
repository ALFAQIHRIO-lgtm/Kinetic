package com.kineticcar.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticSessionControllerTest {
    @Test
    fun commandsAreBlockedUntilProtocolIsVerifiedAndSessionIsReady() {
        val controller = DiagnosticSessionController()
        assertFalse(controller.canSendDiagnosticCommands)

        assertTrue(controller.moveTo(DiagnosticSessionState.PERMISSION_GRANTED))
        assertTrue(controller.moveTo(DiagnosticSessionState.DEVICE_PAIRED))
        assertTrue(controller.moveTo(DiagnosticSessionState.TRANSPORT_CONNECTING))
        assertTrue(controller.moveTo(DiagnosticSessionState.TRANSPORT_CONNECTED))
        assertTrue(controller.moveTo(DiagnosticSessionState.PROTOCOL_VERIFICATION_REQUIRED))
        assertFalse(controller.canSendDiagnosticCommands)

        assertTrue(controller.moveTo(DiagnosticSessionState.PROTOCOL_VERIFIED))
        assertFalse(controller.canSendDiagnosticCommands)
        assertTrue(controller.moveTo(DiagnosticSessionState.SESSION_READY))
        assertTrue(controller.canSendDiagnosticCommands)
    }

    @Test
    fun sessionReadyCannotBeReachedBySkippingProtocolVerification() {
        val controller = DiagnosticSessionController()
        assertFalse(controller.moveTo(DiagnosticSessionState.SESSION_READY))
        assertEquals(DiagnosticSessionState.IDLE, controller.state)
        assertFalse(controller.canSendDiagnosticCommands)
    }

    @Test
    fun invalidTransitionsAreRejectedWithoutChangingState() {
        val controller = DiagnosticSessionController()
        assertTrue(controller.moveTo(DiagnosticSessionState.PERMISSION_GRANTED))
        assertFalse(controller.moveTo(DiagnosticSessionState.TRANSPORT_CONNECTED))
        assertEquals(DiagnosticSessionState.PERMISSION_GRANTED, controller.state)
    }

    @Test
    fun errorRequiresResetBeforeNormalTransitionsResume() {
        val controller = DiagnosticSessionController()
        controller.fail("test failure")
        assertEquals(DiagnosticSessionState.ERROR, controller.state)
        assertEquals("test failure", controller.lastError)
        assertFalse(controller.canSendDiagnosticCommands)
        assertFalse(controller.moveTo(DiagnosticSessionState.PERMISSION_GRANTED))

        controller.reset()
        assertEquals(DiagnosticSessionState.IDLE, controller.state)
        assertNull(controller.lastError)
        assertTrue(controller.moveTo(DiagnosticSessionState.PERMISSION_GRANTED))
    }

    @Test
    fun pairedDeviceCanReturnToIdleAndRestart() {
        val controller = DiagnosticSessionController()
        assertTrue(controller.moveTo(DiagnosticSessionState.DEVICE_PAIRED))
        assertTrue(controller.moveTo(DiagnosticSessionState.IDLE))
        assertTrue(controller.moveTo(DiagnosticSessionState.PERMISSION_REQUIRED))
    }
    @Test
    fun verifiedSessionCanReturnToPairedStateWithoutLeavingCommandsEnabled() {
        val controller = DiagnosticSessionController()
        assertTrue(controller.moveTo(DiagnosticSessionState.DEVICE_PAIRED))
        assertTrue(controller.moveTo(DiagnosticSessionState.TRANSPORT_CONNECTING))
        assertTrue(controller.moveTo(DiagnosticSessionState.TRANSPORT_CONNECTED))
        assertTrue(controller.moveTo(DiagnosticSessionState.PROTOCOL_VERIFICATION_REQUIRED))
        assertTrue(controller.moveTo(DiagnosticSessionState.PROTOCOL_VERIFIED))
        assertTrue(controller.moveTo(DiagnosticSessionState.SESSION_READY))
        assertTrue(controller.canSendDiagnosticCommands)

        assertTrue(controller.moveTo(DiagnosticSessionState.DEVICE_PAIRED))
        assertFalse(controller.canSendDiagnosticCommands)
        assertEquals(DiagnosticSessionState.DEVICE_PAIRED, controller.state)
    }

    @Test
    fun movingOutOfErrorClearsPreviousError() {
        val controller = DiagnosticSessionController()
        controller.fail("Bluetooth permission denied")
        assertEquals("Bluetooth permission denied", controller.lastError)

        assertTrue(controller.moveTo(DiagnosticSessionState.IDLE))
        assertNull(controller.lastError)
    }

    @Test
    fun transportFailureNeverEnablesDiagnosticCommands() {
        val controller = DiagnosticSessionController()
        assertTrue(controller.moveTo(DiagnosticSessionState.DEVICE_PAIRED))
        assertTrue(controller.moveTo(DiagnosticSessionState.TRANSPORT_CONNECTING))
        controller.fail("Connection timed out")

        assertEquals(DiagnosticSessionState.ERROR, controller.state)
        assertFalse(controller.canSendDiagnosticCommands)
        assertEquals("Connection timed out", controller.lastError)
    }

}
