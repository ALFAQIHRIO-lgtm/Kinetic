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

    @Test fun toleratesUnsupportedOptionalAdapterFormattingCommand() {
        val channel = FakeChannel(listOf(
            "ELM327 v1.5\\r>",
            "OK\\r>",
            "?\\r>",
            "OK\\r>",
            "OK\\r>",
            "OK\\r>",
            "41 00 BE 3E B8 13\\r>"
        ))
        val engine = Elm327ProtocolEngine(channel)

        val reply = engine.verifyAdapter()

        assertEquals("0100", reply.command)
        assertEquals(
            listOf("ATZ\\r", "ATE0\\r", "ATL0\\r", "ATS0\\r", "ATH0\\r", "ATSP0\\r", "0100\\r"),
            channel.writes
        )
        assertEquals("0", engine.verifiedProtocol)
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


    @Test
    fun concurrentCommandsAreSerializedWithoutMixingResponses() {
        val firstReadEntered = java.util.concurrent.CountDownLatch(1)
        val releaseFirstRead = java.util.concurrent.CountDownLatch(1)
        val secondStarted = java.util.concurrent.CountDownLatch(1)
        val secondThread = java.util.concurrent.atomic.AtomicReference<Thread?>()
        val readCount = java.util.concurrent.atomic.AtomicInteger()
        val writes = java.util.Collections.synchronizedList(mutableListOf<String>())
        val channel = object : Elm327Channel {
            override fun write(bytes: ByteArray) {
                writes.add(String(bytes, Charsets.US_ASCII))
            }

            override fun readAvailable(timeoutMs: Long): ByteArray {
                return when (readCount.incrementAndGet()) {
                    1 -> {
                        firstReadEntered.countDown()
                        if (!releaseFirstRead.await(2, java.util.concurrent.TimeUnit.SECONDS)) {
                            throw IOException("Timed out waiting to release first response")
                        }
                        "41 0C 1A F8\r>".toByteArray(Charsets.US_ASCII)
                    }
                    2 -> "41 0D 2A\r>".toByteArray(Charsets.US_ASCII)
                    else -> ByteArray(0)
                }
            }

            override fun close() = Unit
        }
        val engine = Elm327ProtocolEngine(channel)
        val executor = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val first = executor.submit<Elm327Reply> { engine.execute("010C") }
            assertTrue(firstReadEntered.await(2, java.util.concurrent.TimeUnit.SECONDS))

            val second = executor.submit<Elm327Reply> {
                secondThread.set(Thread.currentThread())
                secondStarted.countDown()
                engine.execute("010D")
            }
            assertTrue(secondStarted.await(2, java.util.concurrent.TimeUnit.SECONDS))
            val blockedDeadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2)
            while (secondThread.get()?.state != Thread.State.BLOCKED &&
                System.nanoTime() < blockedDeadline
            ) {
                Thread.yield()
            }
            assertEquals("Second command must be blocked on the engine monitor", Thread.State.BLOCKED, secondThread.get()?.state)

            // While the first response is outstanding, the second command must not
            // reach the transport or consume bytes belonging to the first response.
            assertEquals(listOf("010C\r"), synchronized(writes) { writes.toList() })

            releaseFirstRead.countDown()
            assertEquals("41 0C 1A F8", first.get(2, java.util.concurrent.TimeUnit.SECONDS).lines.single())
            assertEquals("41 0D 2A", second.get(2, java.util.concurrent.TimeUnit.SECONDS).lines.single())
            assertEquals(listOf("010C\r", "010D\r"), synchronized(writes) { writes.toList() })
        } finally {
            releaseFirstRead.countDown()
            executor.shutdownNow()
            engine.close()
        }
    }

    @Test fun acceptsSuccessfulBusInitialisation() {
        val engine = Elm327ProtocolEngine(FakeChannel(listOf("BUS INIT: ...OK\r41 0C 1A F8\r>")))
        assertEquals("010C", engine.execute("010C").command)
    }

    @Test(expected = IOException::class) fun rejectsFailedBusInitialisation() {
        Elm327ProtocolEngine(FakeChannel(listOf("BUS INIT: ...ERROR\r>"))).execute("010C")
    }

    @Test fun noDataOnDtcReadsIsNotASessionError() {
        listOf("03", "07", "0A").forEach { command ->
            val engine = Elm327ProtocolEngine(FakeChannel(listOf("NO DATA\r>")))
            assertEquals(listOf("NO DATA"), engine.execute(command).lines)
        }
    }

    @Test fun doesNotSendNextCommandUntilLateReplyPromptArrives() {
        val queue = ConcurrentLinkedQueue<ByteArray>()
        val writes = mutableListOf<String>()
        val channel = object : Elm327Channel {
            override fun write(bytes: ByteArray) {
                val command = String(bytes, Charsets.US_ASCII)
                writes.add(command)
                if (command == "010D\r") queue.add("41 0D 2A\r>".toByteArray(Charsets.US_ASCII))
            }
            override fun readAvailable(timeoutMs: Long): ByteArray = queue.poll() ?: ByteArray(0)
            override fun close() = Unit
        }
        val engine = Elm327ProtocolEngine(channel, responseTimeoutMs = 250)
        try { engine.execute("010C"); fail("Expected timeout") } catch (_: IOException) { }
        try {
            engine.execute("010D")
            fail("A new command must not be sent before the previous prompt arrives")
        } catch (_: IOException) { }
        assertEquals(listOf("010C\r"), writes)

        queue.add("41 0C 1A F8\r>".toByteArray(Charsets.US_ASCII))
        assertEquals(listOf("41 0D 2A"), engine.execute("010D").lines)
        assertEquals(listOf("010C\r", "010D\r"), writes)
    }

    @Test fun stopsProtocolFallbackWhenCandidateResponseLosesPromptSynchronization() {
        val channel = FakeChannel(listOf(
            "ELM327 v1.5\r>",
            "OK\r>", "OK\r>", "OK\r>", "OK\r>", "OK\r>",
        ))
        val engine = Elm327ProtocolEngine(channel, responseTimeoutMs = 250)

        try {
            engine.verifyAdapter()
            fail("A timed-out PID response must abort protocol fallback")
        } catch (error: IOException) {
            assertTrue(error.message!!.contains("أعد الاتصال"))
        }

        assertEquals(
            listOf("ATZ\r", "ATE0\r", "ATL0\r", "ATS0\r", "ATH0\r", "ATSP0\r", "0100\r"),
            channel.writes
        )
        assertNull(engine.verifiedProtocol)
    }

    @Test fun missingPromptDuringResynchronizationRequiresReconnect() {
        val channel = FakeChannel(emptyList())
        val engine = Elm327ProtocolEngine(channel, responseTimeoutMs = 250)
        try { engine.execute("010C"); fail("Expected first command to time out") } catch (_: IOException) { }
        try {
            engine.execute("010D")
            fail("A missing previous prompt must require reconnect")
        } catch (error: IOException) { assertTrue(error.message!!.contains("أعد الاتصال")) }
        assertEquals(listOf("010C\r"), channel.writes)
    }

    @Test fun lateReplyIsNotReadAsTheNextAnswer() {
        val queue = java.util.ArrayDeque<String>()
        val channel = object : Elm327Channel {
            var writes = 0
            override fun write(bytes: ByteArray) {
                if (++writes == 2) queue.add("41 0D 2A\r>")
            }
            override fun readAvailable(timeoutMs: Long): ByteArray =
                queue.poll()?.toByteArray(Charsets.US_ASCII) ?: ByteArray(0)
            override fun close() = Unit
        }
        val engine = Elm327ProtocolEngine(channel, responseTimeoutMs = 250)
        try { engine.execute("010C"); fail("Expected timeout") } catch (_: IOException) { }
        queue.add("41 0C 1A F8\r>")
        assertEquals(listOf("41 0D 2A"), engine.execute("010D").lines)
    }
    @Test
    fun oversizedResponseMarksStreamDesynchronizedAndBlocksFollowingCommand() {
        val channel = FakeChannel(listOf("X".repeat(8_193)))
        val engine = Elm327ProtocolEngine(channel)

        try {
            engine.execute("010C")
            fail("Oversized response must be rejected")
        } catch (error: StreamDesynchronizedException) {
            assertTrue(error.message!!.contains("أعد الاتصال"))
        }

        try {
            engine.execute("010D")
            fail("A desynchronized stream must not accept another command")
        } catch (_: StreamDesynchronizedException) { }

        assertEquals(listOf("010C\\r"), channel.writes)
    }

}
