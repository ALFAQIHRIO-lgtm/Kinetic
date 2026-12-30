package com.kineticcar.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.os.Build
import android.webkit.JavascriptInterface
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Privileged bridge for the trusted, app-owned WebView.
 * Device addresses are accepted only for already-bonded Classic devices.
 * No arbitrary socket, UUID, byte-stream, or navigation API is exposed.
 */
class KineticWebBridge(
    private val activity: Activity,
    private val session: DiagnosticSessionController,
    private val requestBackupSave: (String, String) -> Boolean = { _, _ -> false },
    private val requestBackupOpen: () -> Boolean = { false }
) {
    private val discovery by lazy { AndroidObdDeviceDiscovery(activity) }
    private val protocolWorker = Executors.newSingleThreadExecutor()
    @Volatile private var manager: DiagnosticConnectionManager? = null
    @Volatile private var activeTransport: AndroidBluetoothClassicTransport? = null
    @Volatile private var engine: Elm327ProtocolEngine? = null
    private val attemptGate = DiagnosticAttemptGate()
    // Serializes native command execution against disconnect/connection teardown.
    private val commandExecutionLock = Any()

    @JavascriptInterface
    fun saveBackupFile(filename: String, content: String): String {
        if (filename.isBlank() || filename.length > 160 || content.isBlank() ||
            content.toByteArray(Charsets.UTF_8).size > 10 * 1024 * 1024) return "rejected"
        activity.runOnUiThread { requestBackupSave(filename, content) }
        return "accepted"
    }

    @JavascriptInterface
    fun openBackupFile(): String {
        return if (requestBackupOpen()) "accepted" else "rejected"
    }

    @JavascriptInterface
    fun getBridgeVersion(): String = BRIDGE_VERSION

    @JavascriptInterface
    fun getDiagnosticStatus(): String = JSONObject()
        .put("state", session.state.name)
        .put("canSendDiagnosticCommands", session.canSendDiagnosticCommands)
        .put("lastError", session.lastError)
        .toString()

    @JavascriptInterface
    fun getCapabilities(): String = JSONObject()
        .put("bridgeVersion", BRIDGE_VERSION)
        .put("diagnosticStatus", true)
        .put("pairedDeviceListing", true)
        .put("bluetoothPermissionRequest", true)
        .put("classicConnect", true)
        .put("classicProfile", "SPP")
        .put("bleScan", false)
        .put("bleConnect", false)
        .put("rawTransportAccess", false)
        .put("diagnosticCommandApi", true)
        .put("xtoolA30mProtocolVerified", false)
        .toString()

    @JavascriptInterface
    fun getBluetoothPermissionStatus(): String {
        val scanPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Manifest.permission.BLUETOOTH_SCAN
        } else Manifest.permission.ACCESS_FINE_LOCATION
        val connectGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            activity.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        val scanGranted = activity.checkSelfPermission(scanPermission) == PackageManager.PERMISSION_GRANTED
        return JSONObject().put("scanGranted", scanGranted).put("connectGranted", connectGranted).toString()
    }

    @JavascriptInterface
    fun requestBluetoothPermissions() {
        activity.runOnUiThread {
            val requested = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
            } else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
            val missing = requested.filter {
                activity.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
            }
            if (missing.isNotEmpty()) {
                activity.requestPermissions(missing.toTypedArray(), REQUEST_BLUETOOTH_PERMISSIONS)
            }
        }
    }

    @JavascriptInterface
    fun getPairedDevices(): String = try {
        val devices = JSONArray()
        discovery.pairedClassicDevices().forEach { devices.put(it.toJson()) }
        JSONObject().put("ok", true).put("devices", devices).toString()
    } catch (_: SecurityException) {
        JSONObject().put("ok", false).put("error", "BLUETOOTH_PERMISSION_REQUIRED").toString()
    } catch (_: Exception) {
        JSONObject().put("ok", false).put("error", "BLUETOOTH_UNAVAILABLE").toString()
    }

    /** Starts a Classic SPP connection to a paired device; protocol verification runs off the UI thread. */
    @JavascriptInterface
    fun connectClassic(deviceAddress: String): String = synchronized(commandExecutionLock) {
        if (!deviceAddress.matches(Regex("(?i)[0-9A-F]{2}(:[0-9A-F]{2}){5}"))) {
            return@synchronized errorJson("INVALID_DEVICE_ADDRESS")
        }
        try {
            requireConnectPermission()
            val adapter = activity.getSystemService(BluetoothManager::class.java)?.adapter
                ?: return errorJson("BLUETOOTH_UNAVAILABLE")
            val device = adapter.bondedDevices.firstOrNull { it.address.equals(deviceAddress, true) }
                ?: return errorJson("DEVICE_NOT_PAIRED")
            disconnectInternal()
            val attemptToken = attemptGate.begin()
            session.reset()
            session.moveTo(DiagnosticSessionState.PERMISSION_GRANTED)
            session.moveTo(DiagnosticSessionState.DEVICE_PAIRED)
            session.moveTo(DiagnosticSessionState.TRANSPORT_CONNECTING)

            val transport = AndroidBluetoothClassicTransport()
            activeTransport = transport
            val connection = DiagnosticConnectionManager(
                transportFactory = { transport }
            )
            manager = connection
            connection.connect(device, SPP_UUID, listener = object : DiagnosticConnectionManager.Listener {
                override fun onConnecting() = Unit

                override fun onConnected() {
                    val shouldVerify = synchronized(commandExecutionLock) {
                        if (!attemptGate.isCurrent(attemptToken)) {
                            false
                        } else if (!session.moveTo(DiagnosticSessionState.TRANSPORT_CONNECTED)) {
                            false
                        } else {
                            session.moveTo(DiagnosticSessionState.PROTOCOL_VERIFICATION_REQUIRED)
                        }
                    }
                    if (!shouldVerify) {
                        if (attemptGate.isCurrent(attemptToken)) disconnectInternal()
                        return
                    }
                    protocolWorker.execute {
                        var protocol: Elm327ProtocolEngine? = null
                        try {
                            val currentProtocol = Elm327ProtocolEngine(
                                DiagnosticTransportElmChannel(transport) { error ->
                                    handleTransportFailure(
                                        attemptToken,
                                        transport,
                                        error.message ?: "انقطع اتصال قارئ OBD2."
                                    )
                                }
                            )
                            protocol = currentProtocol
                            val installed = synchronized(commandExecutionLock) {
                                if (attemptGate.isCurrent(attemptToken) &&
                                    session.state == DiagnosticSessionState.PROTOCOL_VERIFICATION_REQUIRED &&
                                    activeTransport === transport
                                ) {
                                    engine = currentProtocol
                                    true
                                } else false
                            }
                            if (!installed) {
                                currentProtocol.close()
                                return@execute
                            }

                            currentProtocol.verifyAdapter()

                            val becameReady = synchronized(commandExecutionLock) {
                                if (attemptGate.isCurrent(attemptToken) &&
                                    engine === currentProtocol &&
                                    session.state == DiagnosticSessionState.PROTOCOL_VERIFICATION_REQUIRED
                                ) {
                                    session.moveTo(DiagnosticSessionState.PROTOCOL_VERIFIED) &&
                                        session.moveTo(DiagnosticSessionState.SESSION_READY)
                                } else false
                            }
                            if (!becameReady) {
                                synchronized(commandExecutionLock) {
                                    if (engine === currentProtocol && attemptGate.isCurrent(attemptToken)) {
                                        engine = null
                                    }
                                }
                                currentProtocol.close()
                            }
                        } catch (error: Exception) {
                            synchronized(commandExecutionLock) {
                                if (engine === protocol && attemptGate.isCurrent(attemptToken)) {
                                    engine = null
                                }
                                if (attemptGate.isCurrent(attemptToken) &&
                                    session.state == DiagnosticSessionState.PROTOCOL_VERIFICATION_REQUIRED
                                ) {
                                    session.fail(error.message ?: "فشل التحقق من بروتوكول OBD-II.")
                                }
                            }
                            try { protocol?.close() } catch (_: Exception) { }
                        }
                    }
                }

                override fun onFailure(message: String) {
                    synchronized(commandExecutionLock) {
                        if (attemptGate.isCurrent(attemptToken)) session.fail(message)
                    }
                }

                override fun onDisconnected() {
                    synchronized(commandExecutionLock) {
                        if (attemptGate.isCurrent(attemptToken)) {
                            // A transport-loss callback is terminal for this generation.
                            // Invalidate protocol workers before releasing the session lock.
                            attemptGate.invalidate()
                            try { engine?.close() } catch (_: Exception) { }
                            engine = null
                            session.reset()
                        }
                    }
                }
            })
            JSONObject().put("accepted", true).put("state", session.state.name).toString()
        } catch (_: SecurityException) {
            errorJson("BLUETOOTH_PERMISSION_REQUIRED")
        } catch (_: Exception) {
            errorJson("BLUETOOTH_CONNECT_FAILED")
        }
    }

    @JavascriptInterface
    fun executeDiagnosticCommand(command: String): String {
        val attemptToken = attemptGate.currentToken()
        val commandEngine = engine
        if (!session.canSendDiagnosticCommands || commandEngine == null) {
            return errorJson("DIAGNOSTIC_SESSION_NOT_READY")
        }
        if (command.trim().equals("04", ignoreCase = true) && !confirmClearCodesOnUiThread()) {
            return errorJson("CLEAR_CODES_NOT_CONFIRMED")
        }

        // The user may disconnect or reconnect while the native confirmation is open.
        // Revalidate the exact session and engine immediately before writing to the adapter.
        return synchronized(commandExecutionLock) {
            if (!attemptGate.isCurrent(attemptToken) ||
                !session.canSendDiagnosticCommands ||
                engine !== commandEngine
            ) {
                return@synchronized errorJson("DIAGNOSTIC_SESSION_CHANGED")
            }
            try {
                val reply = commandEngine.execute(command)
                JSONObject().put("ok", true).put("command", reply.command)
                    .put("raw", reply.raw).put("lines", JSONArray(reply.lines)).toString()
            } catch (error: Exception) {
                errorJson(error.message ?: "DIAGNOSTIC_COMMAND_FAILED")
            }
        }
    }

    /**
     * Mode 04 can erase diagnostic/readiness information. Require a native
     * Android confirmation as a second guard, independent of the WebView UI.
     */
    private fun confirmClearCodesOnUiThread(): Boolean {
        if (activity.isFinishing || activity.isDestroyed) return false
        val latch = CountDownLatch(1)
        val confirmed = AtomicBoolean(false)
        activity.runOnUiThread {
            if (activity.isFinishing || activity.isDestroyed) {
                latch.countDown()
                return@runOnUiThread
            }
            try {
                AlertDialog.Builder(activity)
                    .setTitle("تأكيد مسح أكواد الأعطال")
                    .setMessage(
                        "سيُرسل أمر Mode 04 إلى وحدة التحكم. قد يؤدي ذلك إلى مسح بيانات Freeze Frame " +
                            "وحالة الجاهزية. لا تستخدمه قبل حفظ نتيجة الفحص والتأكد من رغبتك في المتابعة."
                    )
                    .setNegativeButton("إلغاء") { dialog, _ ->
                        confirmed.set(false)
                        dialog.dismiss()
                        latch.countDown()
                    }
                    .setPositiveButton("تأكيد المسح") { dialog, _ ->
                        confirmed.set(true)
                        dialog.dismiss()
                        latch.countDown()
                    }
                    .setOnCancelListener { latch.countDown() }
                    .show()
            } catch (_: Exception) {
                latch.countDown()
            }
        }
        return try {
            latch.await(60, TimeUnit.SECONDS) && confirmed.get()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    @JavascriptInterface
    fun disconnect(): String {
        disconnectInternal()
        return JSONObject().put("ok", true).put("state", session.state.name).toString()
    }

    fun close() {
        disconnectInternal()
        protocolWorker.shutdownNow()
    }

    private fun disconnectInternal() {
        synchronized(commandExecutionLock) {
            attemptGate.invalidate()
            try { engine?.close() } catch (_: Exception) { }
            engine = null
            manager?.close()
            manager = null
            try { activeTransport?.close() } catch (_: Exception) { }
            activeTransport = null
            session.reset()
        }
    }

    /** A terminal socket/read failure invalidates the whole diagnostic generation immediately. */
    private fun handleTransportFailure(
        attemptToken: Long,
        transport: AndroidBluetoothClassicTransport,
        message: String
    ) {
        synchronized(commandExecutionLock) {
            if (!attemptGate.isCurrent(attemptToken) || activeTransport !== transport) return

            // Invalidate first so an in-flight verification worker cannot publish SESSION_READY.
            attemptGate.invalidate()
            val failedEngine = engine
            engine = null
            try { failedEngine?.close() } catch (_: Exception) { }
            manager?.close()
            manager = null
            try { transport.close() } catch (_: Exception) { }
            if (activeTransport === transport) activeTransport = null
            session.fail(message.ifBlank { "انقطع اتصال قارئ OBD2." })
        }
    }

    private fun requireConnectPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            activity.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("Bluetooth Connect permission required")
        }
    }

    private fun errorJson(code: String): String = JSONObject().put("ok", false).put("error", code).toString()

    companion object {
        const val BRIDGE_NAME = "KineticNative"
        const val BRIDGE_VERSION = "3"
        const val REQUEST_BLUETOOTH_PERMISSIONS = 7301
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}
