package com.kineticcar.app

import android.bluetooth.BluetoothDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DiagnosticTransportElmChannelTest {
    private class FailingTransport(private val failure: IOException) : DiagnosticTransport {
        @Volatile private var closed = false
        override val isConnected: Boolean get() = !closed
        override fun connect(device: BluetoothDevice, serviceUuid: UUID) = Unit
        override fun read(buffer: ByteArray): Int {
            if (closed) throw IOException("closed")
            throw failure
        }
        override fun write(bytes: ByteArray) {
            if (closed) throw IOException("closed")
        }
        override fun close() { closed = true }
    }

    @Test
    fun reportsTerminalReadFailureToLifecycleObserverAndProtocolReader() {
        val failure = IOException("Bluetooth link lost")
        val notified = CountDownLatch(1)
        val callbackCount = AtomicInteger(0)
        val channel = DiagnosticTransportElmChannel(FailingTransport(failure)) {
            callbackCount.incrementAndGet()
            notified.countDown()
        }

        try {
            assertTrue("Terminal failure callback was not delivered", notified.await(2, TimeUnit.SECONDS))
            try {
                channel.readAvailable(1_000)
                throw AssertionError("Expected the terminal read failure")
            } catch (error: IOException) {
                assertEquals("Bluetooth link lost", error.message)
            }
            assertEquals(1, callbackCount.get())
        } finally {
            channel.close()
        }
    }


    @Test
    fun intentionalCloseDoesNotReportTransportLoss() {
        val readStarted = CountDownLatch(1)
        val releaseRead = CountDownLatch(1)
        val callback = CountDownLatch(1)
        val transport = object : DiagnosticTransport {
            @Volatile private var closed = false
            override val isConnected: Boolean get() = !closed
            override fun connect(device: BluetoothDevice, serviceUuid: UUID) = Unit
            override fun read(buffer: ByteArray): Int {
                readStarted.countDown()
                releaseRead.await()
                throw IOException("socket closed")
            }
            override fun write(bytes: ByteArray) = Unit
            override fun close() {
                closed = true
                releaseRead.countDown()
            }
        }
        val channel = DiagnosticTransportElmChannel(transport) { callback.countDown() }

        assertTrue("Reader did not start", readStarted.await(2, TimeUnit.SECONDS))
        channel.close()
        assertTrue(
            "Intentional close was incorrectly reported as link loss",
            !callback.await(200, TimeUnit.MILLISECONDS)
        )
    }

    @Test
    fun reportsEndOfStreamAsTerminalFailure() {
        val transport = object : DiagnosticTransport {
            override val isConnected: Boolean get() = true
            override fun connect(device: BluetoothDevice, serviceUuid: UUID) = Unit
            override fun read(buffer: ByteArray): Int = -1
            override fun write(bytes: ByteArray) = Unit
            override fun close() = Unit
        }
        val notified = CountDownLatch(1)
        val channel = DiagnosticTransportElmChannel(transport) { notified.countDown() }

        try {
            assertTrue("EOF was not reported", notified.await(2, TimeUnit.SECONDS))
            try {
                channel.readAvailable(1_000)
                throw AssertionError("Expected EOF to terminate the channel")
            } catch (error: IOException) {
                assertTrue(error.message!!.contains("انقطع اتصال"))
            }
        } finally {
            channel.close()
        }
    }
}
