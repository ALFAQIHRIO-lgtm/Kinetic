package com.kineticcar.app

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var content: LinearLayout
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQUEST_BLUETOOTH)
        } else showPairedDevices()
    }

    private fun render() {
        val scroll = ScrollView(this)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 36, 28, 28)
            setBackgroundColor(0xFF071B22.toInt())
        }
        scroll.addView(content)
        status = TextView(this).apply {
            text = "Kinetic Car · Android Diagnostic Core\n\nBluetooth Classic foundation"
            textSize = 20f
            setTextColor(0xFFEAF4F5.toInt())
            gravity = Gravity.START
        }
        content.addView(status)
        addText("XTOOL A30M profile: selected device family")
        addText("Vehicle protocol: not yet verified")
        addText("No diagnostic commands will be sent in this preview.")
        content.addView(Button(this).apply {
            text = "Refresh paired Bluetooth devices"
            setOnClickListener { showPairedDevices() }
        })
        setContentView(scroll)
    }

    private fun addText(value: String) {
        content.addView(TextView(this).apply {
            text = value
            textSize = 14f
            setTextColor(0xFFB9CFD2.toInt())
            setPadding(0, 18, 0, 8)
        })
    }

    private fun showPairedDevices() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            status.text = "Bluetooth permission is required to list already-paired devices."
            return
        }
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null) {
            status.text = "This Android device does not expose a Bluetooth adapter."
            return
        }
        if (!adapter.isEnabled) {
            status.text = "Turn on Bluetooth, pair the XTOOL A30M in Android Settings, then refresh."
            return
        }
        val devices = try {
            adapter.bondedDevices.orEmpty().sortedBy { it.name ?: it.address }
        } catch (_: SecurityException) {
            status.text = "Bluetooth permission was not granted."
            return
        }
        status.text = if (devices.isEmpty()) {
            "No paired devices found. Pair the A30M from Android Bluetooth Settings first."
        } else {
            "Paired devices (" + devices.size + ") — inventory only; no connection attempted."
        }
        while (content.childCount > 4) content.removeViewAt(4)
        devices.forEach { device ->
            val label = try {
                (device.name ?: "Unnamed device") + "\n" + device.address
            } catch (_: SecurityException) { "Paired Bluetooth device" }
            addText(label)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_BLUETOOTH) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) showPairedDevices()
            else status.text = "Bluetooth permission denied. The app remains in safe offline mode."
        }
    }

    companion object { private const val REQUEST_BLUETOOTH = 4102 }
}
