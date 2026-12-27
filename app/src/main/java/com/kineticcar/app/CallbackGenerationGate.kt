package com.kineticcar.app

/**
 * Thread-safe generation token for invalidating queued callbacks from older attempts.
 * Callers should preserve a consistent lock order when combining this gate with other locks.
 */
class CallbackGenerationGate {
    private var generation: Long = 0L

    @Synchronized
    fun advance(): Long {
        generation += 1L
        return generation
    }

    @Synchronized
    fun isCurrent(token: Long): Boolean = token == generation

    /** Runs the callback atomically only while its generation is current. */
    @Synchronized
    fun runIfCurrent(token: Long, callback: () -> Unit): Boolean {
        if (token != generation) return false
        callback()
        return true
    }
}
