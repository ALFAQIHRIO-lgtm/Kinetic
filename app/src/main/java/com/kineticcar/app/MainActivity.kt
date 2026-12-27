package com.kineticcar.app

import android.Manifest
import android.app.Activity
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

class MainActivity : Activity() {
    private lateinit var content: LinearLayout
    private lateinit var status: TextView
    private lateinit var deviceList: LinearLayout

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
        val heading = TextView(this).apply {
            text = "Kinetic Car\nمركز التشخيص"
            textSize = 26f
            setTextColor(0xFFEAF4F5.toInt())
            gravity = Gravity.START
        }
        content.addView(heading)
        status = TextView(this).apply {
            text = "جارٍ التحقق من صلاحية Bluetooth..."
            textSize = 15f
            setTextColor(0xFF75D7C5.toInt())
            setPadding(0, 24, 0, 12)
        }
        content.addView(status)
        addInfo("الجهاز المستهدف: XTOOL A30M — الإصدار السابق لـ V2.0")
        addInfo("نوع الاتصال قيد التحقق: Bluetooth Classic")
        addInfo("حالة بروتوكول التشخيص: غير معتمد بعد")
        content.addView(Button(this).apply {
            text = "تحديث الأجهزة المقترنة"
            setOnClickListener { showPairedDevices() }
        })
        deviceList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 12, 0, 0)
        }
        content.addView(deviceList, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        content.addView(TextView(this).apply {
            text = "ملاحظة أمان: هذه النسخة تعرض الأجهزة المقترنة فقط. لا تنشئ اتصالاً ولا ترسل أوامر إلى وحدة السيارة."
            textSize = 12f
            setTextColor(0xFF91AEB2.toInt())
            setPadding(0, 28, 0, 8)
        })
        setContentView(scroll)
    }

    private fun addInfo(value: String) {
        content.addView(TextView(this).apply {
            text = value
            textSize = 14f
            setTextColor(0xFFB9CFD2.toInt())
            setPadding(0, 10, 0, 6)
        })
    }

    private fun showPairedDevices() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            status.text = "نحتاج إذن Bluetooth لقراءة قائمة الأجهزة المقترنة."
            return
        }
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null) {
            status.text = "هذا الهاتف لا يوفّر محول Bluetooth."
            deviceList.removeAllViews()
            return
        }
        val devices = try {
            if (!adapter.isEnabled) {
                status.text = "فعّل Bluetooth، ثم اربط جهاز XTOOL من إعدادات الهاتف."
                deviceList.removeAllViews()
                return
            }
            adapter.bondedDevices.orEmpty().sortedBy { it.name ?: it.address }
        } catch (_: SecurityException) {
            status.text = "لم يتم منح إذن Bluetooth."
            deviceList.removeAllViews()
            return
        }
        deviceList.removeAllViews()
        status.text = if (devices.isEmpty()) {
            "لا توجد أجهزة مقترنة. اربط XTOOL من إعدادات Bluetooth أولاً."
        } else {
            "الأجهزة المقترنة: ${devices.size} — عرض معلومات فقط، دون اتصال."
        }
        devices.forEach { device ->
            val label = try {
                "${device.name ?: "جهاز دون اسم"}\n${device.address}"
            } catch (_: SecurityException) { "جهاز Bluetooth مقترن" }
            deviceList.addView(TextView(this).apply {
                text = label
                textSize = 14f
                setTextColor(0xFFEAF4F5.toInt())
                setPadding(16, 14, 16, 14)
                setBackgroundColor(0xFF102B33.toInt())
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
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) showPairedDevices()
            else status.text = "تم رفض إذن Bluetooth. التطبيق يبقى في وضع آمن دون اتصال."
        }
    }

    companion object { private const val REQUEST_BLUETOOTH = 4102 }
}
