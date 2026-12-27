package com.kineticcar.app

/** Thread-safe generation token for invalidating queued callbacks from older attempts. */
class CallbackGenerationGate {
    private var generation: Long = 0L
    @Synchronized fun advance(): Long { generation += 1L; return generation }
    @Synchronized fun isCurrent(token: Long): Boolean = token == generation
}
