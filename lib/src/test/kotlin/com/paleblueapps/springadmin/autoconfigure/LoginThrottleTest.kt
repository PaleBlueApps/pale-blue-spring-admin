package com.paleblueapps.springadmin.autoconfigure

import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LoginThrottleTest {
    private var now = Instant.parse("2026-01-01T00:00:00Z")
    private val throttle = LoginThrottle(maxFailures = 3, lockout = Duration.ofMinutes(15)) { now }

    @Test
    fun `locks a client after too many attempts, until the lockout passes`() {
        repeat(2) { assertTrue(throttle.tryAcquire("1.1.1.1")) }
        assertFalse(throttle.isLocked("1.1.1.1"))

        assertTrue(throttle.tryAcquire("1.1.1.1"))
        assertTrue(throttle.isLocked("1.1.1.1"))
        assertFalse(throttle.tryAcquire("1.1.1.1"))
        assertTrue(throttle.tryAcquire("2.2.2.2"))

        now += Duration.ofMinutes(15)
        assertFalse(throttle.isLocked("1.1.1.1"))
        // Starts counting again from one
        assertTrue(throttle.tryAcquire("1.1.1.1"))
        assertFalse(throttle.isLocked("1.1.1.1"))
    }

    @Test
    fun `refused attempts don't extend the lockout`() {
        repeat(3) { throttle.tryAcquire("1.1.1.1") }
        now += Duration.ofMinutes(10)
        assertFalse(throttle.tryAcquire("1.1.1.1"))
        now += Duration.ofMinutes(5)
        assertTrue(throttle.tryAcquire("1.1.1.1"))
    }

    @Test
    fun `a successful login clears the count`() {
        repeat(2) { throttle.tryAcquire("1.1.1.1") }
        throttle.reset("1.1.1.1")
        throttle.tryAcquire("1.1.1.1")
        assertFalse(throttle.isLocked("1.1.1.1"))
    }

    @Test
    fun `parallel attempts can't get past the limit`() {
        val threads = 50
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val allowed = AtomicInteger()
        repeat(threads) {
            pool.execute {
                start.await()
                if (throttle.tryAcquire("1.1.1.1")) allowed.incrementAndGet()
            }
        }
        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS))
        assertEquals(3, allowed.get())
    }
}
