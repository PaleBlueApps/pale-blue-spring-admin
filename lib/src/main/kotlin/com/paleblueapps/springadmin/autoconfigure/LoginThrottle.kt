package com.paleblueapps.springadmin.autoconfigure

import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Counts failed logins per client. After [maxFailures] in a row, the client is locked out
 * until [lockout] has passed since its last failure.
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

    fun recordFailure(client: String) {
        failures.compute(client) { _, f ->
            Failures(if (f == null || expired(f)) 1 else f.count + 1, now())
        }
        // ponytail: prune-on-write caps memory under a many-IP flood; a cache with expiry if this ever shows up in a profile
        if (failures.size > MAX_CLIENTS) failures.values.removeIf(::expired)
    }

    fun reset(client: String) {
        failures.remove(client)
    }

    private fun expired(f: Failures) = !now().isBefore(f.last + lockout)

    private companion object {
        const val MAX_CLIENTS = 10_000
    }
}
