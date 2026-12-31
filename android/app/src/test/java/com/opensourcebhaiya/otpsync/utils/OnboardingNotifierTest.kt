package com.opensourcebhaiya.otpsync.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingNotifierTest {

    @Test
    fun otpDuringOnboardingHas400UniqueCombinations() {
        val total = OnboardingNotifier.TOTAL_OTP_COMBINATIONS
        assertTrue("Expected >= 100 combinations, got $total", total >= 400)
        val seen = HashSet<Pair<String, String>>(total)
        for (i in 0 until total) {
            val msg = OnboardingNotifier.buildOtpDuringOnboardingVariant(i, "SMS")
            assertFalse(msg.title.contains("%s"))
            assertFalse(msg.body.contains("%s"))
            assertTrue(msg.title.isNotBlank())
            assertTrue(msg.body.length >= 45)
            seen.add(msg.title to msg.body)
        }
        assertEquals(total, seen.size)
    }

    @Test
    fun idleOnboardingReminderHas400UniqueCombinations() {
        val total = OnboardingNotifier.TOTAL_IDLE_COMBINATIONS
        assertTrue("Expected >= 100 combinations, got $total", total >= 400)
        val seen = HashSet<Pair<String, String>>(total)
        for (i in 0 until total) {
            val msg = OnboardingNotifier.buildIdleReminderVariant(i)
            assertFalse(msg.title.contains("%s"))
            assertFalse(msg.body.contains("%s"))
            assertTrue(msg.title.isNotBlank())
            assertTrue(msg.body.length >= 45)
            seen.add(msg.title to msg.body)
        }
        assertEquals(total, seen.size)
    }

    @Test
    fun progressiveBackoffSlowsDownAndStopsAfterCap() {
        assertEquals(3L * 3600_000L, OnboardingNotifier.nextReminderDelayMs(0))
        assertEquals(24L * 3600_000L, OnboardingNotifier.nextReminderDelayMs(1))
        assertEquals(72L * 3600_000L, OnboardingNotifier.nextReminderDelayMs(2))
        assertEquals(7L * 24L * 3600_000L, OnboardingNotifier.nextReminderDelayMs(3))
        assertEquals(15L * 24L * 3600_000L, OnboardingNotifier.nextReminderDelayMs(4))
        assertEquals(15L * 24L * 3600_000L, OnboardingNotifier.nextReminderDelayMs(5))
        assertNull(OnboardingNotifier.nextReminderDelayMs(6))
    }
}
