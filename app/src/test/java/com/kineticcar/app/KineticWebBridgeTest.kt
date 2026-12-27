package com.kineticcar.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KineticWebBridgeTest {
    @Test
    fun bridgeExposesStableVersionedReadOnlyCapabilities() {
        val bridge = KineticWebBridge { DiagnosticSessionState.IDLE }

        assertEquals("1", bridge.getBridgeVersion())
        val capabilities = bridge.getCapabilities()
        assertTrue(capabilities.contains("\"bridgeVersion\":\"1\""))
        assertTrue(capabilities.contains("\"diagnosticStatus\":true"))
        assertTrue(capabilities.contains("\"bluetoothConnect\":false"))
        assertTrue(capabilities.contains("\"rawTransportAccess\":false"))
        assertTrue(capabilities.contains("\"diagnosticCommandApi\":false"))
        assertTrue(capabilities.contains("\"xtoolA30mProtocolVerified\":false"))
    }

    @Test
    fun diagnosticStatusNeverEnablesCommandsBeforeSessionReady() {
        var state = DiagnosticSessionState.TRANSPORT_CONNECTED
        val bridge = KineticWebBridge { state }

        assertTrue(bridge.getDiagnosticStatus().contains("\"canSendDiagnosticCommands\":false"))

        state = DiagnosticSessionState.SESSION_READY
        assertTrue(bridge.getDiagnosticStatus().contains("\"canSendDiagnosticCommands\":true"))
    }
}
