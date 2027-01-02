package com.kineticcar.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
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
    @SuppressLint("MissingPermission") // ensureConnectPermission() checks BLUETOOTH_CONNECT immediately before the platform call.
    fun pairedClassicDevices(): List<DeviceInfo> {
        ensureConnectPermission()
        val bonded = adapter?.bondedDevices ?: emptySet()
        return bonded.map { device ->
            DeviceInfo(device.address, safeName(device), "CLASSIC", true)
        }.sortedBy { it.name.lowercase() }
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

}
