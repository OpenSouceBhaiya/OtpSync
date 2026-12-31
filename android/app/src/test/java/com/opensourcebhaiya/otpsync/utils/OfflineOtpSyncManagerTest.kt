package com.opensourcebhaiya.otpsync.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineOtpSyncManagerTest {

    @Test
    fun timerCheckAllowsDeliveryAfter5MinutesWhenOtpValidFor10Minutes() {
        val capturedAt = 1_700_000_000_000L
        val valid10MinExpiry = capturedAt + 10L * 60_000L
        val internetReturnedAt5Min = capturedAt + 5L * 60_000L

        assertTrue(
            "OTP valid for 10m should still deliver when internet returns at 5m",
            OfflineOtpSyncManager.isStillValidForDelivery(valid10MinExpiry, internetReturnedAt5Min)
        )
    }

    @Test
    fun timerCheckSkipsOtpOnceExpiredOrUnderBuffer() {
        val capturedAt = 1_700_000_000_000L
        val valid10MinExpiry = capturedAt + 10L * 60_000L

        assertFalse(
            "OTP should be skipped within 10s of expiry",
            OfflineOtpSyncManager.isStillValidForDelivery(valid10MinExpiry, valid10MinExpiry - 5_000L)
        )
        assertFalse(
            "Expired OTP must never be sent late",
            OfflineOtpSyncManager.isStillValidForDelivery(valid10MinExpiry, valid10MinExpiry + 60_000L)
        )
    }

    @Test
    fun formatsDelayDurationClearlyForUsers() {
        assertEquals("45s", OfflineOtpSyncManager.formatDelayDuration(45_000L))
        assertEquals("1m 30s", OfflineOtpSyncManager.formatDelayDuration(90_000L))
        assertEquals("5 min", OfflineOtpSyncManager.formatDelayDuration(5L * 60_000L))
        assertEquals("8 min", OfflineOtpSyncManager.formatDelayDuration(8L * 60_000L))
    }
}
