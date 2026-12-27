package com.kineticcar.app

import android.bluetooth.BluetoothDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DiagnosticConnectionManagerTest {
    private val bluetoothDevice: BluetoothDevice = mock(BluetoothDevice::class.java)
    private class FakeTransport(
        private val blockUntilClosed: Boolean = false,
        private val failConnect: Boolean = false
    ) : DiagnosticTransport {
        private val closed = CountDownLatch(1)
        @Volatile private var connected = false
        val connectStarted = CountDownLatch(1)
        val closeCount = AtomicInteger(0)

        override val isConnected: Boolean get() = connected

        override fun connect(device: BluetoothDevice, serviceUuid: UUID) {
            connectStarted.countDown()
            if (blockUntilClosed) {
                if (!closed.await(5, TimeUnit.SECONDS)) throw IOException("fake transport wait expired")
                throw IOException("fake transport closed")
            }
            if (failConnect) throw IOException("fake connect failure")
            connected = true
        }

        override fun read(buffer: ByteArray): Int = -1
        override fun write(bytes: ByteArray) = Unit

        override fun close() {
            connected = false
            closeCount.incrementAndGet()
            closed.countDown()
        }
    }

    private class RecordingListener : DiagnosticConnectionManager.Listener {
        val connecting = AtomicInteger(0)
        val connected = AtomicInteger(0)
        val failures = mutableListOf<String>()
        val disconnected = AtomicInteger(0)

        override fun onConnecting() { connecting.incrementAndGet() }
        override fun onConnected() { connected.incrementAndGet() }
        override fun onFailure(message: String) { synchronized(failures) { failures.add(message) } }
        override fun onDisconnected() { disconnected.incrementAndGet() }
    }

    private fun manager(transport: FakeTransport): DiagnosticConnectionManager {
        return DiagnosticConnectionManager(
            transportFactory = { transport },
            callbackDispatcher = { callback -> callback() },
            worker = Executors.newSingleThreadExecutor(),
            scheduler = Executors.newSingleThreadScheduledExecutor()
        )
    }

    @Test
    fun successfulTransportConnectNotifiesListenerAndReportsConnected() {
        val transport = FakeTransport()
        val manager = manager(transport)
        val listener = RecordingListener()
        try {
            manager.connect(bluetoothDevice, UUID.randomUUID(), listener = listener)
            assertTrue(waitUntil { listener.connected.get() == 1 })
            assertEquals(1, listener.connecting.get())
            assertTrue(manager.isConnected)
            assertTrue(listener.failures.isEmpty())
        } finally {
            manager.close()
        }
    }

    @Test
    fun disconnectClosesPendingTransportAndSuppressesLateConnectedCallback() {
        val transport = FakeTransport(blockUntilClosed = true)
        val manager = manager(transport)
        val listener = RecordingListener()
        try {
            manager.connect(bluetoothDevice, UUID.randomUUID(), timeoutMs = 5_000, listener = listener)
            assertTrue(transport.connectStarted.await(2, TimeUnit.SECONDS))
            manager.disconnect(listener)
            assertEquals(1, listener.disconnected.get())
            assertFalse(manager.isConnected)
            assertTrue(waitUntil { transport.closeCount.get() > 0 })
            Thread.sleep(50)
            assertEquals(0, listener.connected.get())
            assertTrue(listener.failures.isEmpty())
        } finally {
            manager.close()
        }
    }

    @Test
    fun startingNewAttemptCancelsOldAttemptAndOnlyNewAttemptCanConnect() {
        val oldTransport = FakeTransport(blockUntilClosed = true)
        val newTransport = FakeTransport()
        val transports = java.util.concurrent.ConcurrentLinkedQueue(
            listOf(oldTransport, newTransport)
        )
        val manager = DiagnosticConnectionManager(
            transportFactory = { transports.remove() },
            callbackDispatcher = { callback -> callback() },
            worker = Executors.newSingleThreadExecutor(),
            scheduler = Executors.newSingleThreadScheduledExecutor()
        )
        val oldListener = RecordingListener()
        val newListener = RecordingListener()
        try {
            manager.connect(bluetoothDevice, UUID.randomUUID(), timeoutMs = 5_000, listener = oldListener)
            assertTrue(oldTransport.connectStarted.await(2, TimeUnit.SECONDS))

            manager.connect(bluetoothDevice, UUID.randomUUID(), listener = newListener)

            assertTrue(waitUntil { newListener.connected.get() == 1 })
            assertTrue(manager.isConnected)
            assertEquals(0, oldListener.connected.get())
            assertTrue(oldListener.failures.isEmpty())
            assertEquals(1, newListener.connecting.get())
            assertTrue(newListener.failures.isEmpty())
            assertTrue(oldTransport.closeCount.get() > 0)
        } finally {
            manager.close()
        }
    }

    @Test
    fun timeoutClosesTransportAndReportsFailureOnce() {
        val transport = FakeTransport(blockUntilClosed = true)
        val manager = manager(transport)
        val listener = RecordingListener()
        try {
            manager.connect(bluetoothDevice, UUID.randomUUID(), timeoutMs = 1_000, listener = listener)
            assertTrue(transport.connectStarted.await(2, TimeUnit.SECONDS))
            assertTrue(waitUntil { synchronized(listener.failures) { listener.failures.size == 1 } })
            assertFalse(manager.isConnected)
            assertEquals(0, listener.connected.get())
            assertTrue(transport.closeCount.get() > 0)
        } finally {
            manager.close()
        }
    }

    @Test
    fun closingManagerSuppressesAlreadyQueuedCallbacksAndRejectsNewAttempts() {
        val transport = FakeTransport()
        val queuedCallbacks = java.util.Collections.synchronizedList(mutableListOf<() -> Unit>())
        val manager = DiagnosticConnectionManager(
            transportFactory = { transport },
            callbackDispatcher = { callback -> queuedCallbacks.add(callback) },
            worker = Executors.newSingleThreadExecutor(),
            scheduler = Executors.newSingleThreadScheduledExecutor()
        )
        val listener = RecordingListener()

        manager.connect(bluetoothDevice, UUID.randomUUID(), listener = listener)
        assertTrue(waitUntil { queuedCallbacks.size >= 2 })

        manager.close()
        val callbacksToRun = synchronized(queuedCallbacks) { queuedCallbacks.toList().also { queuedCallbacks.clear() } }
        callbacksToRun.forEach { it() }

        assertEquals(0, listener.connecting.get())
        assertEquals(0, listener.connected.get())
        assertTrue(listener.failures.isEmpty())
        assertFalse(manager.isConnected)

        var rejected = false
        try {
            manager.connect(bluetoothDevice, UUID.randomUUID(), listener = RecordingListener())
        } catch (_: IllegalStateException) {
            rejected = true
        }
        assertTrue("A closed manager must reject new attempts", rejected)
    }

    @Test
    fun transportFailureIsReportedAndNeverLeavesManagerConnected() {
        val transport = FakeTransport(failConnect = true)
        val manager = manager(transport)
        val listener = RecordingListener()
        try {
            manager.connect(bluetoothDevice, UUID.randomUUID(), listener = listener)
            assertTrue(waitUntil { synchronized(listener.failures) { listener.failures.size == 1 } })
            assertFalse(manager.isConnected)
            assertEquals(0, listener.connected.get())
        } finally {
            manager.close()
        }
    }


    @Test
    fun disconnectRacingTimeoutNeverDeliversConnectedAndKeepsTerminalCallbacksBounded() {
        val transport = FakeTransport(blockUntilClosed = true)
        val manager = manager(transport)
        val listener = RecordingListener()
        try {
            manager.connect(bluetoothDevice, UUID.randomUUID(), timeoutMs = 1_000, listener = listener)
            assertTrue(transport.connectStarted.await(2, TimeUnit.SECONDS))

            // Deliberately issue disconnect at the timeout boundary. Either terminal
            // path may win, but stale success must never escape and callbacks stay bounded.
            Thread.sleep(950)
            manager.disconnect(listener)

            assertTrue(waitUntil { listener.disconnected.get() == 1 })
            assertTrue(waitUntil { transport.closeCount.get() > 0 })
            Thread.sleep(100)
            assertEquals(0, listener.connected.get())
            assertTrue("At most one timeout failure may be delivered",
                synchronized(listener.failures) { listener.failures.size <= 1 })
            assertFalse(manager.isConnected)
        } finally {
            manager.close()
        }
    }

    @Test
    fun managerAcceptsFreshAttemptAfterPreviousAttemptTimesOut() {
        val expiredTransport = FakeTransport(blockUntilClosed = true)
        val replacementTransport = FakeTransport()
        val transports = java.util.concurrent.ConcurrentLinkedQueue(
            listOf(expiredTransport, replacementTransport)
        )
        val manager = DiagnosticConnectionManager(
            transportFactory = { transports.remove() },
            callbackDispatcher = { callback -> callback() },
            worker = Executors.newSingleThreadExecutor(),
            scheduler = Executors.newSingleThreadScheduledExecutor()
        )
        val expiredListener = RecordingListener()
        val replacementListener = RecordingListener()
        try {
            manager.connect(bluetoothDevice, UUID.randomUUID(), timeoutMs = 1_000, listener = expiredListener)
            assertTrue(expiredTransport.connectStarted.await(2, TimeUnit.SECONDS))
            assertTrue(waitUntil {
                synchronized(expiredListener.failures) { expiredListener.failures.size == 1 }
            })
            assertFalse(manager.isConnected)
            assertTrue(expiredTransport.closeCount.get() > 0)

            manager.connect(bluetoothDevice, UUID.randomUUID(), listener = replacementListener)
            assertTrue(waitUntil { replacementListener.connected.get() == 1 })
            assertTrue(manager.isConnected)
            assertEquals(1, synchronized(expiredListener.failures) { expiredListener.failures.size })
            assertEquals(0, expiredListener.connected.get())
            assertTrue(replacementListener.failures.isEmpty())
        } finally {
            manager.close()
        }
    }

    private fun waitUntil(timeoutMs: Long = 3_000, condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(10)
        }
        return condition()
    }
}
