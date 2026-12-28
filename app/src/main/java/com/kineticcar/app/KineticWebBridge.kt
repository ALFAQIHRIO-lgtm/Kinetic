package com.kineticcar.app

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.webkit.JavascriptInterface
import org.json.JSONArray
import org.json.JSONObject

/**
 * Narrow bridge for trusted app-owned WebView content.
 * It exposes device metadata and permission state, never raw sockets or bytes.
 */
class KineticWebBridge(
    private val activity: Activity,
    private val sessionState: () -> DiagnosticSessionState
) {
    private val discovery by lazy { AndroidObdDeviceDiscovery(activity) }

    @JavascriptInterface
    fun getBridgeVersion(): String = BRIDGE_VERSION

    @JavascriptInterface
    fun getDiagnosticStatus(): String {
        val state = sessionState()
        val commandsAllowed = state == DiagnosticSessionState.SESSION_READY
        return JSONObject()
            .put("state", state.name)
            .put("canSendDiagnosticCommands", commandsAllowed)
            .toString()
    }

    @JavascriptInterface
    fun getCapabilities(): String = JSONObject()
        .put("bridgeVersion", BRIDGE_VERSION)
        .put("diagnosticStatus", true)
        .put("pairedDeviceListing", true)
        .put("bluetoothPermissionRequest", true)
        .put("classicConnect", false)
        .put("bleScan", false)
        .put("bleConnect", false)
        .put("rawTransportAccess", false)
        .put("diagnosticCommandApi", false)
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
        return JSONObject()
            .put("scanGranted", scanGranted)
            .put("connectGranted", connectGranted)
            .toString()
    }

    @JavascriptInterface
    fun requestBluetoothPermissions() {
        activity.runOnUiThread {
            val requested = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            val missing = requested.filter {
                activity.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
            }
            if (missing.isNotEmpty()) {
                activity.requestPermissions(missing.toTypedArray(), REQUEST_BLUETOOTH_PERMISSIONS)
            }
        }
    }

    @JavascriptInterface
    fun getPairedDevices(): String {
        return try {
            val devices = JSONArray()
            discovery.pairedClassicDevices().forEach { devices.put(it.toJson()) }
            JSONObject().put("ok", true).put("devices", devices).toString()
        } catch (error: SecurityException) {
            JSONObject().put("ok", false).put("error", "BLUETOOTH_PERMISSION_REQUIRED").toString()
        } catch (error: Exception) {
            JSONObject().put("ok", false).put("error", "BLUETOOTH_UNAVAILABLE").toString()
        }
    }

    companion object {
        const val BRIDGE_NAME = "KineticNative"
        const val BRIDGE_VERSION = "2"
        const val REQUEST_BLUETOOTH_PERMISSIONS = 7301
    }
}
