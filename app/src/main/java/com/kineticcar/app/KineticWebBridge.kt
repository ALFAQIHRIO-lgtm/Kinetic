package com.kineticcar.app

import android.webkit.JavascriptInterface
import androidx.annotation.Keep

/**
 * Read-only, versioned JavaScript bridge contract.
 *
 * This class intentionally exposes status and capability metadata only.
 * It does not expose BluetoothDevice, sockets, byte writes, UUID selection,
 * arbitrary intents, filesystem access, or diagnostic command execution.
 *
 * Attach only to a WebView that loads trusted, app-owned content.
 */
@Keep
class KineticWebBridge(
    private val sessionState: () -> DiagnosticSessionState
) {
    @JavascriptInterface
    fun getBridgeVersion(): String = BRIDGE_VERSION

    @JavascriptInterface
    fun getDiagnosticStatus(): String {
        val state = sessionState()
        val commandsAllowed = state == DiagnosticSessionState.SESSION_READY
        return """{"state":"${state.name}","canSendDiagnosticCommands":$commandsAllowed}"""
    }

    @JavascriptInterface
    fun getCapabilities(): String =
        """{"bridgeVersion":"$BRIDGE_VERSION","diagnosticStatus":true,"pairedDeviceListing":false,"bluetoothConnect":false,"rawTransportAccess":false,"diagnosticCommandApi":false,"xtoolA30mProtocolVerified":false}"""

    companion object {
        const val BRIDGE_NAME = "KineticNative"
        const val BRIDGE_VERSION = "1"
    }
}
