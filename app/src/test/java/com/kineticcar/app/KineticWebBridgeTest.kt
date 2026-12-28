package com.kineticcar.app

import android.app.Activity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class KineticWebBridgeTest {
    @Test
    fun bridgeExposesVersionedNativeClassicCapabilitiesWithoutRawTransportAccess() {
        val session = DiagnosticSessionController()
        val bridge = KineticWebBridge(mock(Activity::class.java), session)

        try {
            assertEquals("3", bridge.getBridgeVersion())
            val capabilities = bridge.getCapabilities()
            assertTrue(capabilities.contains("\\"bridgeVersion\\":\\"3\\""))
            assertTrue(capabilities.contains("\\"diagnosticStatus\\":true"))
            assertTrue(capabilities.contains("\\"classicConnect\\":true"))
            assertTrue(capabilities.contains("\\"bleConnect\\":false"))
            assertTrue(capabilities.contains("\\"rawTransportAccess\\":false"))
            assertTrue(capabilities.contains("\\"diagnosticCommandApi\\":true"))
            assertTrue(capabilities.contains("\\"xtoolA30mProtocolVerified\\":false"))
        } finally {
            bridge.close()
        }
    }

    @Test
    fun diagnosticStatusEnablesCommandsOnlyAfterVerifiedReadyState() {
        val session = DiagnosticSessionController()
        val bridge = KineticWebBridge(mock(Activity::class.java), session)
        try {
            session.moveTo(DiagnosticSessionState.PERMISSION_GRANTED)
            session.moveTo(DiagnosticSessionState.DEVICE_PAIRED)
            session.moveTo(DiagnosticSessionState.TRANSPORT_CONNECTING)
            session.moveTo(DiagnosticSessionState.TRANSPORT_CONNECTED)
            session.moveTo(DiagnosticSessionState.PROTOCOL_VERIFICATION_REQUIRED)
            assertTrue(bridge.getDiagnosticStatus().contains("\\"canSendDiagnosticCommands\\":false"))

            session.moveTo(DiagnosticSessionState.PROTOCOL_VERIFIED)
            session.moveTo(DiagnosticSessionState.SESSION_READY)
            assertTrue(bridge.getDiagnosticStatus().contains("\\"canSendDiagnosticCommands\\":true"))
        } finally {
            bridge.close()
        }
    }
}
