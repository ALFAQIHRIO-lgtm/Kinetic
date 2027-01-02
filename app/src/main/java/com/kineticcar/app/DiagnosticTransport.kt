package com.kineticcar.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import java.io.Closeable
import java.io.IOException
import java.util.UUID

/**
 * Transport only: a Bluetooth socket is not proof of an OBD/vehicle session.
 * The caller must use a service UUID verified for the exact adapter profile.
 */
interface DiagnosticTransport : Closeable {
    val isConnected: Boolean
    @Throws(IOException::class) fun connect(device: BluetoothDevice, serviceUuid: UUID)
    @Throws(IOException::class) fun read(buffer: ByteArray): Int
    @Throws(IOException::class) fun write(bytes: ByteArray)
    override fun close()
}

/**
 * Generic Android RFCOMM transport.
 *
 * The socket is published before the blocking connect call so close() can
 * interrupt a pending connection attempt. No diagnostic commands are issued.
 */
class AndroidBluetoothClassicTransport : DiagnosticTransport {
    @Volatile private var socket: BluetoothSocket? = null
    private val lock = Any()

    override val isConnected: Boolean
        get() = socket?.isConnected == true

    @SuppressLint("MissingPermission") // The native bridge checks BLUETOOTH_CONNECT before starting this transport.
    override fun connect(device: BluetoothDevice, serviceUuid: UUID) {
        val candidate = synchronized(lock) {
            closeLocked()
            device.createRfcommSocketToServiceRecord(serviceUuid).also { socket = it }
        }

        try {
            candidate.connect()
            if (socket !== candidate || !candidate.isConnected) {
                throw IOException("Bluetooth connection was cancelled")
            }
        } catch (error: IOException) {
            synchronized(lock) {
                if (socket === candidate) socket = null
            }
            try {
                candidate.close()
            } catch (_: IOException) {
                // Preserve the original connection error.
            }
            throw error
        } catch (error: SecurityException) {
            synchronized(lock) {
                if (socket === candidate) socket = null
            }
            try {
                candidate.close()
            } catch (_: IOException) {
                // Preserve the original permission error.
            }
            throw error
        }
    }

    override fun read(buffer: ByteArray): Int {
        val active = socket?.takeIf { it.isConnected }
            ?: throw IOException("Bluetooth transport is not connected")
        return active.inputStream.read(buffer)
    }

    override fun write(bytes: ByteArray) {
        val active = socket?.takeIf { it.isConnected }
            ?: throw IOException("Bluetooth transport is not connected")
        active.outputStream.write(bytes)
        active.outputStream.flush()
    }

    override fun close() {
        val active = synchronized(lock) {
            val current = socket
            socket = null
            current
        }
        try {
            active?.close()
        } catch (_: IOException) {
            // Closing is best-effort and must remain safe during cancellation.
        }
    }

    private fun closeLocked() {
        val previous = socket
        socket = null
        try {
            previous?.close()
        } catch (_: IOException) {
            // Continue creating the explicitly requested replacement socket.
        }
    }
}
