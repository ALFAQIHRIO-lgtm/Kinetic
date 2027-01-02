package com.kineticcar.app

import android.Manifest
import android.app.AlertDialog
import android.app.Activity
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.webkit.JavascriptInterface
import com.google.firebase.messaging.FirebaseMessaging
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Privileged bridge for the trusted, app-owned WebView.
 * Device addresses are accepted only for already-bonded Classic devices.
 * No arbitrary socket, UUID, byte-stream, or navigation API is exposed.
 */
class KineticWebBridge(
    private val activity: Activity,
    private val session: DiagnosticSessionController,
    private val requestBackupSave: (String, String) -> Boolean = { _, _ -> false },
    private val requestBackupOpen: () -> Boolean = { false },
    private val onDiagnosticResult: (String, String) -> Unit = { _, _ -> },
    private val onClearCodesConfirmation: (Boolean) -> Unit = { _ -> }
) {
    @Volatile private var clearCodesApprovalExpiresAt = 0L
    private val discovery by lazy { AndroidObdDeviceDiscovery(activity) }
    private val protocolWorker = Executors.newSingleThreadExecutor()
    private val commandWorker = Executors.newSingleThreadExecutor()
    @Volatile private var manager: DiagnosticConnectionManager? = null
    @Volatile private var activeTransport: AndroidBluetoothClassicTransport? = null
    @Volatile private var engine: Elm327ProtocolEngine? = null
    private val diagnosticGeneration = AtomicLong(0)
    private val diagnosticCommandLock = Any()
    // Opaque, short-lived picker handles keep Bluetooth MAC addresses out of the WebView.
    private val pairedClassicHandles = java.util.concurrent.ConcurrentHashMap<String, String>()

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
    fun getNotificationPermissionStatus(): String {
        val granted = Build.VERSION.SDK_INT < 33 ||
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return JSONObject().put("supported", true).put("granted", granted).toString()
    }

    @JavascriptInterface
    fun requestNotificationPermission(): String {
        if (Build.VERSION.SDK_INT < 33) return "granted"
        if (activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return "granted"
        activity.runOnUiThread {
            activity.requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                REQUEST_NOTIFICATION_PERMISSION
            )
        }
        return "requested"
    }

    /**
     * Receives only opaque reminder IDs, category, trigger timestamp, and language.
     * No vehicle name, odometer, document number, or vault payload crosses this bridge.
     */
    @JavascriptInterface
    fun syncLocalReminders(payload: String): String {
        if (payload.length > 256 * 1024) return errorJson("LOCAL_REMINDER_PAYLOAD_TOO_LARGE")
        return try {
            LocalReminderScheduler.sync(activity.applicationContext, payload)
        } catch (_: Exception) {
            errorJson("LOCAL_REMINDER_SYNC_FAILED")
        }
    }

    @JavascriptInterface
    fun getLocalReminderDiagnostics(): String = try {
        LocalReminderScheduler.diagnostics(activity.applicationContext)
    } catch (_: Exception) {
        errorJson("LOCAL_REMINDER_DIAGNOSTICS_FAILED")
    }

    @JavascriptInterface
    fun scheduleLocalReminderDiagnosticTest(language: String): String = try {
        LocalReminderScheduler.scheduleDiagnosticTest(
            activity.applicationContext,
            arabic = language.trim().equals("ar", ignoreCase = true)
        )
    } catch (_: Exception) {
        errorJson("LOCAL_REMINDER_DIAGNOSTIC_TEST_FAILED")
    }

    @JavascriptInterface
    fun showNotification(title: String, body: String, notificationId: String): String {
        if (title.isBlank() || body.isBlank() || title.length > 100 || body.length > 500) return "rejected"
        if (Build.VERSION.SDK_INT >= 33 &&
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return "permission_required"
        }
        return try {
            val manager = activity.getSystemService(android.app.NotificationManager::class.java)
            val launchIntent = activity.packageManager.getLaunchIntentForPackage(activity.packageName)
            val pendingIntent = launchIntent?.let {
                android.app.PendingIntent.getActivity(
                    activity,
                    KineticNotificationIds.idFor(activity, notificationId),
                    it,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                        if (Build.VERSION.SDK_INT >= 23) android.app.PendingIntent.FLAG_IMMUTABLE else 0
                )
            }
            val notification = android.app.Notification.Builder(activity, NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(com.kineticcar.app.R.drawable.ic_stat_kinetic)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(android.app.Notification.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .apply { if (pendingIntent != null) setContentIntent(pendingIntent) }
                .build()
            manager.notify(KineticNotificationIds.idFor(activity, notificationId), notification)
            "shown"
        } catch (_: SecurityException) {
            "permission_required"
        } catch (_: Exception) {
            "failed"
        }
    }

    /** Stores the user's device-level delivery mode for incoming FCM messages. */
    @JavascriptInterface
    fun setNotificationDeliveryMode(mode: String): String {
        if (mode !in setOf("visual_sound", "visual_silent", "sound_only")) return "rejected"
        activity.getSharedPreferences("kinetic_fcm", Activity.MODE_PRIVATE)
            .edit().putString("notification_delivery_mode", mode).apply()
        return "saved"
    }

    @JavascriptInterface
    fun cancelLocalNotification(notificationId: String): String {
        if (notificationId.isBlank() || notificationId.length > 128) return "rejected"
        return try {
            activity.getSystemService(android.app.NotificationManager::class.java)
                .cancel(KineticNotificationIds.idFor(activity, notificationId))
            "cancelled"
        } catch (_: Exception) {
            "failed"
        }
    }

    @JavascriptInterface
    fun getRemoteNotifications(): String =
        KineticNotificationStore.list(activity.applicationContext).toString()

    @JavascriptInterface
    fun markRemoteNotificationRead(notificationId: String): String {
        if (notificationId.length > 64 || !notificationId.matches(Regex("[A-Za-z0-9_-]+"))) return "rejected"
        return if (KineticNotificationStore.markRead(activity.applicationContext, notificationId)) "updated" else "not_found"
    }

    @JavascriptInterface
    fun markAllRemoteNotificationsRead(): String {
        KineticNotificationStore.markAllRead(activity.applicationContext)
        return "updated"
    }

    @JavascriptInterface
    fun deleteRemoteNotification(notificationId: String): String {
        if (notificationId.length > 64 || !notificationId.matches(Regex("[A-Za-z0-9_-]+"))) return "rejected"
        return if (KineticNotificationStore.delete(activity.applicationContext, notificationId)) "deleted" else "not_found"
    }

    @JavascriptInterface
    fun clearRemoteNotifications(): String {
        KineticNotificationStore.clear(activity.applicationContext)
        return "cleared"
    }

    @JavascriptInterface
    fun getFcmTokenStatus(): String {
        val prefs = activity.getSharedPreferences("kinetic_fcm", Activity.MODE_PRIVATE)
        val token = prefs.getString("fcm_token", null)
        return JSONObject()
            .put("available", !token.isNullOrBlank())
            .put("token", token ?: "")
            .put("updatedAt", prefs.getLong("fcm_token_updated_at", 0L))
            .put("error", prefs.getString("fcm_token_error", "") ?: "")
            .toString()
    }

    /**
     * Refresh the Firebase token on demand. JavaScript polls getFcmTokenStatus()
     * until the asynchronous Firebase task completes; the token is never logged.
     */
    @JavascriptInterface
    fun refreshFcmToken(): String {
        return try {
            FirebaseMessaging.getInstance().token
                .addOnSuccessListener { token ->
                    if (token.isNotBlank()) {
                        activity.getSharedPreferences("kinetic_fcm", Activity.MODE_PRIVATE)
                            .edit()
                            .putString("fcm_token", token)
                            .putLong("fcm_token_updated_at", System.currentTimeMillis())
                            .remove("fcm_token_error")
                            .apply()
                        activity.sendBroadcast(
                            android.content.Intent(KineticFirebaseMessagingService.ACTION_FCM_TOKEN_CHANGED)
                                .setPackage(activity.packageName)
                        )
                    }
                }
                .addOnFailureListener { error ->
                    activity.getSharedPreferences("kinetic_fcm", Activity.MODE_PRIVATE)
                        .edit()
                        .putString("fcm_token_error", error.javaClass.simpleName.take(80))
                        .apply()
                }
            "requested"
        } catch (error: Exception) {
            activity.getSharedPreferences("kinetic_fcm", Activity.MODE_PRIVATE)
                .edit()
                .putString("fcm_token_error", error.javaClass.simpleName.take(80))
                .apply()
            "failed"
        }
    }

    /**
     * Diagnostic-only token rotation: revoke the current FCM registration and
     * request a fresh token. The token is persisted locally and never logged.
     */
    @JavascriptInterface
    fun rotateFcmTokenForDiagnostics(): String {
        if ((activity.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return "unavailable"
        return try {
            FirebaseMessaging.getInstance().deleteToken()
                .addOnSuccessListener {
                    FirebaseMessaging.getInstance().token
                        .addOnSuccessListener { token ->
                            if (token.isNotBlank()) {
                                activity.getSharedPreferences("kinetic_fcm", Activity.MODE_PRIVATE)
                                    .edit()
                                    .putString("fcm_token", token)
                                    .putLong("fcm_token_updated_at", System.currentTimeMillis())
                                    .remove("fcm_token_error")
                                    .apply()
                                activity.sendBroadcast(
                                    android.content.Intent(KineticFirebaseMessagingService.ACTION_FCM_TOKEN_CHANGED)
                                        .setPackage(activity.packageName)
                                )
                            }
                        }
                        .addOnFailureListener { error ->
                            activity.getSharedPreferences("kinetic_fcm", Activity.MODE_PRIVATE)
                                .edit().putString("fcm_token_error", error.javaClass.simpleName.take(80)).apply()
                        }
                }
                .addOnFailureListener { error ->
                    activity.getSharedPreferences("kinetic_fcm", Activity.MODE_PRIVATE)
                        .edit().putString("fcm_token_error", error.javaClass.simpleName.take(80)).apply()
                }
            "requested"
        } catch (error: Exception) {
            activity.getSharedPreferences("kinetic_fcm", Activity.MODE_PRIVATE)
                .edit().putString("fcm_token_error", error.javaClass.simpleName.take(80)).apply()
            "failed"
        }
    }

    @JavascriptInterface
    fun getBridgeVersion(): String = BRIDGE_VERSION

    @JavascriptInterface
    fun getDiagnosticStatus(): String = JSONObject()
        .put("state", session.state.name)
        .put("canSendDiagnosticCommands", session.canSendDiagnosticCommands)
        .put("lastError", session.lastError ?: "")
        .put("verifiedProtocol", engine?.verifiedProtocol ?: "")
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
                arrayOf(Manifest.permission.BLUETOOTH_CONNECT)
            } else emptyArray<String>()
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
        pairedClassicHandles.clear()
        val devices = JSONArray()
        discovery.pairedClassicDevices().forEach { device ->
            val handle = UUID.randomUUID().toString()
            pairedClassicHandles[handle] = device.id
            devices.put(JSONObject()
                .put("id", handle)
                .put("name", device.name)
                .put("transport", device.transport)
                .put("bonded", device.bonded))
        }
        JSONObject().put("ok", true).put("devices", devices).toString()
    } catch (_: SecurityException) {
        JSONObject().put("ok", false).put("error", "BLUETOOTH_PERMISSION_REQUIRED").toString()
    } catch (_: Exception) {
        JSONObject().put("ok", false).put("error", "BLUETOOTH_UNAVAILABLE").toString()
    }

    /** Connects only to a device handle issued by the latest native paired-device listing. */
    @JavascriptInterface
    fun connectPairedClassic(deviceHandle: String): String {
        val address = pairedClassicHandles[deviceHandle]
            ?: return errorJson("PAIRED_DEVICE_SELECTION_EXPIRED")
        return connectClassic(address)
    }

    /** Starts a Classic SPP connection to a paired device; protocol verification runs off the UI thread. */
    private fun connectClassic(deviceAddress: String): String = synchronized(diagnosticCommandLock) {
        // Android's picker normally supplies a colon-separated MAC. Normalize harmless
        // formatting differences (surrounding whitespace / hyphen separators) before
        // validation so a valid paired adapter is not rejected by the bridge.
        val normalizedAddress = deviceAddress.trim().replace('-', ':').uppercase(java.util.Locale.ROOT)
        if (!normalizedAddress.matches(Regex("[0-9A-F]{2}(:[0-9A-F]{2}){5}"))) {
            return@synchronized errorJson("INVALID_DEVICE_ADDRESS")
        }
        try {
            requireConnectPermission()
            val adapter = activity.getSystemService(BluetoothManager::class.java)?.adapter
                ?: return@synchronized errorJson("BLUETOOTH_UNAVAILABLE")
            val device = adapter.bondedDevices.firstOrNull {
                it.address.equals(normalizedAddress, true)
            }
                ?: return@synchronized errorJson("DEVICE_NOT_PAIRED")
            disconnectInternal()
            val attempt = diagnosticGeneration.incrementAndGet()
            session.reset()
            session.moveTo(DiagnosticSessionState.PERMISSION_GRANTED)
            session.moveTo(DiagnosticSessionState.DEVICE_PAIRED)
            session.moveTo(DiagnosticSessionState.TRANSPORT_CONNECTING)

            val transport = AndroidBluetoothClassicTransport()
            activeTransport = transport
            val connection = DiagnosticConnectionManager(transportFactory = { transport })
            manager = connection
            connection.connect(device, SPP_UUID, listener = object : DiagnosticConnectionManager.Listener {
                override fun onConnecting() = Unit

                override fun onConnected() {
                    val shouldVerify = synchronized(diagnosticCommandLock) {
                        diagnosticGeneration.get() == attempt &&
                            session.moveTo(DiagnosticSessionState.TRANSPORT_CONNECTED) &&
                            session.moveTo(DiagnosticSessionState.PROTOCOL_VERIFICATION_REQUIRED)
                    }
                    if (!shouldVerify) return
                    protocolWorker.execute {
                        var protocol: Elm327ProtocolEngine? = null
                        try {
                            val current = Elm327ProtocolEngine(
                                DiagnosticTransportElmChannel(transport) { error ->
                                    handleDiagnosticTransportFailure(attempt, transport, error)
                                }
                            )
                            protocol = current
                            val installed = synchronized(diagnosticCommandLock) {
                                if (diagnosticGeneration.get() == attempt &&
                                    session.state == DiagnosticSessionState.PROTOCOL_VERIFICATION_REQUIRED &&
                                    activeTransport === transport) {
                                    engine = current
                                    true
                                } else false
                            }
                            if (!installed) {
                                current.close()
                                return@execute
                            }
                            current.verifyAdapter()
                            val ready = synchronized(diagnosticCommandLock) {
                                diagnosticGeneration.get() == attempt &&
                                    engine === current &&
                                    session.state == DiagnosticSessionState.PROTOCOL_VERIFICATION_REQUIRED &&
                                    session.moveTo(DiagnosticSessionState.PROTOCOL_VERIFIED) &&
                                    session.moveTo(DiagnosticSessionState.SESSION_READY)
                            }
                            if (!ready) {
                                synchronized(diagnosticCommandLock) {
                                    if (engine === current && diagnosticGeneration.get() == attempt) engine = null
                                }
                                current.close()
                            }
                        } catch (error: Exception) {
                            failDiagnosticAttempt(
                                attempt,
                                transport,
                                protocol,
                                error.message ?: "فشل التحقق من بروتوكول OBD-II."
                            )
                        }
                    }
                }

                override fun onFailure(message: String) {
                    failDiagnosticAttempt(attempt, transport, null, message)
                }

                override fun onDisconnected() {
                    synchronized(diagnosticCommandLock) {
                        if (diagnosticGeneration.get() == attempt && activeTransport === transport) {
                            diagnosticGeneration.incrementAndGet()
                            try { engine?.close() } catch (_: Exception) { }
                            engine = null
                            manager?.close()
                            manager = null
                            try { transport.close() } catch (_: Exception) { }
                            activeTransport = null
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
    fun requestClearCodesConfirmation(): String {
        synchronized(diagnosticCommandLock) { clearCodesApprovalExpiresAt = 0L }
        activity.runOnUiThread {
            if (activity.isFinishing || activity.isDestroyed) {
                onClearCodesConfirmation(false)
                return@runOnUiThread
            }
            AlertDialog.Builder(activity)
                .setTitle("تأكيد مسح أكواد الأعطال")
                .setMessage("سيُرسل أمر Mode 04 إلى وحدة التحكم وقد يمسح Freeze Frame وبيانات الجاهزية. هل تريد المتابعة؟")
                .setNegativeButton("إلغاء") { _, _ -> onClearCodesConfirmation(false) }
                .setPositiveButton("تأكيد المسح") { _, _ ->
                    synchronized(diagnosticCommandLock) {
                        clearCodesApprovalExpiresAt = SystemClock.elapsedRealtime() + 60_000L
                    }
                    onClearCodesConfirmation(true)
                }
                .setOnCancelListener { onClearCodesConfirmation(false) }
                .show()
        }
        return "requested"
    }

    @JavascriptInterface
    fun consumeClearCodesApproval(): String = synchronized(diagnosticCommandLock) {
        val approved = clearCodesApprovalExpiresAt >= SystemClock.elapsedRealtime()
        clearCodesApprovalExpiresAt = 0L
        if (approved) "approved" else "denied"
    }

    @JavascriptInterface
    fun executeDiagnosticCommand(command: String): String {
        var attempt = 0L
        var selected: Elm327ProtocolEngine? = null
        val clearCodes = command.trim() == "04"
        // The lock covers state checks only, so disconnect never waits for a slow adapter.
        synchronized(diagnosticCommandLock) {
            val current = engine
            if (!session.canSendDiagnosticCommands || current == null) {
                return errorJson("DIAGNOSTIC_SESSION_NOT_READY")
            }
            if (clearCodes && consumeClearCodesApproval() != "approved") {
                return errorJson("NATIVE_CONFIRMATION_REQUIRED")
            }
            attempt = diagnosticGeneration.get()
            selected = current
        }
        val commandEngine = selected ?: return errorJson("DIAGNOSTIC_SESSION_NOT_READY")
        return try {
            val reply = if (clearCodes) commandEngine.executeConfirmedClearCodes()
                else commandEngine.execute(command)
            if (diagnosticGeneration.get() != attempt) errorJson("DIAGNOSTIC_SESSION_CHANGED")
            else JSONObject().put("ok", true).put("command", reply.command)
                .put("raw", reply.raw).put("lines", JSONArray(reply.lines)).toString()
        } catch (error: Exception) {
            if (error is StreamDesynchronizedException) {
                // The adapter stream is no longer synchronized. End the session
                // and require a fresh connection rather than risking misattributed replies.
                disconnectInternal()
                errorJson("لم تصل نهاية الاستجابة السابقة؛ أعد الاتصال بقارئ OBD2.")
            } else {
                errorJson(error.message ?: "DIAGNOSTIC_COMMAND_FAILED")
            }
        }
    }

    /** Non-blocking variant: the result is delivered to window.onNativeDiagnosticResult. */
    @JavascriptInterface
    fun executeDiagnosticCommandAsync(requestId: String, command: String): String {
        if (!requestId.matches(Regex("[A-Za-z0-9_-]{1,40}"))) return "rejected"
        return try {
            commandWorker.execute { onDiagnosticResult(requestId, executeDiagnosticCommand(command)) }
            "accepted"
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            "rejected"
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
        commandWorker.shutdownNow()
    }

    private fun disconnectInternal() {
        synchronized(diagnosticCommandLock) {
            diagnosticGeneration.incrementAndGet()
            clearCodesApprovalExpiresAt = 0L
            try { engine?.close() } catch (_: Exception) { }
            engine = null
            manager?.close()
            manager = null
            try { activeTransport?.close() } catch (_: Exception) { }
            activeTransport = null
            session.reset()
        }
    }

    /** Close every resource owned by a failed protocol-verification attempt. */
    private fun failDiagnosticAttempt(
        attempt: Long,
        transport: AndroidBluetoothClassicTransport,
        protocol: Elm327ProtocolEngine?,
        message: String
    ) {
        synchronized(diagnosticCommandLock) {
            if (diagnosticGeneration.get() != attempt || activeTransport !== transport) return
            diagnosticGeneration.incrementAndGet()
            if (engine === protocol) engine = null
            try { protocol?.close() } catch (_: Exception) { }
            manager?.close()
            manager = null
            try { transport.close() } catch (_: Exception) { }
            if (activeTransport === transport) activeTransport = null
            session.fail(message.take(180).ifBlank { "فشل التحقق من بروتوكول OBD-II." })
        }
    }

    private fun handleDiagnosticTransportFailure(
        attempt: Long,
        transport: AndroidBluetoothClassicTransport,
        error: java.io.IOException
    ) {
        synchronized(diagnosticCommandLock) {
            if (diagnosticGeneration.get() != attempt || activeTransport !== transport) return
            diagnosticGeneration.incrementAndGet()
            val failedEngine = engine
            engine = null
            try { failedEngine?.close() } catch (_: Exception) { }
            manager?.close()
            manager = null
            try { transport.close() } catch (_: Exception) { }
            if (activeTransport === transport) activeTransport = null
            session.fail(error.message?.take(180)?.ifBlank { "انقطع اتصال قارئ OBD2." }
                ?: "انقطع اتصال قارئ OBD2.")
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
        const val REQUEST_NOTIFICATION_PERMISSION = 7405
        const val NOTIFICATION_CHANNEL_ID = "kinetic_general_notifications"
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}
