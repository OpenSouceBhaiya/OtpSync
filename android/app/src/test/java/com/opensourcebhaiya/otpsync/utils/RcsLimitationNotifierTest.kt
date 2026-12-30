package com.opensourcebhaiya.otpsync.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RcsLimitationNotifierTest {

    @Test
    fun generatesAtLeast400DistinctNonSpamCombinationsForDirectSms() {
        val total = RcsLimitationNotifier.TOTAL_COMBINATIONS
        assertTrue("Expected at least 100 combinations, got $total", total >= 400)

        val uniqueMessages = HashSet<Pair<String, String>>(total)
        for (i in 0 until total) {
            val content = RcsLimitationNotifier.buildNotificationVariant(
                seedIndex = i,
                sourceAppName = "Google Messages",
                supportsDirectSms = true
            )
            assertFalse("Unreplaced placeholder in title: ${content.title}", content.title.contains("%s"))
            assertFalse("Unreplaced placeholder in body: ${content.body}", content.body.contains("%s"))
            assertTrue("Title must not be blank", content.title.isNotBlank())
            assertTrue("Body must be descriptive (>= 50 chars)", content.body.length >= 50)
            uniqueMessages.add(content.title to content.body)
        }
        assertEquals("Every combination should be unique", total, uniqueMessages.size)
    }

    @Test
    fun generatesDistinctPlayStoreCombinationsWithEnhancedNotifGuidance() {
        val total = RcsLimitationNotifier.TOTAL_COMBINATIONS
        val uniqueMessages = HashSet<Pair<String, String>>(total)
        for (i in 0 until total) {
            val content = RcsLimitationNotifier.buildNotificationVariant(
                seedIndex = i,
                sourceAppName = "Messages",
                supportsDirectSms = false
            )
            assertFalse(content.title.contains("%s"))
            assertFalse(content.body.contains("%s"))
            uniqueMessages.add(content.title to content.body)
        }
        assertEquals(total, uniqueMessages.size)
    }

    @Test
    fun detectsRedactedNotificationStringsAccurately() {
        assertTrue(RcsLimitationNotifier.isRedactedNotificationText("Sensitive notification content hidden"))
        assertTrue(RcsLimitationNotifier.isRedactedNotificationText("  sensitive content hidden  "))
        assertTrue(RcsLimitationNotifier.isRedactedNotificationText("Alert: Notification content hidden"))
        assertFalse(RcsLimitationNotifier.isRedactedNotificationText("Your OTP code is 482910"))
        assertFalse(RcsLimitationNotifier.isRedactedNotificationText(null))
        assertFalse(RcsLimitationNotifier.isRedactedNotificationText("   "))
    }
}
