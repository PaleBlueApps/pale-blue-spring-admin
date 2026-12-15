package com.paleblueapps.springadmin.autoconfigure

import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Counts login attempts per client. After [maxFailures] without a success, the client is locked out
 * until [lockout] has passed since its last attempt.
 *
 * Kept in memory: each instance of the app counts on its own.
 */
internal class LoginThrottle(
    private val maxFailures: Int,
    private val lockout: Duration,
    private val now: () -> Instant = Instant::now,
) {
    private class Failures(
        val count: Int,
        val last: Instant,
    )

    private val failures = ConcurrentHashMap<String, Failures>()

    fun isLocked(client: String): Boolean {
        val f = failures[client] ?: return false
        return f.count >= maxFailures && !expired(f)
    }

    /**
     * Counts an attempt before its password is checked, in one step, so parallel attempts can't all
     * slip in under the limit. False if the client is locked out. A successful login then [reset]s the count.
     */
    fun tryAcquire(client: String): Boolean {
        var allowed = false
        failures.compute(client) { _, f ->
            when {
                f == null || expired(f) -> Failures(1, now()).also { allowed = true }
                f.count < maxFailures -> Failures(f.count + 1, now()).also { allowed = true }
                else -> f
            }
        }
        // ponytail: prune-on-write caps memory under a many-IP flood; a cache with expiry if this ever shows up in a profile
        if (failures.size > MAX_CLIENTS) failures.values.removeIf(::expired)
        return allowed
    }

    fun reset(client: String) {
        failures.remove(client)
    }

    private fun expired(f: Failures) = !now().isBefore(f.last + lockout)

    private companion object {
        const val MAX_CLIENTS = 10_000
    }
}
