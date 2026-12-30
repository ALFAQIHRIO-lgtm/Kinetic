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

/** One explicit RFCOMM attempt; UUID must be verified for the exact adapter profile. */
class DiagnosticConnectionManager(
    private val transportFactory: () -> DiagnosticTransport = { AndroidBluetoothClassicTransport() },
    private val callbackDispatcher: ((() -> Unit) -> Unit) = { callback ->
        Handler(Looper.getMainLooper()).post(callback)
    },
    private val worker: ExecutorService = Executors.newSingleThreadExecutor(),
    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
) : Closeable {
    interface Listener {
        fun onConnecting()
        fun onConnected()
        fun onFailure(message: String)
        fun onDisconnected()
    }

    private class Attempt(val transport: DiagnosticTransport, val generation: Long) {
        val lifecycle = ConnectionAttemptLifecycle()
        @Volatile var task: java.util.concurrent.Future<*>? = null
        @Volatile var timeout: java.util.concurrent.ScheduledFuture<*>? = null
    }

    private val lock = Any()
    private val callbackGeneration = CallbackGenerationGate()
    @Volatile private var activeAttempt: Attempt? = null
    private var closed = false

    fun connect(device: BluetoothDevice, verifiedServiceUuid: UUID,
                timeoutMs: Long = DEFAULT_TIMEOUT_MS, listener: Listener) {
        require(timeoutMs in MIN_TIMEOUT_MS..MAX_TIMEOUT_MS) { "Connection timeout is out of range" }
        synchronized(lock) {
            check(!closed) { "Connection manager is closed" }
            cancelCurrentLocked()
            val attempt = Attempt(transportFactory(), callbackGeneration.advance())
            activeAttempt = attempt
            postForAttempt(attempt) { listener.onConnecting() }

            attempt.timeout = scheduler.schedule({
                if (attempt.lifecycle.tryComplete()) {
                    attempt.transport.close()
                    synchronized(lock) {
                        if (activeAttempt === attempt) activeAttempt = null
                    }
                    attempt.task?.cancel(true)
                    postForAttempt(attempt) { listener.onFailure("انتهت مهلة اتصال Bluetooth.") }
                }
            }, timeoutMs, TimeUnit.MILLISECONDS)

            attempt.task = worker.submit {
                // The timeout/cancel path may win before this worker begins.
                // Never start a socket operation for an already-completed attempt.
                if (attempt.lifecycle.isCompleted()) return@submit
                try {
                    attempt.transport.connect(device, verifiedServiceUuid)
                    if (attempt.lifecycle.tryComplete()) {
                        attempt.timeout?.cancel(false)
                        val current = synchronized(lock) {
                            activeAttempt === attempt && !closed &&
                                attempt.transport.isConnected &&
                                callbackGeneration.isCurrent(attempt.generation)
                        }
                        if (current) {
                            postForAttempt(attempt) { listener.onConnected() }
                        } else {
                            attempt.transport.close()
                            postForAttempt(attempt) { listener.onFailure("تم إلغاء محاولة الاتصال.") }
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
        val token = synchronized(lock) {
            val next = callbackGeneration.advance()
            cancelCurrentLocked()
            next
        }
        if (listener != null) callbackDispatcher {
            val shouldNotify = synchronized(lock) {
                !closed && callbackGeneration.isCurrent(token)
            }
            // Never invoke external listener code while holding the manager lock.
            // The listener performs its own attempt-token check under the bridge lock.
            if (shouldNotify) listener.onDisconnected()
        }
    }

    val isConnected: Boolean
        get() = activeAttempt?.transport?.isConnected == true

    private fun reportFailure(attempt: Attempt, listener: Listener, message: String) {
        if (attempt.lifecycle.tryComplete()) {
            attempt.timeout?.cancel(false)
            val wasCurrent = synchronized(lock) {
                val current = activeAttempt === attempt &&
                    callbackGeneration.isCurrent(attempt.generation)
                if (activeAttempt === attempt) activeAttempt = null
                current
            }
            attempt.transport.close()
            if (wasCurrent) postForAttempt(attempt) { listener.onFailure(message) }
        } else {
            attempt.transport.close()
        }
    }

    private fun postForAttempt(attempt: Attempt, callback: () -> Unit) {
        callbackDispatcher {
            val shouldRun = synchronized(lock) {
                !closed && callbackGeneration.isCurrent(attempt.generation)
            }
            // Do not call listener code under the manager lock. Listener callbacks
            // may close this manager; lock ordering must remain manager-independent.
            if (shouldRun) callback()
        }
    }

    private fun cancelCurrentLocked() {
        val previous = activeAttempt
        activeAttempt = null

        // Claim the terminal state before interrupting/closing resources.
        // Otherwise the worker can win the completion race after cancellation
        // has begun but before the lifecycle is marked complete.
        previous?.lifecycle?.tryComplete()
        previous?.timeout?.cancel(false)
        previous?.task?.cancel(true)
        previous?.transport?.close()
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            callbackGeneration.advance()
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
