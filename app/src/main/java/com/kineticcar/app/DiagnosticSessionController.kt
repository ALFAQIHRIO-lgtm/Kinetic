package com.kineticcar.app

/**
 * Explicit diagnostic-session lifecycle.
 *
 * Bluetooth pairing/transport connectivity are deliberately distinct from
 * protocol verification and a ready vehicle diagnostic session.
 */
enum class DiagnosticSessionState {
    IDLE,
    PERMISSION_REQUIRED,
    PERMISSION_GRANTED,
    DEVICE_NOT_PAIRED,
    DEVICE_PAIRED,
    TRANSPORT_CONNECTING,
    TRANSPORT_CONNECTED,
    PROTOCOL_VERIFICATION_REQUIRED,
    PROTOCOL_VERIFIED,
    SESSION_READY,
    ERROR
}

class DiagnosticSessionController {
    @Volatile
    var state: DiagnosticSessionState = DiagnosticSessionState.IDLE
        private set

    @Volatile
    var lastError: String? = null
        private set

    /** No command may be sent before a verified protocol and ready session. */
    val canSendDiagnosticCommands: Boolean
        get() = state == DiagnosticSessionState.SESSION_READY

    @Synchronized
    fun moveTo(next: DiagnosticSessionState): Boolean {
        val allowed = when (state) {
            DiagnosticSessionState.IDLE -> setOf(
                DiagnosticSessionState.PERMISSION_REQUIRED,
                DiagnosticSessionState.PERMISSION_GRANTED,
                DiagnosticSessionState.DEVICE_NOT_PAIRED,
                DiagnosticSessionState.DEVICE_PAIRED,
                DiagnosticSessionState.ERROR
            )
            DiagnosticSessionState.PERMISSION_REQUIRED -> setOf(
                DiagnosticSessionState.PERMISSION_GRANTED, DiagnosticSessionState.ERROR
            )
            DiagnosticSessionState.PERMISSION_GRANTED -> setOf(
                DiagnosticSessionState.DEVICE_NOT_PAIRED,
                DiagnosticSessionState.DEVICE_PAIRED,
                DiagnosticSessionState.ERROR
            )
            DiagnosticSessionState.DEVICE_NOT_PAIRED -> setOf(
                DiagnosticSessionState.DEVICE_PAIRED, DiagnosticSessionState.ERROR
            )
            DiagnosticSessionState.DEVICE_PAIRED -> setOf(
                DiagnosticSessionState.TRANSPORT_CONNECTING,
                DiagnosticSessionState.IDLE,
                DiagnosticSessionState.ERROR
            )
            DiagnosticSessionState.TRANSPORT_CONNECTING -> setOf(
                DiagnosticSessionState.TRANSPORT_CONNECTED,
                DiagnosticSessionState.DEVICE_PAIRED,
                DiagnosticSessionState.ERROR
            )
            DiagnosticSessionState.TRANSPORT_CONNECTED -> setOf(
                DiagnosticSessionState.PROTOCOL_VERIFICATION_REQUIRED,
                DiagnosticSessionState.DEVICE_PAIRED,
                DiagnosticSessionState.ERROR
            )
            DiagnosticSessionState.PROTOCOL_VERIFICATION_REQUIRED -> setOf(
                DiagnosticSessionState.PROTOCOL_VERIFIED,
                DiagnosticSessionState.DEVICE_PAIRED,
                DiagnosticSessionState.ERROR
            )
            DiagnosticSessionState.PROTOCOL_VERIFIED -> setOf(
                DiagnosticSessionState.SESSION_READY,
                DiagnosticSessionState.DEVICE_PAIRED,
                DiagnosticSessionState.ERROR
            )
            DiagnosticSessionState.SESSION_READY -> setOf(
                DiagnosticSessionState.DEVICE_PAIRED,
                DiagnosticSessionState.ERROR
            )
            DiagnosticSessionState.ERROR -> setOf(DiagnosticSessionState.IDLE)
        }
        if (next !in allowed) return false
        state = next
        if (next != DiagnosticSessionState.ERROR) lastError = null
        return true
    }

    @Synchronized
    fun fail(reason: String) {
        lastError = reason
        state = DiagnosticSessionState.ERROR
    }

    @Synchronized
    fun reset() {
        state = DiagnosticSessionState.IDLE
        lastError = null
    }
}
