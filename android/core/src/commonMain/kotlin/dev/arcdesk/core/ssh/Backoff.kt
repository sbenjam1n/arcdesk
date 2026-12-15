package dev.arcdesk.core.ssh

import kotlin.math.pow
import kotlin.random.Random

/**
 * Delays between reconnect attempts (execution plan 4.3): [initialMs], then [factor] times longer each
 * attempt up to [maxMs], each varied by up to ±[jitter] so that many clients do not retry in step.
 */
class Backoff(
    val initialMs: Long = 1_000,
    val maxMs: Long = 30_000,
    val factor: Double = 2.0,
    val jitter: Double = 0.2,
    private val random: Random = Random.Default,
) {
    init { require(initialMs > 0 && maxMs >= initialMs && factor >= 1.0 && jitter in 0.0..1.0) }

    var attempt = 0
        private set

    /** The delay before the next attempt. */
    fun next(): Long {
        val base = minOf(maxMs.toDouble(), initialMs * factor.pow(attempt))
        attempt++
        val varied = base * (1 + jitter * (2 * random.nextDouble() - 1))
        return varied.toLong().coerceIn(1, maxMs)
    }

    fun reset() { attempt = 0 }
}
