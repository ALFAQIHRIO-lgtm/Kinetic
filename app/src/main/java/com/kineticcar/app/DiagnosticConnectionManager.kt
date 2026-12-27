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
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns one explicit RFCOMM connection attempt.
 * The caller must supply a UUID verified for the exact adapter profile.
 * No UUID guessing, automatic retries, or diagnostic payloads are performed.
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

    private class Attempt(val transport: DiagnosticTransport) {
        val completed = AtomicBoolean(false)
        @Volatile var task: java.util.concurrent.Future<*>? = null
        @Volatile var timeout: java.util.concurrent.ScheduledFuture<*>? = null
    }

    private val lock = Any()
    @Volatile private var activeAttempt: Attempt? = null
    private var closed = false

    fun connect(
        device: BluetoothDevice,
        verifiedServiceUuid: UUID,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        listener: Listener
    ) {
        require(timeoutMs in MIN_TIMEOUT_MS..MAX_TIMEOUT_MS) { "Connection timeout is out of range" }
        val attempt = Attempt(transportFactory())

        synchronized(lock) {
            check(!closed) { "Connection manager is closed" }
            cancelCurrentLocked()
            activeAttempt = attempt
            callbackHandler.post { listener.onConnecting() }

            attempt.timeout = scheduler.schedule({
                if (attempt.completed.compareAndSet(false, true)) {
                    attempt.transport.close()
                    synchronized(lock) {
                        if (activeAttempt === attempt) activeAttempt = null
                    }
                    attempt.task?.cancel(true)
                    callbackHandler.post { listener.onFailure("انتهت مهلة اتصال Bluetooth.") }
                }
            }, timeoutMs, TimeUnit.MILLISECONDS)

            attempt.task = worker.submit {
                try {
                    attempt.transport.connect(device, verifiedServiceUuid)
                    if (attempt.completed.compareAndSet(false, true)) {
                        attempt.timeout?.cancel(false)
                        val currentAndConnected = synchronized(lock) {
                            activeAttempt === attempt && !closed && attempt.transport.isConnected
                        }
                        if (currentAndConnected) {
                            callbackHandler.post { listener.onConnected() }
                        } else {
                            attempt.transport.close()
                            callbackHandler.post { listener.onFailure("تم إلغاء محاولة الاتصال.") }
                        }
                    } else {
                        attempt.transport.close()
                    }
                } catch (error: SecurityException) {
                    reportFailure(attempt, listener, "إذن Bluetooth غير متاح.")
                } catch (error: IOException) {
                    reportFailure(attempt, listener, error.message ?: "تعذر إنشاء اتصال Bluetooth.")
                } catch (error: RuntimeException) {
                    reportFailure(attempt, listener, error.message ?: "حدث خطأ أثناء الاتصال.")
                }
            }
        }
    }

    fun disconnect(listener: Listener? = null) {
        synchronized(lock) { cancelCurrentLocked() }
        if (listener != null) callbackHandler.post { listener.onDisconnected() }
    }

    val isConnected: Boolean
        get() = activeAttempt?.transport?.isConnected == true

    private fun reportFailure(attempt: Attempt, listener: Listener, message: String) {
        if (attempt.completed.compareAndSet(false, true)) {
            attempt.timeout?.cancel(false)
            synchronized(lock) {
                if (activeAttempt === attempt) activeAttempt = null
            }
            attempt.transport.close()
            callbackHandler.post { listener.onFailure(message) }
        } else {
            attempt.transport.close()
        }
    }

    private fun cancelCurrentLocked() {
        val previous = activeAttempt
        activeAttempt = null
        previous?.timeout?.cancel(false)
        previous?.task?.cancel(true)
        previous?.transport?.close()
        previous?.completed?.set(true)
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
