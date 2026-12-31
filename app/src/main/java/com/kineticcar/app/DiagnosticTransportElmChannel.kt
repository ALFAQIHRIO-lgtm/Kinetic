package com.kineticcar.app

import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Adapts a blocking byte-stream transport to the timeout-aware ELM327 channel. */
class DiagnosticTransportElmChannel(
    private val transport: DiagnosticTransport,
    private val onTerminalFailure: (IOException) -> Unit = {}
) : Elm327Channel {
    private val closed = AtomicBoolean(false)
    private val terminalReported = AtomicBoolean(false)
    private val chunks = ArrayBlockingQueue<ReadResult>(64)
    private val reader = Thread({ readLoop() }, "Kinetic-OBD2-reader").apply {
        isDaemon = true
        start()
    }

    private sealed class ReadResult {
        data class Data(val bytes: ByteArray) : ReadResult()
        data class Failure(val error: IOException) : ReadResult()
    }

    override fun write(bytes: ByteArray) {
        check(!closed.get()) { "OBD2 channel is closed" }
        transport.write(bytes)
    }

    override fun readAvailable(timeoutMs: Long): ByteArray {
        require(timeoutMs in 1L..30_000L)
        check(!closed.get()) { "OBD2 channel is closed" }
        return when (val result = chunks.poll(timeoutMs, TimeUnit.MILLISECONDS)) {
            null -> ByteArray(0)
            is ReadResult.Data -> result.bytes
            is ReadResult.Failure -> throw result.error
        }
    }

    override fun discardPending() {
        chunks.removeIf { it is ReadResult.Data }
    }

    private fun readLoop() {
        val buffer = ByteArray(512)
        try {
            while (!closed.get()) {
                val count = transport.read(buffer)
                if (count < 0) {
                    reportTerminalFailure(IOException("انقطع اتصال قارئ OBD2."))
                    return
                }
                if (count == 0) continue
                if (!chunks.offer(ReadResult.Data(buffer.copyOf(count)), 250, TimeUnit.MILLISECONDS) && !closed.get()) {
                    reportTerminalFailure(IOException("قارئ OBD2 يرسل بيانات أسرع من قدرة المعالجة."))
                    return
                }
            }
        } catch (error: IOException) {
            if (!closed.get()) reportTerminalFailure(error)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun reportTerminalFailure(error: IOException) {
        if (closed.get() || !terminalReported.compareAndSet(false, true)) return
        offerTerminal(ReadResult.Failure(error))
        if (!closed.get()) {
            try { onTerminalFailure(error) } catch (_: Exception) { }
        }
    }

    private fun offerTerminal(result: ReadResult) {
        while (!closed.get() && !chunks.offer(result)) chunks.poll()
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        transport.close()
        reader.interrupt()
        chunks.clear()
        // Wake a command that is still waiting so disconnect is immediate.
        chunks.offer(ReadResult.Failure(IOException("تم إغلاق اتصال OBD2.")))
    }
}
