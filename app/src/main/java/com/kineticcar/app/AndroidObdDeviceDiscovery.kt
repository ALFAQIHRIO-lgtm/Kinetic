package com.kineticcar.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

/**
 * Native device discovery. Classic devices are listed from the bonded set;
 * BLE devices are discovered through GATT advertisements. Discovery does not
 * assume a service UUID or claim that a device is an ELM327 adapter.
 */
class AndroidObdDeviceDiscovery(context: Context) {
    data class DeviceInfo(
        val id: String,
        val name: String,
        val transport: String,
        val bonded: Boolean
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("id", id)
            .put("name", name)
            .put("transport", transport)
            .put("bonded", bonded)
    }

    interface Listener {
        fun onDevice(device: DeviceInfo)
        fun onFinished()
        fun onError(message: String)
    }

    private val appContext = context.applicationContext
    private val adapter: BluetoothAdapter? =
        appContext.getSystemService(BluetoothManager::class.java)?.adapter
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var activeCallback: ScanCallback? = null
    @Volatile private var stopTask: Runnable? = null

    @SuppressLint("MissingPermission") // ensureConnectPermission() checks BLUETOOTH_CONNECT immediately before the platform call.
    fun pairedClassicDevices(): List<DeviceInfo> {
        ensureConnectPermission()
        val bonded = adapter?.bondedDevices ?: emptySet()
        return bonded.map { device ->
            DeviceInfo(device.address, safeName(device), "CLASSIC", true)
        }.sortedBy { it.name.lowercase() }
    }

    fun scanBle(timeoutMs: Long = DEFAULT_SCAN_MS, listener: Listener) {
        require(timeoutMs in 3_000L..30_000L)
        ensureScanPermission()
        val scanner = adapter?.bluetoothLeScanner
            ?: throw IllegalStateException("Bluetooth LE غير متاح على هذا الجهاز.")
        stopBleScan()
        val seen = HashSet<String>()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val address = try { device.address } catch (_: SecurityException) { return }
                if (!seen.add(address)) return
                val info = DeviceInfo(address, safeName(device), "BLE", false)
                main.post { listener.onDevice(info) }
            }

            override fun onScanFailed(errorCode: Int) {
                main.post {
                    clearScan(this)
                    listener.onError("فشل البحث عن أجهزة BLE (رمز $errorCode).")
                }
            }
        }
        activeCallback = callback
        try {
            scanner.startScan(callback)
            val stopper = Runnable {
                stopBleScan()
                listener.onFinished()
            }
            stopTask = stopper
            main.postDelayed(stopper, timeoutMs)
        } catch (error: SecurityException) {
            clearScan(callback)
            throw error
        }
    }

    fun stopBleScan() {
        val callback = activeCallback ?: return
        clearScan(callback)
    }

    private fun clearScan(callback: ScanCallback) {
        if (activeCallback !== callback) return
        activeCallback = null
        stopTask?.let(main::removeCallbacks)
        stopTask = null
        try { adapter?.bluetoothLeScanner?.stopScan(callback) } catch (_: SecurityException) { }
    }

    private fun safeName(device: BluetoothDevice): String = try {
        device.name?.takeIf { it.isNotBlank() } ?: "OBD2 Bluetooth device"
    } catch (_: SecurityException) {
        "OBD2 Bluetooth device"
    }

    private fun ensureConnectPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            appContext.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("يلزم منح إذن Bluetooth Connect.")
        }
    }

    private fun ensureScanPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (appContext.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                throw SecurityException("يلزم منح إذن Bluetooth Scan.")
            }
        } else if (appContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("يلزم منح إذن الموقع للبحث عن أجهزة Bluetooth على هذا الإصدار من Android.")
        }
    }

    companion object { const val DEFAULT_SCAN_MS = 12_000L }
}
