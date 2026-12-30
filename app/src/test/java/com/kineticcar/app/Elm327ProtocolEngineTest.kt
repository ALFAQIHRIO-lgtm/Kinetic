package com.kineticcar.app

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue

class Elm327ProtocolEngineTest {
    private class FakeChannel(chunks: List<String>) : Elm327Channel {
        val writes = mutableListOf<String>()
        private val queue = ConcurrentLinkedQueue(chunks.map { it.toByteArray(Charsets.US_ASCII) })
        override fun write(bytes: ByteArray) { writes.add(String(bytes, Charsets.US_ASCII)) }
        override fun readAvailable(timeoutMs: Long): ByteArray = queue.poll() ?: ByteArray(0)
        override fun close() = Unit
    }

    @Test fun handlesFragmentedResponseAndStripsCommandEcho() {
        val channel = FakeChannel(listOf("010", "0\r", "41 00 BE 3E B8 13\r", ">"))
        val engine = Elm327ProtocolEngine(channel)
        val reply = engine.execute("0100")
        assertEquals("0100\r", channel.writes.single())
        assertEquals(listOf("41 00 BE 3E B8 13"), reply.lines)
    }

    @Test fun rejectsCommandsOutsideAllowlist() {
        val engine = Elm327ProtocolEngine(FakeChannel(emptyList()))
        try {
            engine.execute("AT+GMR")
            fail("Unsupported command should be rejected")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun rejectsActuatorAndConfigurationServiceModes() {
        val engine = Elm327ProtocolEngine(FakeChannel(emptyList()))
        listOf("2F0100", "2E0100", "310100", "080100").forEach { command ->
            try {
                engine.execute(command)
                fail("State-changing service $command must be rejected")
            } catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun allowsExplicitClearCodesModeAfterUiConfirmationFlow() {
        val channel = FakeChannel(listOf("44\r>"))
        val reply = Elm327ProtocolEngine(channel).execute("04")
        assertEquals("04\r", channel.writes.single())
        assertEquals(listOf("44"), reply.lines)
    }

    @Test fun adapterErrorResponseIsNotReportedAsSuccess() {
        val engine = Elm327ProtocolEngine(FakeChannel(listOf("NO DATA\r>")))
        try {
            engine.execute("010C")
            fail("NO DATA should be surfaced")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("لم يقبل"))
        }
    }

    @Test fun ignoresEmptyReadsUntilResponseDeadline() {
        val engine = Elm327ProtocolEngine(FakeChannel(emptyList()), responseTimeoutMs = 250)
        try {
            engine.execute("0100")
            fail("Missing prompt should time out")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("مهلة"))
        }
    }
}
