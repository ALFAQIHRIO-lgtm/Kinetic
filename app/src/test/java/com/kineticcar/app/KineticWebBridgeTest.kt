package com.kineticcar.app

import android.app.Activity
import org.json.JSONObject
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
            assertTrue(capabilities.contains("\"bridgeVersion\":\"3\""))
            assertTrue(capabilities.contains("\"diagnosticStatus\":true"))
            assertTrue(capabilities.contains("\"classicConnect\":true"))
            assertTrue(capabilities.contains("\"bleConnect\":false"))
            assertTrue(capabilities.contains("\"rawTransportAccess\":false"))
            assertTrue(capabilities.contains("\"diagnosticCommandApi\":true"))
            assertTrue(capabilities.contains("\"xtoolA30mProtocolVerified\":false"))
        } finally {
            bridge.close()
        }
    }

    @Test
    fun diagnosticStatusReportsStableLifecycleFieldsAcrossFailureAndReset() {
        val session = DiagnosticSessionController()
        val bridge = KineticWebBridge(mock(Activity::class.java), session)
        try {
            val initial = JSONObject(bridge.getDiagnosticStatus())
            assertEquals("IDLE", initial.getString("state"))
            assertTrue(!initial.getBoolean("canSendDiagnosticCommands"))
            assertEquals("", initial.getString("lastError"))
            assertEquals("", initial.getString("verifiedProtocol"))

            session.fail("Bluetooth transport disconnected")
            val failed = JSONObject(bridge.getDiagnosticStatus())
            assertEquals("ERROR", failed.getString("state"))
            assertEquals("Bluetooth transport disconnected", failed.getString("lastError"))
            assertTrue(!failed.getBoolean("canSendDiagnosticCommands"))
            assertEquals("", failed.getString("verifiedProtocol"))

            session.reset()
            val reset = JSONObject(bridge.getDiagnosticStatus())
            assertEquals("IDLE", reset.getString("state"))
            assertEquals("", reset.getString("lastError"))
            assertTrue(!reset.getBoolean("canSendDiagnosticCommands"))
            assertEquals("", reset.getString("verifiedProtocol"))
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
            assertTrue(bridge.getDiagnosticStatus().contains("\"canSendDiagnosticCommands\":false"))

            session.moveTo(DiagnosticSessionState.PROTOCOL_VERIFIED)
            session.moveTo(DiagnosticSessionState.SESSION_READY)
            assertTrue(bridge.getDiagnosticStatus().contains("\"canSendDiagnosticCommands\":true"))
        } finally {
            bridge.close()
        }
    }
    @Test
    fun missingElmPromptDisconnectsSessionAndRequestsReconnect() {
        val session = DiagnosticSessionController()
        session.moveTo(DiagnosticSessionState.PERMISSION_GRANTED)
        session.moveTo(DiagnosticSessionState.DEVICE_PAIRED)
        session.moveTo(DiagnosticSessionState.TRANSPORT_CONNECTING)
        session.moveTo(DiagnosticSessionState.TRANSPORT_CONNECTED)
        session.moveTo(DiagnosticSessionState.PROTOCOL_VERIFICATION_REQUIRED)
        session.moveTo(DiagnosticSessionState.PROTOCOL_VERIFIED)
        session.moveTo(DiagnosticSessionState.SESSION_READY)
        val writes = mutableListOf<String>()
        val channel = object : Elm327Channel {
            override fun write(bytes: ByteArray) { writes.add(String(bytes, Charsets.US_ASCII)) }
            override fun readAvailable(timeoutMs: Long): ByteArray = ByteArray(0)
            override fun close() = Unit
        }
        val bridge = KineticWebBridge(mock(Activity::class.java), session)
        val engine = Elm327ProtocolEngine(channel, responseTimeoutMs = 250)
        KineticWebBridge::class.java.getDeclaredField("engine").apply { isAccessible = true; set(bridge, engine) }
        try {
            val first = JSONObject(bridge.executeDiagnosticCommand("010C"))
            assertEquals(false, first.getBoolean("ok"))
            assertEquals(DiagnosticSessionState.SESSION_READY, session.state)
            val next = JSONObject(bridge.executeDiagnosticCommand("010D"))
            assertEquals(false, next.getBoolean("ok"))
            assertTrue(next.getString("error").contains("أعد الاتصال"))
            assertEquals(DiagnosticSessionState.IDLE, session.state)
            assertEquals(false, JSONObject(bridge.getDiagnosticStatus()).getBoolean("canSendDiagnosticCommands"))
            assertEquals(listOf("010C\r"), writes)
        } finally { bridge.close() }
    }

}
