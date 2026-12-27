package com.kineticcar.app

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.UUID

class MainActivity : Activity() {
    private val session = DiagnosticSessionController()
    private val connectionManager = DiagnosticConnectionManager()
    private var selectedDevice: BluetoothDevice? = null
    private lateinit var content: LinearLayout
    private lateinit var status: TextView
    private lateinit var deviceList: LinearLayout
    private lateinit var sessionState: TextView
    private lateinit var connectButton: Button
    private lateinit var selectedDeviceLabel: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
        if (requiresBluetoothPermission()) {
            session.moveTo(DiagnosticSessionState.PERMISSION_REQUIRED)
            status.text = "نحتاج إذن Bluetooth لعرض الأجهزة المقترنة."
            updateSessionState()
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQUEST_BLUETOOTH)
        } else {
            session.moveTo(DiagnosticSessionState.PERMISSION_GRANTED)
            showPairedDevices()
        }
    }

    private fun requiresBluetoothPermission(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED

    private fun render() {
        val scroll = ScrollView(this)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 36, 28, 28)
            setBackgroundColor(0xFF071B22.toInt())
        }
        scroll.addView(content)

        content.addView(TextView(this).apply {
            text = "Kinetic Car\nمركز التشخيص"
            textSize = 26f
            setTextColor(0xFFEAF4F5.toInt())
            gravity = Gravity.START
        })

        status = TextView(this).apply {
            text = "جارٍ التحقق من صلاحية Bluetooth..."
            textSize = 15f
            setTextColor(0xFF75D7C5.toInt())
            setPadding(0, 24, 0, 12)
        }
        content.addView(status)

        sessionState = TextView(this).apply {
            textSize = 12f
            setTextColor(0xFF91AEB2.toInt())
            setPadding(0, 0, 0, 16)
        }
        content.addView(sessionState)
        addInfo("الجهاز المستهدف: XTOOL A30M — الإصدار السابق لـ V2.0")
        addInfo("نوع الاتصال: Bluetooth Classic / RFCOMM")
        addInfo("UUID الخاص بخدمة XTOOL: لم يتم توثيقه بعد؛ الاتصال معطّل للحماية.")

        content.addView(Button(this).apply {
            text = "تحديث الأجهزة المقترنة"
            setOnClickListener {
                // Stop any previous transport before refreshing the paired-device list.
                connectionManager.disconnect()
                session.reset()
                selectedDevice = null
                if (requiresBluetoothPermission()) {
                    session.moveTo(DiagnosticSessionState.PERMISSION_REQUIRED)
                    status.text = "إذن Bluetooth مطلوب لعرض الأجهزة."
                    updateSessionState()
                    requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQUEST_BLUETOOTH)
                } else {
                    session.reset()
                    selectedDevice = null
                    session.moveTo(DiagnosticSessionState.PERMISSION_GRANTED)
                    showPairedDevices()
                }
            }
        })

        selectedDeviceLabel = TextView(this).apply {
            text = "لم يتم اختيار جهاز."
            textSize = 14f
            setTextColor(0xFF75D7C5.toInt())
            setPadding(0, 18, 0, 8)
        }
        content.addView(selectedDeviceLabel)

        connectButton = Button(this).apply {
            text = "الاتصال بجهاز الفحص"
            isEnabled = false
            setOnClickListener { connectSelectedDevice() }
        }
        content.addView(connectButton)

        deviceList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 12, 0, 0)
        }
        content.addView(deviceList, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        content.addView(TextView(this).apply {
            text = "ملاحظة أمان: اختيار الجهاز متاح، لكن الاتصال الفعلي يظل محظوراً حتى توثيق UUID الخاص بهذا الإصدار من XTOOL. لا تُرسل أوامر مجهولة."
            textSize = 12f
            setTextColor(0xFF91AEB2.toInt())
            setPadding(0, 28, 0, 8)
        })
        setContentView(scroll)
        updateSessionState()
    }

    private fun addInfo(value: String) {
        content.addView(TextView(this).apply {
            text = value
            textSize = 14f
            setTextColor(0xFFB9CFD2.toInt())
            setPadding(0, 10, 0, 6)
        })
    }

    private fun updateSessionState() {
        sessionState.text = "حالة الجلسة: ${session.state} · إرسال أوامر التشخيص: ${if (session.canSendDiagnosticCommands) "مسموح بعد التحقق" else "محظور حالياً"}"
    }

    private fun connectSelectedDevice() {
        val device = selectedDevice ?: run {
            status.text = "اختر جهازاً مقترناً أولاً."
            return
        }
        val serviceUuid = VERIFIED_XTOOL_SERVICE_UUID
        if (serviceUuid == null) {
            status.text = "لم يبدأ الاتصال: UUID الخاص بخدمة XTOOL غير موثق لهذا الإصدار. لن نخمنه."
            return
        }
        if (requiresBluetoothPermission()) {
            status.text = "إذن Bluetooth مطلوب قبل الاتصال."
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQUEST_BLUETOOTH)
            return
        }
        if (session.state != DiagnosticSessionState.DEVICE_PAIRED) {
            session.reset()
            session.moveTo(DiagnosticSessionState.PERMISSION_GRANTED)
            session.moveTo(DiagnosticSessionState.DEVICE_PAIRED)
        }
        if (!session.moveTo(DiagnosticSessionState.TRANSPORT_CONNECTING)) {
            status.text = "تعذر بدء الاتصال من الحالة الحالية."
            updateSessionState()
            return
        }
        updateSessionState()
        connectionManager.connect(device, serviceUuid, listener = object : DiagnosticConnectionManager.Listener {
            override fun onConnecting() {
                status.text = "جارٍ إنشاء اتصال Bluetooth..."
            }

            override fun onConnected() {
                if (isFinishing || isDestroyed) return
                session.moveTo(DiagnosticSessionState.TRANSPORT_CONNECTED)
                session.moveTo(DiagnosticSessionState.PROTOCOL_VERIFICATION_REQUIRED)
                status.text = "اتصال Bluetooth قائم؛ بروتوكول التشخيص لم يُتحقق منه بعد."
                updateSessionState()
            }

            override fun onFailure(message: String) {
                if (isFinishing || isDestroyed) return
                session.fail(message)
                status.text = message
                updateSessionState()
            }

            override fun onDisconnected() {
                if (isFinishing || isDestroyed) return
                if (session.state != DiagnosticSessionState.IDLE) session.reset()
                status.text = "تم فصل جهاز الفحص."
                updateSessionState()
            }
        })
    }

    private fun showPairedDevices() {
        if (requiresBluetoothPermission()) {
            session.moveTo(DiagnosticSessionState.PERMISSION_REQUIRED)
            status.text = "نحتاج إذن Bluetooth لقراءة قائمة الأجهزة المقترنة."
            updateSessionState()
            return
        }

        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null) {
            session.moveTo(DiagnosticSessionState.DEVICE_NOT_PAIRED)
            status.text = "هذا الهاتف لا يوفّر محول Bluetooth."
            deviceList.removeAllViews()
            updateSessionState()
            return
        }

        val devices = try {
            if (!adapter.isEnabled) {
                session.moveTo(DiagnosticSessionState.DEVICE_NOT_PAIRED)
                status.text = "فعّل Bluetooth، ثم اربط جهاز XTOOL من إعدادات الهاتف."
                deviceList.removeAllViews()
                updateSessionState()
                return
            }
            adapter.bondedDevices.orEmpty().sortedBy { it.name ?: it.address }
        } catch (_: SecurityException) {
            session.moveTo(DiagnosticSessionState.PERMISSION_REQUIRED)
            status.text = "لم يتم منح إذن Bluetooth."
            deviceList.removeAllViews()
            updateSessionState()
            return
        }

        deviceList.removeAllViews()
        selectedDevice = null
        selectedDeviceLabel.text = "لم يتم اختيار جهاز."
        connectButton.isEnabled = false
        if (devices.isEmpty()) {
            session.moveTo(DiagnosticSessionState.DEVICE_NOT_PAIRED)
            status.text = "لا توجد أجهزة مقترنة. اربط XTOOL من إعدادات الهاتف أولاً."
        } else {
            session.moveTo(DiagnosticSessionState.DEVICE_PAIRED)
            status.text = "الأجهزة المقترنة: ${devices.size} — اختر جهاز الفحص."
        }
        updateSessionState()

        devices.forEach { device ->
            val label = try {
                "${device.name ?: "جهاز دون اسم"}\n${device.address}"
            } catch (_: SecurityException) {
                "جهاز Bluetooth مقترن"
            }
            deviceList.addView(Button(this).apply {
                text = label
                isAllCaps = false
                setOnClickListener {
                    selectedDevice = device
                    selectedDeviceLabel.text = "الجهاز المختار: $label"
                    connectButton.isEnabled = VERIFIED_XTOOL_SERVICE_UUID != null
                    status.text = if (connectButton.isEnabled) {
                        "تم اختيار الجهاز. يمكنك بدء الاتصال."
                    } else {
                        "تم اختيار الجهاز، لكن الاتصال معطّل حتى توثيق UUID الخاص بـ XTOOL."
                    }
                }
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 10 })
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_BLUETOOTH) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                session.moveTo(DiagnosticSessionState.PERMISSION_GRANTED)
                showPairedDevices()
            } else {
                session.fail("Bluetooth permission denied")
                status.text = "تم رفض إذن Bluetooth. التطبيق يبقى في وضع آمن دون اتصال."
                updateSessionState()
            }
        }
    }

    override fun onDestroy() {
        connectionManager.close()
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_BLUETOOTH = 4102
        // Intentionally null until verified from reliable documentation or protocol capture.
        private val VERIFIED_XTOOL_SERVICE_UUID: UUID? = null
    }
}
