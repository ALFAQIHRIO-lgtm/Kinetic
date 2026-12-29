package com.kineticcar.app

import android.webkit.JavascriptInterface
import android.app.Activity
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONObject

/**
 * Read-only, versioned JavaScript bridge contract.
 *
 * This class intentionally exposes status and capability metadata only.
 * It does not expose BluetoothDevice, sockets, byte writes, UUID selection,
 * arbitrary intents, filesystem access, or diagnostic command execution.
 *
 * Attach only to a WebView that loads trusted, app-owned content.
 */
class KineticWebBridge(
    private val activity: Activity? = null,
    private val sessionState: () -> DiagnosticSessionState
) {

    @JavascriptInterface
    fun getNotificationPermissionStatus(): String {
        val host = activity ?: return JSONObject().put("supported", false).put("granted", false).toString()
        val granted = Build.VERSION.SDK_INT < 33 ||
            host.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return JSONObject().put("supported", true).put("granted", granted).toString()
    }

    @JavascriptInterface
    fun requestNotificationPermission(): String {
        val host = activity ?: return "unsupported"
        if (Build.VERSION.SDK_INT < 33) return "granted"
        if (host.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return "granted"
        host.runOnUiThread {
            host.requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                REQUEST_NOTIFICATION_PERMISSION
            )
        }
        return "requested"
    }

    @JavascriptInterface
    fun showNotification(title: String, body: String, notificationId: String): String {
        val host = activity ?: return "unsupported"
        if (title.isBlank() || body.isBlank() || title.length > 100 || body.length > 500) return "rejected"
        if (Build.VERSION.SDK_INT >= 33 &&
            host.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return "permission_required"
        }
        return try {
            val manager = host.getSystemService(android.app.NotificationManager::class.java)
            val launchIntent = host.packageManager.getLaunchIntentForPackage(host.packageName)
            val pendingIntent = launchIntent?.let {
                android.app.PendingIntent.getActivity(
                    host,
                    notificationId.hashCode(),
                    it,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
                )
            }
            val notification = android.app.Notification.Builder(host, NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(android.app.Notification.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .apply { if (pendingIntent != null) setContentIntent(pendingIntent) }
                .build()
            manager.notify(notificationId.hashCode(), notification)
            "shown"
        } catch (_: SecurityException) {
            "permission_required"
        } catch (_: Exception) {
            "failed"
        }
    }

    @JavascriptInterface
    fun getFcmToken(): String {
        val host = activity ?: return ""
        return host.getSharedPreferences("kinetic_fcm", android.content.Context.MODE_PRIVATE)
            .getString("fcm_token", "") ?: ""
    }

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
        const val REQUEST_NOTIFICATION_PERMISSION = 7405
        const val NOTIFICATION_CHANNEL_ID = "kinetic_general_notifications"
    }
}
