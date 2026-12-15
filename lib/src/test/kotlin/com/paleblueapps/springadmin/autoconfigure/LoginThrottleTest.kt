package com.paleblueapps.springadmin.autoconfigure

import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LoginThrottleTest {
    private var now = Instant.parse("2026-01-01T00:00:00Z")
    private val throttle = LoginThrottle(maxFailures = 3, lockout = Duration.ofMinutes(15)) { now }

    @Test
    fun `locks a client after too many failures, until the lockout passes`() {
        repeat(2) { throttle.recordFailure("1.1.1.1") }
        assertFalse(throttle.isLocked("1.1.1.1"))

        throttle.recordFailure("1.1.1.1")
        assertTrue(throttle.isLocked("1.1.1.1"))
        assertFalse(throttle.isLocked("2.2.2.2"))

        now += Duration.ofMinutes(15)
        assertFalse(throttle.isLocked("1.1.1.1"))
        // Starts counting again from one
        throttle.recordFailure("1.1.1.1")
        assertFalse(throttle.isLocked("1.1.1.1"))
    }

    @Test
    fun `a successful login clears the failures`() {
        repeat(2) { throttle.recordFailure("1.1.1.1") }
        throttle.reset("1.1.1.1")
        throttle.recordFailure("1.1.1.1")
        assertFalse(throttle.isLocked("1.1.1.1"))
    }
}
