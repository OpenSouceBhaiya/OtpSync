package com.opensourcebhaiya.otpsync.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OtpCacheTest {

    @Before
    fun setUp() {
        OtpCache.clearForTesting()
    }

    @Test
    fun testFirstArrivalIsNew() {
        val status = OtpCache.checkStatus("123456", "Amazon", "SMS")
        assertEquals(OtpArrivalStatus.NEW, status)
    }

    @Test
    fun testSimultaneousBurstIsSuppressed() {
        val first = OtpCache.checkStatus("882190", "HDFC Bank", "SMS")
        assertEquals(OtpArrivalStatus.NEW, first)

        // Instant duplicate (< 2.5 seconds)
        val second = OtpCache.checkStatus("882190", "HDFC Bank", "Notification")
        assertEquals(OtpArrivalStatus.SIMULTANEOUS_BURST, second)
    }

    @Test
    fun testDifferentCodeIsNew() {
        val first = OtpCache.checkStatus("111222", "Google", "SMS")
        assertEquals(OtpArrivalStatus.NEW, first)

        val second = OtpCache.checkStatus("999888", "Google", "SMS")
        assertEquals(OtpArrivalStatus.NEW, second)
    }

    @Test
    fun testSmsResendIsDetected() {
        val first = OtpCache.recordSmsArrival("445566", "Shein")
        assertEquals(OtpArrivalStatus.NEW, first)

        // Resent SMS with same code after 6 seconds cooldown (> 5s debounce)
        val second = OtpCache.recordSmsArrival("445566", "Shein", System.currentTimeMillis() + 6_000L)
        assertEquals(OtpArrivalStatus.RESENT_SAME_CODE, second)
    }

    @Test
    fun testSmsAppNotificationSuppression() {
        val first = OtpCache.recordSmsArrival("778899", "Amazon")
        assertEquals(OtpArrivalStatus.NEW, first)

        // Google Messages notification arriving for same SMS
        val second = OtpCache.checkNotificationArrival("778899", "Amazon", "com.google.android.apps.messaging", "SMS")
        assertEquals(OtpArrivalStatus.SAME_SMS_DUPLICATE, second)
    }

    @Test
    fun testDualChannelArrival() {
        val first = OtpCache.recordSmsArrival("334455", "Flipkart")
        assertEquals(OtpArrivalStatus.NEW, first)

        // Gmail notification arriving for same OTP within 20s simultaneous window
        val second = OtpCache.checkNotificationArrival("334455", "Flipkart", "com.google.android.gm", "Gmail (test@gmail.com)")
        assertEquals(OtpArrivalStatus.SIMULTANEOUS_BURST, second)
    }

    @Test
    fun testCrossChannelResendAfterBurstWindowIsResent() {
        val t0 = 1_700_000_000_000L
        val first = OtpCache.recordSmsArrival("556677", "Flipkart", t0)
        assertEquals(OtpArrivalStatus.NEW, first)

        // Gmail notification arriving 60 seconds later for a user-requested resend must NOT be suppressed
        val second = OtpCache.checkNotificationArrival("556677", "Flipkart", "com.google.android.gm", "Gmail (test@gmail.com)", t0 + 60_000L)
        assertEquals(OtpArrivalStatus.RESENT_SAME_CODE, second)
    }

    @Test
    fun testTruecallerUpdateWithin25sSuppressedAndSmsContentDedup() {
        val t0 = 1_700_000_000_000L
        assertEquals(OtpArrivalStatus.NEW, OtpCache.recordSmsArrival("990011", "AxisBank", t0))
        OtpCache.markSmsContentHandled("AxisBank", "Your OTP is 990011", t0)
        assertTrue(OtpCache.wasSmsContentHandled("AxisBank", "Your OTP is 990011", t0 + 8_000L))

        assertEquals(
            OtpArrivalStatus.SIMULTANEOUS_BURST,
            OtpCache.checkNotificationArrival("990011", "AxisBank", "com.truecaller", "Truecaller", t0 + 500L)
        )
        // Truecaller enriching notification 8s later must NOT trigger spurious RESENT_SAME_CODE
        assertEquals(
            OtpArrivalStatus.SAME_SMS_DUPLICATE,
            OtpCache.checkNotificationArrival("990011", "AxisBank", "com.truecaller", "Truecaller", t0 + 8_500L)
        )
    }
}
