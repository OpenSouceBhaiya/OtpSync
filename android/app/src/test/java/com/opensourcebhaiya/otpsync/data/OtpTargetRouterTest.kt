package com.opensourcebhaiya.otpsync.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OtpTargetRouterTest {

    private val now = 1_700_000_000_000L

    private fun activePc(
        uuid: String = "pc-asus-12345",
        lastSeen: Long = now - 5_000L,
        lastActive: Long = now - 5_000L,
        isIdle: Boolean = false,
        systemState: String = "active",
        isFocused: Boolean = true,
        activeDomain: String = "example.com",
        activeTitle: String = "Example",
        intentActive: Boolean = false,
        intentTs: Long = 0L,
        intentHost: String = "",
        intentTabHost: String = "",
        loginActive: Boolean = false,
        loginTs: Long = 0L,
        loginHost: String = "",
        loginTabHost: String = "",
        status: String = "active"
    ) = OtpTargetRouter.DeviceSnapshotData(
        uuid = uuid,
        keyBase64 = "dGVzdGtleQ==",
        exists = true,
        status = status,
        lastSeen = lastSeen,
        lastActive = lastActive,
        isIdle = isIdle,
        systemState = systemState,
        isFocused = isFocused,
        activeDomain = activeDomain,
        activeTitle = activeTitle,
        intentActive = intentActive,
        intentTs = intentTs,
        intentHost = intentHost,
        intentTabHost = intentTabHost,
        loginActive = loginActive,
        loginTs = loginTs,
        loginHost = loginHost,
        loginTabHost = loginTabHost
    )

    @Test
    fun clockSkewAheadBy5SecondsStillRecognizesOnlineAndIntent() {
        val pc = activePc(
            lastSeen = now + 5_000L,
            lastActive = now + 4_000L,
            intentActive = true,
            intentTs = now + 4_500L,
            intentHost = "accounts.google.com"
        )
        val tokens = OtpTargetRouter.extractBrandTokens("Google", "Your Google verification code is 123456")
        val candidate = OtpTargetRouter.evaluateCandidate(pc, now, tokens)
        assertTrue(candidate.isSystemActive)
        assertTrue(candidate.hasRequestedOtp)
        val targets = OtpTargetRouter.selectTargets(listOf(candidate), now, isPhoneInteractive = true)
        assertEquals(listOf("pc-asus-12345"), targets.map { it.uuid })
    }

    @Test
    fun offlinePcNeverReceivesOtp() {
        val pc = activePc(
            lastSeen = now - 35_000L,
            intentActive = true,
            intentTs = now - 5_000L,
            intentHost = "amazon.in"
        )
        val tokens = OtpTargetRouter.extractBrandTokens("AMZNIN", "Amazon OTP 654321")
        val candidate = OtpTargetRouter.evaluateCandidate(pc, now, tokens)
        assertFalse(candidate.isSystemActive)
        assertTrue(OtpTargetRouter.selectTargets(listOf(candidate), now, isPhoneInteractive = false).isEmpty())
    }

    @Test
    fun lockedPcNeverReceivesOtp() {
        val pc = activePc(
            systemState = "locked",
            loginActive = true,
            loginTs = now - 3_000L,
            loginHost = "hdfcbank.com"
        )
        val tokens = OtpTargetRouter.extractBrandTokens("AD-HDFCBK", "OTP is 112233")
        val candidate = OtpTargetRouter.evaluateCandidate(pc, now, tokens)
        assertFalse(candidate.isSystemActive)
        assertTrue(OtpTargetRouter.selectTargets(listOf(candidate), now, isPhoneInteractive = false).isEmpty())
    }

    @Test
    fun idlePcWithoutIntentStaysBlockedZeroLeakage() {
        val distantLaptop = activePc(
            uuid = "laptop-3km-away",
            isIdle = true,
            systemState = "idle",
            lastActive = now - 300_000L,
            loginActive = true,
            loginTs = now - 300_000L,
            activeDomain = "swiggy.com"
        )
        val tokens = OtpTargetRouter.extractBrandTokens("SWGY", "Your Swiggy OTP is 445566")
        val candidate = OtpTargetRouter.evaluateCandidate(distantLaptop, now, tokens)
        assertFalse(candidate.hasRequestedOtp)
        assertTrue(OtpTargetRouter.selectTargets(listOf(candidate), now, isPhoneInteractive = true).isEmpty())
    }

    @Test
    fun explicitOtpRequestWithoutBrandMatchStillRoutesToActivePc() {
        // Real-world scenario: User is on razorpay.com and bank SMS comes from VM-HDFCBK with no "razorpay" word!
        val pc = activePc(
            activeDomain = "api.razorpay.com",
            intentActive = true,
            intentTs = now - 8_000L,
            intentHost = "acs.hdfcbank.com",
            intentTabHost = "api.razorpay.com"
        )
        val tokens = OtpTargetRouter.extractBrandTokens("VM-VERIFY", "Use 998877 as one-time verification code")
        val candidate = OtpTargetRouter.evaluateCandidate(pc, now, tokens)
        assertTrue(candidate.hasRequestedOtp)
        val selected = OtpTargetRouter.selectTargets(listOf(candidate), now, isPhoneInteractive = true)
        assertEquals(listOf("pc-asus-12345"), selected.map { it.uuid })
    }

    @Test
    fun liveRefreshedLoginAfter5MinSessionRoutesWhenUserIsAtPc() {
        // User opened laptop 10 min ago, sitting on live-refreshed login page & typing
        val pc = activePc(
            lastActive = now - 10_000L,
            loginActive = true,
            loginTs = now - 12_000L,
            loginHost = "portal.company.in"
        )
        val tokens = OtpTargetRouter.extractBrandTokens("JD-PORTAL", "Your OTP is 771122")
        val candidate = OtpTargetRouter.evaluateCandidate(pc, now, tokens)
        assertTrue(candidate.hasRequestedOtp)
        val selected = OtpTargetRouter.selectTargets(listOf(candidate), now, isPhoneInteractive = true)
        assertEquals(listOf("pc-asus-12345"), selected.map { it.uuid })
    }

    @Test
    fun foregroundBrandMatchWithHotInteractionRoutesToPc() {
        val pc = activePc(
            activeDomain = "netbanking.hdfcbank.com",
            activeTitle = "HDFC Bank NetBanking",
            isFocused = true,
            lastActive = now - 20_000L
        )
        val tokens = OtpTargetRouter.extractBrandTokens("AD-HDFCBK-S", "451290 is your HDFC OTP")
        val candidate = OtpTargetRouter.evaluateCandidate(pc, now, tokens)
        assertTrue(candidate.hasRequestedOtp)
        assertTrue(candidate.hasForegroundMatch)
        val selected = OtpTargetRouter.selectTargets(listOf(candidate), now, isPhoneInteractive = false)
        assertEquals(listOf("pc-asus-12345"), selected.map { it.uuid })
    }

    @Test
    fun bystanderPcWatchingYouTubeNeverStealsPhoneOtp() {
        val pc = activePc(
            activeDomain = "youtube.com",
            activeTitle = "Music Video",
            lastActive = now - 15_000L,
            isFocused = true
        )
        val tokens = OtpTargetRouter.extractBrandTokens("ZOMATO", "Zomato OTP 112233")
        val candidate = OtpTargetRouter.evaluateCandidate(pc, now, tokens)
        assertFalse(candidate.hasRequestedOtp)
        assertTrue(OtpTargetRouter.selectTargets(listOf(candidate), now, isPhoneInteractive = true).isEmpty())
    }

    @Test
    fun multiPcDisambiguatesToMatchingPcOnly() {
        val hp = activePc(
            uuid = "pc-hp",
            loginActive = true,
            loginTs = now - 10_000L,
            loginHost = "github.com",
            activeDomain = "github.com",
            isFocused = false
        )
        val asus = activePc(
            uuid = "pc-asus",
            intentActive = true,
            intentTs = now - 6_000L,
            intentHost = "amazon.in",
            activeDomain = "amazon.in",
            isFocused = true
        )
        val tokens = OtpTargetRouter.extractBrandTokens("AMZN", "Amazon sign-in code 839201")
        val c1 = OtpTargetRouter.evaluateCandidate(hp, now, tokens)
        val c2 = OtpTargetRouter.evaluateCandidate(asus, now, tokens)
        val selected = OtpTargetRouter.selectTargets(listOf(c1, c2), now, isPhoneInteractive = false)
        assertEquals(listOf("pc-asus"), selected.map { it.uuid })
    }

    @Test
    fun pausedOrTerminatedDeviceIsAlwaysDisqualified() {
        val pausedPc = activePc(
            status = "paused",
            intentActive = true,
            intentTs = now - 2_000L,
            intentHost = "amazon.in"
        )
        val tokens = OtpTargetRouter.extractBrandTokens("AMZN", "123456")
        val c = OtpTargetRouter.evaluateCandidate(pausedPc, now, tokens)
        assertFalse(c.isSystemActive)
        assertTrue(OtpTargetRouter.selectTargets(listOf(c), now, isPhoneInteractive = false).isEmpty())
    }

    @Test
    fun commonStopwordsNeverMatchRandomFocusedTabs() {
        val randomTabPc = activePc(
            activeDomain = "theverge.com",
            activeTitle = "Not All News Can Pay Now",
            isFocused = true,
            lastActive = now - 5_000L
        )
        val tokens = OtpTargetRouter.extractBrandTokens("VM-AXIS", "Do not share the code to pay 123456")
        val candidate = OtpTargetRouter.evaluateCandidate(randomTabPc, now, tokens)
        assertFalse(candidate.hasForegroundMatch)
        assertTrue(OtpTargetRouter.selectTargets(listOf(candidate), now, isPhoneInteractive = true).isEmpty())
    }

    @Test
    fun phoneInteractiveFallsBackToExplicitIntentOnSecondPcWhenFirstPcIsStale() {
        val staleMatchPc = activePc(
            uuid = "pc-stale",
            loginActive = true,
            loginTs = now - 70_000L,
            loginHost = "amazon.in",
            activeDomain = "amazon.in",
            lastActive = now - 75_000L,
            isFocused = false
        )
        val activeIntentPc = activePc(
            uuid = "pc-intent",
            intentActive = true,
            intentTs = now - 5_000L,
            intentHost = "accounts.google.com",
            lastActive = now - 5_000L,
            isFocused = true
        )
        val tokens = OtpTargetRouter.extractBrandTokens("AMZN", "Amazon OTP is 492018")
        val c1 = OtpTargetRouter.evaluateCandidate(staleMatchPc, now, tokens)
        val c2 = OtpTargetRouter.evaluateCandidate(activeIntentPc, now, tokens)
        val selected = OtpTargetRouter.selectTargets(listOf(c1, c2), now, isPhoneInteractive = true)
        assertEquals(listOf("pc-intent"), selected.map { it.uuid })
    }

    @Test
    fun syncDisabledFlagAlwaysDisqualifiesEvenWhenStatusActive() {
        val pausedViaSyncFlag = activePc(
            status = "active",
            intentActive = true,
            intentTs = now - 2_000L,
            intentHost = "amazon.in"
        ).copy(syncEnabled = false)
        val tokens = OtpTargetRouter.extractBrandTokens("AMZN", "123456")
        val c = OtpTargetRouter.evaluateCandidate(pausedViaSyncFlag, now, tokens)
        assertFalse(c.isSystemActive)
        assertTrue(OtpTargetRouter.selectTargets(listOf(c), now, isPhoneInteractive = false).isEmpty())
    }

    @Test
    fun offlineAt10SecondsWithinTightTtl() {
        val pc = activePc(
            lastSeen = now - 10_000L,
            intentActive = true,
            intentTs = now - 5_000L,
            intentHost = "amazon.in"
        )
        val tokens = OtpTargetRouter.extractBrandTokens("AMZN", "Amazon OTP 654321")
        val c = OtpTargetRouter.evaluateCandidate(pc, now, tokens)
        assertFalse(c.isSystemActive)
        assertTrue(OtpTargetRouter.selectTargets(listOf(c), now, isPhoneInteractive = false).isEmpty())
    }
}
