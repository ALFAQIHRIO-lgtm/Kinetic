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

    @Test fun allowsOnlyReadOnlyObdModes() {
        listOf("0100", "010C", "020C00", "03", "07", "0902", "0A").forEach { command ->
            val engine = Elm327ProtocolEngine(FakeChannel(listOf("NO DATA\r>")))
            try { engine.execute(command) } catch (_: IOException) { }
        }
    }

    @Test fun rejectsWriteAndUnsupportedObdModes() {
        val engine = Elm327ProtocolEngine(FakeChannel(emptyList()))
        listOf("04", "05", "06", "08", "0B", "1000", "ATPP").forEach { command ->
            try {
                engine.execute(command)
                fail("Unsupported or write command should be rejected: " + command)
            } catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun clearCodesRequiresExplicitConfirmedEntryPoint() {
        val blocked = Elm327ProtocolEngine(FakeChannel(emptyList()))
        try { blocked.execute("04"); fail("Mode 04 must be blocked") }
        catch (_: IllegalArgumentException) { }

        val approved = Elm327ProtocolEngine(FakeChannel(listOf("44\r>")))
        assertEquals("04", approved.executeConfirmedClearCodes().command)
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

    @Test fun verifiesAdapterOnlyAfterValidVehiclePidResponse() {
        val channel = FakeChannel(listOf(
            "ELM327 v1.5\r>",
            "OK\r>",
            "OK\r>",
            "OK\r>",
            "OK\r>",
            "OK\r>",
            "41 00 BE 3E B8 13\r>"
        ))
        val engine = Elm327ProtocolEngine(channel)

        val reply = engine.verifyAdapter()

        assertEquals("0100", reply.command)
        assertEquals(
            listOf("ATZ\r", "ATE0\r", "ATL0\r", "ATS0\r", "ATH0\r", "ATSP0\r", "0100\r"),
            channel.writes
        )
        assertTrue(reply.lines.any { it.replace(" ", "").startsWith("4100") })
        assertEquals("0", engine.verifiedProtocol)
    }

    @Test fun rejectsAdapterVerificationWhenVehicleDoesNotReturnSupportedPidBitmap() {
        val chunks = mutableListOf(
            "ELM327 v1.5\r>",
            "OK\r>", "OK\r>", "OK\r>", "OK\r>", "OK\r>",
            "NO DATA\r>"
        )
        repeat(7) {
            chunks += "OK\r>"
            chunks += "NO DATA\r>"
        }
        val channel = FakeChannel(chunks)
        val engine = Elm327ProtocolEngine(channel)

        try {
            engine.verifyAdapter()
            fail("A Bluetooth connection without a valid ECU PID response must not become ready")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("تعذر اكتشاف بروتوكول"))
        }
        assertEquals("0100\r", channel.writes.last())
    }

    @Test fun rejectsMalformedPidBitmapDuringAdapterVerification() {
        val chunks = mutableListOf(
            "ELM327 v1.5\r>",
            "OK\r>", "OK\r>", "OK\r>", "OK\r>", "OK\r>",
            "41 00 12 34\r>"
        )
        repeat(7) {
            chunks += "OK\r>"
            chunks += "NO DATA\r>"
        }
        val engine = Elm327ProtocolEngine(FakeChannel(chunks))

        try {
            engine.verifyAdapter()
            fail("A truncated PID bitmap must not mark the diagnostic session ready")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("تعذر اكتشاف بروتوكول"))
        }
    }


    @Test fun fallsBackFromAutomaticToCommonCanProtocolWhenPidDiscoveryFails() {
        val channel = FakeChannel(listOf(
            "ELM327 v1.5\r>",
            "OK\r>", "OK\r>", "OK\r>", "OK\r>", "OK\r>",
            "NO DATA\r>",
            "OK\r>", "41 00 BE 3E B8 13\r>"
        ))
        val engine = Elm327ProtocolEngine(channel)

        val reply = engine.verifyAdapter()

        assertEquals("0100", reply.command)
        assertEquals("6", engine.verifiedProtocol)
        assertEquals("ATSP0\r", channel.writes[5])
        assertEquals("0100\r", channel.writes[6])
        assertEquals("ATSP6\r", channel.writes[7])
        assertEquals("0100\r", channel.writes[8])
    }

    @Test fun keepsAutomaticProtocolWhenItReturnsValidPidBitmap() {
        val channel = FakeChannel(listOf(
            "ELM327 v1.5\r>",
            "OK\r>", "OK\r>", "OK\r>", "OK\r>", "OK\r>",
            "41 00 BE 3E B8 13\r>"
        ))
        val engine = Elm327ProtocolEngine(channel)

        engine.verifyAdapter()

        assertEquals("0", engine.verifiedProtocol)
        assertEquals(7, channel.writes.size)
    }

    @Test fun leavesProtocolUnverifiedWhenEveryCandidateFails() {
        val chunks = mutableListOf(
            "ELM327 v1.5\r>",
            "OK\r>", "OK\r>", "OK\r>", "OK\r>", "OK\r>"
        )
        repeat(8) {
            chunks += "OK\r>"
            chunks += "NO DATA\r>"
        }
        val engine = Elm327ProtocolEngine(FakeChannel(chunks))

        try {
            engine.verifyAdapter()
            fail("No protocol should be marked verified without a valid PID bitmap")
        } catch (_: IOException) { }

        assertNull(engine.verifiedProtocol)
    }

}
