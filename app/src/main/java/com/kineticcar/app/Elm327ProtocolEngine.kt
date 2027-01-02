package com.kineticcar.app

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * ELM327 protocol layer, deliberately independent from Classic RFCOMM or BLE GATT.
 * Implementations must return available bytes within the supplied timeout.
 */
interface Elm327Channel : Closeable {
    @Throws(IOException::class) fun write(bytes: ByteArray)
    @Throws(IOException::class) fun readAvailable(timeoutMs: Long): ByteArray
    /** Drops buffered bytes that belong to an earlier command. */
    fun discardPending() {}
}

data class Elm327Reply(val command: String, val raw: String, val lines: List<String>)

/** The ELM byte stream cannot safely accept another command until a fresh session is established. */
class StreamDesynchronizedException(message: String, cause: Throwable? = null) : IOException(message, cause)
class Elm327CommandRejectedException(message: String) : IOException(message)

class Elm327ProtocolEngine(
    private val channel: Elm327Channel,
    private val responseTimeoutMs: Long = DEFAULT_RESPONSE_TIMEOUT_MS
) : Closeable {
    private val commandLock = Any()
    private var staleResponsePossible = false

    /** Selected ELM protocol after a valid ECU PID response; null until verified. */
    @Volatile var verifiedProtocol: String? = null
        private set

    init {
        require(responseTimeoutMs in 250L..30_000L) { "Response timeout is out of range" }
    }

    /** Runs one command at a time; ELM responses are never read concurrently. */
    @Throws(IOException::class)
    fun execute(command: String): Elm327Reply = synchronized(commandLock) {
        executeValidated(command, allowClearCodes = false)
    }

    /** Only callable by the Android bridge after its native confirmation dialog. */
    @Throws(IOException::class)
    fun executeConfirmedClearCodes(): Elm327Reply = synchronized(commandLock) {
        executeValidated("04", allowClearCodes = true)
    }

    private fun executeValidated(
        command: String,
        allowClearCodes: Boolean,
        timeoutMs: Long = responseTimeoutMs
    ): Elm327Reply {
        val normalized = validateCommand(command, allowClearCodes)
        if (staleResponsePossible) resynchronize()
        channel.write((normalized + "\r").toByteArray(Charsets.US_ASCII))
        require(timeoutMs in 250L..30_000L) { "Response timeout is out of range" }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        val response = StringBuilder()
        var promptSeen = false

        while (!promptSeen) {
            val remainingNanos = deadline - System.nanoTime()
            if (remainingNanos <= 0L) {
                staleResponsePossible = true
                throw IOException("انتهت مهلة استجابة قارئ OBD2.")
            }
            val waitMs = (TimeUnit.NANOSECONDS.toMillis(remainingNanos)).coerceAtLeast(1L)
            val chunk = channel.readAvailable(waitMs)
            if (chunk.isEmpty()) continue
            val part = String(chunk, Charsets.US_ASCII)
            val promptIndex = part.indexOf('>')
            if (promptIndex >= 0) {
                response.append(part.substring(0, promptIndex))
                promptSeen = true
            } else {
                response.append(part)
            }
            if (response.length > MAX_RESPONSE_CHARS) {
                staleResponsePossible = true
                throw StreamDesynchronizedException("استجابة قارئ OBD2 تجاوزت الحد المسموح؛ أعد الاتصال بالقارئ.")
            }
        }

        val raw = response.toString().replace("\u0000", "").trim()
        val lines = raw.split(Regex("[\\r\\n]+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals(normalized, ignoreCase = true) }
        // For DTC reads, NO DATA means "no answer", not a broken session.
        if (normalized in DTC_MODES && lines.any { it.equals("NO DATA", ignoreCase = true) }) {
            return Elm327Reply(normalized, raw, lines)
        }
        if (lines.any { it.equals("?", ignoreCase = true) }) {
            throw Elm327CommandRejectedException("قارئ OBD2 لم يقبل الأمر: ${lines.joinToString(" ")}")
        }
        if (lines.any {
                it.equals("NO DATA", ignoreCase = true) ||
                    it.contains("UNABLE TO CONNECT", true) ||
                    it.contains("CAN ERROR", true) ||
                    (it.contains("BUS INIT", true) && it.contains("ERROR", true)) ||
                    it.contains("BUS ERROR", true) ||
                    it.contains("DATA ERROR", true) ||
                    it.contains("BUFFER FULL", true) ||
                    it.equals("STOPPED", ignoreCase = true)
            }) {
            throw IOException("قارئ OBD2 لم يقبل الأمر أو تعذر عليه تنفيذ الاتصال: ${lines.joinToString(" ")}")
        }
        return Elm327Reply(normalized, raw, lines)
    }

    /** After a timeout, consume the late reply up to its prompt before sending again. */
    private fun resynchronize() {
        repeat(16) {
            val chunk = channel.readAvailable(1_000L)
            if (chunk.contains('>'.code.toByte())) {
                channel.discardPending()
                staleResponsePossible = false
                return
            }
        }
        // Without the previous prompt, never send another command: a delayed
        // response could otherwise be mistaken for the next command's reply.
        throw StreamDesynchronizedException("لم تصل نهاية الاستجابة السابقة؛ افصل قارئ OBD2 وأعد الاتصال.")
    }

    /**
     * Initializes the adapter and discovers a working vehicle protocol.
     *
     * Automatic protocol selection remains first. If ATSP0 cannot obtain a valid
     * Mode 01 PID bitmap, try a bounded set of common CAN and ISO/KWP protocols.
     * The candidate sequence is deliberately finite and uses a shorter response
     * deadline so a failed automatic search does not stall the UI session.
     */
    @Throws(IOException::class)
    fun verifyAdapter(): Elm327Reply = synchronized(commandLock) {
        verifiedProtocol = null
        execute("ATZ")
        try {
            Thread.sleep(350L)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Adapter reset wait was interrupted", interrupted)
        }
        listOf("ATE0", "ATL0", "ATS0", "ATH0").forEach { command ->
            try {
                execute(command)
            } catch (_: Elm327CommandRejectedException) {
                // Some compatible adapters do not implement every optional formatting command.
            }
        }

        var lastFailure: IOException? = null
        for (protocol in PROTOCOL_CANDIDATES) {
            try {
                execute("ATSP$protocol")
                val supported = executeValidated(
                    "0100",
                    allowClearCodes = false,
                    timeoutMs = when (protocol) {
                        "0" -> maxOf(responseTimeoutMs, AUTO_SEARCH_TIMEOUT_MS)
                        "3", "4", "5" -> SLOW_INIT_TIMEOUT_MS
                        else -> FALLBACK_RESPONSE_TIMEOUT_MS
                    }
                )
                if (hasValidSupportedPidBitmap(supported)) {
                    verifiedProtocol = protocol
                    return@synchronized supported
                }
                lastFailure = IOException("لم يتم التحقق من استجابة OBD-II صحيحة من المركبة.")
            } catch (error: IOException) {
                lastFailure = error
                // A timeout or missing prompt means the byte stream is no longer
                // synchronized. Trying another protocol would issue commands into
                // an ambiguous response stream; require a fresh transport instead.
                if (staleResponsePossible) {
                    throw StreamDesynchronizedException(
                        "لم تصل نهاية الاستجابة السابقة؛ افصل قارئ OBD2 وأعد الاتصال.",
                        error
                    )
                }
            }
        }
        throw IOException(
            "تعذر اكتشاف بروتوكول OBD-II صالح بعد تجربة الاختيار التلقائي والبروتوكولات الشائعة.",
            lastFailure
        )
    }

    private fun hasValidSupportedPidBitmap(reply: Elm327Reply): Boolean {
        val normalized = reply.lines.joinToString(" ").replace(" ", "").uppercase()
        return Regex("4100[0-9A-F]{8}").containsMatchIn(normalized) &&
            !normalized.contains("NODATA") &&
            !normalized.contains("UNABLETOCONNECT") &&
            normalized != "?"
    }

    private fun validateCommand(command: String, allowClearCodes: Boolean): String {
        val value = command.trim().uppercase()
        require(value.isNotEmpty() && value.length <= MAX_COMMAND_LENGTH) { "Invalid ELM327 command length" }
        val adapterCommand = value.matches(Regex("AT(?:Z|WS|E[01]|L[01]|S[01]|H[01]|SP[0-9A]|DP|DPN|RV|IGN|CAF[01]|CFC[01])"))
        val readOnlyObdCommand = value.matches(Regex("(?:01[0-9A-F]{2}|02[0-9A-F]{4}|03|07|09[0-9A-F]{2}|0A)"))
        val confirmedClearCommand = allowClearCodes && value == "04"
        require(adapterCommand || readOnlyObdCommand || confirmedClearCommand) {
            "ELM327 command is not in the read-only allowlist or lacks native clear confirmation"
        }
        return value
    }

    override fun close() = channel.close()

    companion object {
        const val DEFAULT_RESPONSE_TIMEOUT_MS = 5_000L
        const val MAX_COMMAND_LENGTH = 8
        const val MAX_RESPONSE_CHARS = 8_192
        const val FALLBACK_RESPONSE_TIMEOUT_MS = 2_000L
        const val AUTO_SEARCH_TIMEOUT_MS = 10_000L
        const val SLOW_INIT_TIMEOUT_MS = 6_000L
        private val DTC_MODES = setOf("03", "07", "0A")
        // 0=automatic; 6-9=CAN; 3-5=ISO/KWP variants.
        val PROTOCOL_CANDIDATES = listOf("0", "6", "7", "8", "9", "3", "4", "5")
    }
}
