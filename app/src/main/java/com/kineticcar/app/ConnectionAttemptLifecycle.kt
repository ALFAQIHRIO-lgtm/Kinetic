package com.kineticcar.app

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single-winner lifecycle shared by the worker and timeout path of one connection attempt.
 * Exactly one terminal path may claim completion.
 */
internal class ConnectionAttemptLifecycle {
    private val completed = AtomicBoolean(false)

    fun tryComplete(): Boolean = completed.compareAndSet(false, true)

    fun isCompleted(): Boolean = completed.get()
}
