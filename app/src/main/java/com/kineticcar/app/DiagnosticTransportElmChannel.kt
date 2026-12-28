package com.kineticcar.app

import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Adapts a blocking byte-stream transport to the timeout-aware ELM327 channel. */
class DiagnosticTransportElmChannel(private val transport: DiagnosticTransport) : Elm327Channel {
    private val closed = AtomicBoolean(false)
    private val chunks = ArrayBlockingQueue<ReadResult>(64)
    private val reader = Thread({ readLoop() }, "Kinetic-OBD2-reader").apply {
        isDaemon = true
        start()
    }

    private sealed class ReadResult {
        data class Data(val bytes: ByteArray) : ReadResult()
        data class Failure(val error: IOException) : ReadResult()
        object End : ReadResult()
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
            ReadResult.End -> throw IOException("انقطع اتصال قارئ OBD2.")
        }
    }

    private fun readLoop() {
        val buffer = ByteArray(512)
        try {
            while (!closed.get()) {
                val count = transport.read(buffer)
                if (count < 0) {
                    offerTerminal(ReadResult.End)
                    return
                }
                if (count == 0) continue
                if (!chunks.offer(ReadResult.Data(buffer.copyOf(count)), 250, TimeUnit.MILLISECONDS) && !closed.get()) {
                    offerTerminal(ReadResult.Failure(IOException("قارئ OBD2 يرسل بيانات أسرع من قدرة المعالجة.")))
                    return
                }
            }
        } catch (error: IOException) {
            if (!closed.get()) offerTerminal(ReadResult.Failure(error))
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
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
    }
}
