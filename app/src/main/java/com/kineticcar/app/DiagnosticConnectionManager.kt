package com.kineticcar.app

import android.bluetooth.BluetoothDevice
import android.os.Handler
import android.os.Looper
import java.io.Closeable
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns one explicit RFCOMM connection attempt.
 *
 * A caller must supply a service UUID verified for the exact adapter.
 * This class never guesses a UUID, retries automatically, or sends payloads.
 */
class DiagnosticConnectionManager(
    private val transportFactory: () -> DiagnosticTransport = { AndroidBluetoothClassicTransport() },
    private val callbackHandler: Handler = Handler(Looper.getMainLooper()),
    private val worker: ExecutorService = Executors.newSingleThreadExecutor(),
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
) : Closeable {

    interface Listener {
        fun onConnecting()
        fun onConnected()
        fun onFailure(message: String)
        fun onDisconnected()
    }

    private val lock = Any()
    @Volatile private var activeTransport: DiagnosticTransport? = null
    private var connectTask: java.util.concurrent.Future<*>? = null
    private var timeoutTask: ScheduledFuture<*>? = null
    private var closed = false

    fun connect(
        device: BluetoothDevice,
        verifiedServiceUuid: UUID,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        listener: Listener
    ) {
        require(timeoutMs in MIN_TIMEOUT_MS..MAX_TIMEOUT_MS) { "Connection timeout is out of range" }

        val transport = transportFactory()
        val completed = AtomicBoolean(false)

        synchronized(lock) {
            check(!closed) { "Connection manager is closed" }
            cancelCurrentLocked()
            activeTransport = transport
            callbackHandler.post { listener.onConnecting() }

            timeoutTask = scheduler.schedule({
                if (completed.compareAndSet(false, true)) {
                    transport.close()
                    synchronized(lock) {
                        if (activeTransport === transport) activeTransport = null
                        connectTask?.cancel(true)
                        connectTask = null
                    }
                    callbackHandler.post { listener.onFailure("انتهت مهلة اتصال Bluetooth.") }
                }
            }, timeoutMs, TimeUnit.MILLISECONDS)

            connectTask = worker.submit {
                try {
                    transport.connect(device, verifiedServiceUuid)
                    if (completed.compareAndSet(false, true)) {
                        timeoutTask?.cancel(false)
                        val stillCurrent = synchronized(lock) {
                            !closed && activeTransport === transport && transport.isConnected
                        }
                        if (stillCurrent) {
                            callbackHandler.post { listener.onConnected() }
                        } else {
                            transport.close()
                            callbackHandler.post { listener.onFailure("تم إلغاء محاولة الاتصال.") }
                        }
                    } else {
                        transport.close()
                    }
                } catch (error: SecurityException) {
                    reportFailure(transport, completed, listener, "إذن Bluetooth غير متاح.")
                } catch (error: IOException) {
                    reportFailure(transport, completed, listener, error.message ?: "تعذر إنشاء اتصال Bluetooth.")
                } catch (error: RuntimeException) {
                    reportFailure(transport, completed, listener, error.message ?: "حدث خطأ أثناء الاتصال.")
                }
            }
        }
    }

    fun disconnect(listener: Listener? = null) {
        synchronized(lock) {
            cancelCurrentLocked()
        }
        if (listener != null) callbackHandler.post { listener.onDisconnected() }
    }

    val isConnected: Boolean
        get() = activeTransport?.isConnected == true

    private fun reportFailure(
        transport: DiagnosticTransport,
        completed: AtomicBoolean,
        listener: Listener,
        message: String
    ) {
        if (completed.compareAndSet(false, true)) {
            timeoutTask?.cancel(false)
            synchronized(lock) {
                if (activeTransport === transport) activeTransport = null
                connectTask = null
            }
            transport.close()
            callbackHandler.post { listener.onFailure(message) }
        } else {
            transport.close()
        }
    }

    private fun cancelCurrentLocked() {
        timeoutTask?.cancel(false)
        timeoutTask = null
        connectTask?.cancel(true)
        connectTask = null
        activeTransport?.close()
        activeTransport = null
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            cancelCurrentLocked()
        }
        worker.shutdownNow()
        scheduler.shutdownNow()
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 12_000L
        const val MIN_TIMEOUT_MS = 1_000L
        const val MAX_TIMEOUT_MS = 30_000L
    }
}
