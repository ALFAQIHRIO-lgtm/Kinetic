package com.kineticcar.app

import java.util.concurrent.atomic.AtomicLong

/**
 * Invalidates asynchronous connection/protocol work when a newer attempt starts
 * or the current session is disconnected.
 */
class DiagnosticAttemptGate {
    private val generation = AtomicLong(0)

    fun begin(): Long = generation.incrementAndGet()

    fun invalidate(): Long = generation.incrementAndGet()

    fun currentToken(): Long = generation.get()

    fun isCurrent(token: Long): Boolean = generation.get() == token
}
