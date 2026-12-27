package com.kineticcar.app

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import java.io.Closeable
import java.io.IOException
import java.util.UUID

/** Transport only: a Bluetooth socket is not proof of an OBD/vehicle session. */
interface DiagnosticTransport : Closeable {
    val isConnected: Boolean
    @Throws(IOException::class) fun connect(device: BluetoothDevice, serviceUuid: UUID)
    @Throws(IOException::class) fun read(buffer: ByteArray): Int
    @Throws(IOException::class) fun write(bytes: ByteArray)
    override fun close()
}

/**
 * Generic Android RFCOMM transport. The caller must provide a UUID verified
 * for the exact adapter profile. No diagnostic commands are issued here.
 */
class AndroidBluetoothClassicTransport : DiagnosticTransport {
    @Volatile private var socket: BluetoothSocket? = null
    override val isConnected: Boolean get() = socket?.isConnected == true

    @Synchronized
    override fun connect(device: BluetoothDevice, serviceUuid: UUID) {
        close()
        val candidate = device.createRfcommSocketToServiceRecord(serviceUuid)
        try {
            candidate.connect()
            socket = candidate
        } catch (error: IOException) {
            try { candidate.close() } catch (_: IOException) { }
            throw error
        }
    }

    @Synchronized
    override fun read(buffer: ByteArray): Int {
        val active = socket ?: throw IOException("Bluetooth transport is not connected")
        return active.inputStream.read(buffer)
    }

    @Synchronized
    override fun write(bytes: ByteArray) {
        val active = socket ?: throw IOException("Bluetooth transport is not connected")
        active.outputStream.write(bytes)
        active.outputStream.flush()
    }

    @Synchronized
    override fun close() {
        try { socket?.close() } finally { socket = null }
    }
}
