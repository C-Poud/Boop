package com.noop.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockTest {
    @Test fun locksOnlyWhenEnabledAndAwayLongEnough() {
        val t0 = 1_000_000L
        assertTrue(AppLock.shouldLock(true, t0, t0 + 60_000, 60))
        assertFalse(AppLock.shouldLock(true, t0, t0 + 59_000, 60))
        assertFalse(AppLock.shouldLock(false, t0, t0 + 600_000, 60))
        assertFalse(AppLock.shouldLock(true, 0L, t0, 5)) // never went to the background
        assertTrue(AppLock.shouldLock(true, t0, t0 + 5_000, 5))
    }


    @Test fun onlyAWearerCancelSkipsThePinFallback() {
        assertTrue(AppLock.isUserCancel(10))
        assertTrue(AppLock.isUserCancel(13))
        assertFalse(AppLock.isUserCancel(1)) // hardware unavailable -> PIN screen
        assertFalse(AppLock.isUserCancel(11)) // no biometrics enrolled -> PIN screen
        assertFalse(AppLock.isUserCancel(5)) // cancelled by the system -> PIN screen
    }
}
