package com.opensourcebhaiya.otpsync.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

    @Test
    fun semanticVersionComparisonHandlesMultiDigitAndPreRelease() {
        assertTrue(UpdateChecker.compareSemanticVersions("1.0.10", "1.0.2") > 0)
        assertTrue(UpdateChecker.compareSemanticVersions("1.1", "1.0.9") > 0)
        assertTrue(UpdateChecker.compareSemanticVersions("v2.0.0", "1.9.99") > 0)
        assertTrue(UpdateChecker.compareSemanticVersions("1.0.0", "1.0.1") < 0)
        assertEquals(0, UpdateChecker.compareSemanticVersions("v1.0.1+build5", "1.0.1"))
        assertTrue(UpdateChecker.compareSemanticVersions("1.0.1", "1.0.1-beta.2") > 0)
        assertTrue(UpdateChecker.compareSemanticVersions("1.0.1-rc.2", "1.0.1-beta.10") > 0)
    }

    @Test
    fun neverPromptsDowngradeWhenCurrentIsAheadOfRemote() {
        assertFalse(UpdateChecker.isRemoteStrictlyNewer("1.0.0", 4, "1.0.1", 5))
        assertFalse(UpdateChecker.isRemoteStrictlyNewer("1.0.1", 5, "1.0.1", 5))
        assertTrue(UpdateChecker.isRemoteStrictlyNewer("1.0.1", 5, "1.0.1", 4))
        assertTrue(UpdateChecker.isRemoteStrictlyNewer("1.0.2", 6, "1.0.1", 5))
    }

    @Test
    fun directApkChannelPromptsAndRoutesToVercelApk() {
        val json = """
            {
              "version": "1.0.2",
              "versionCode": 6,
              "playVersion": "1.0.0",
              "playVersionCode": 4,
              "apkUrl": "https://cfdwwcky9ol3hjoe.public.blob.vercel-storage.com/OTPSync.apk",
              "playUrl": "https://play.google.com/store/apps/details?id=com.opensourcebhaiya.otpsync",
              "releaseNotes": "Bug fixes"
            }
        """.trimIndent()

        val prompt = UpdateChecker.evaluateUpdateJson(
            rawJson = json,
            channel = UpdateChannel.DIRECT_APK,
            currentVersionName = "1.0.1",
            currentVersionCode = 5
        )
        assertNotNull(prompt)
        assertEquals(UpdateChannel.DIRECT_APK, prompt!!.channel)
        assertEquals("1.0.2", prompt.versionName)
        assertEquals("https://cfdwwcky9ol3hjoe.public.blob.vercel-storage.com/OTPSync.apk", prompt.primaryUri)
        assertFalse(prompt.isMandatory)
    }

    @Test
    fun playStoreChannelIgnoresDirectVersionUntilPlayVersionIsBumped() {
        val json = """
            {
              "version": "1.0.1",
              "versionCode": 5,
              "playVersion": "1.0.0",
              "playVersionCode": 4,
              "apkUrl": "https://cfdwwcky9ol3hjoe.public.blob.vercel-storage.com/OTPSync.apk"
            }
        """.trimIndent()

        // Play user already on 1.0.0 should NOT see prompt until playVersion moves to 1.0.1
        val suppressed = UpdateChecker.evaluateUpdateJson(
            rawJson = json,
            channel = UpdateChannel.PLAY_STORE,
            currentVersionName = "1.0.0",
            currentVersionCode = 4
        )
        assertNull(suppressed)

        val livePlayJson = json.replace("\"playVersion\": \"1.0.0\"", "\"playVersion\": \"1.0.1\"")
            .replace("\"playVersionCode\": 4", "\"playVersionCode\": 5")
        val prompt = UpdateChecker.evaluateUpdateJson(
            rawJson = livePlayJson,
            channel = UpdateChannel.PLAY_STORE,
            currentVersionName = "1.0.0",
            currentVersionCode = 4
        )
        assertNotNull(prompt)
        assertEquals(UpdateChannel.PLAY_STORE, prompt!!.channel)
        assertEquals("market://details?id=com.opensourcebhaiya.otpsync", prompt.primaryUri)
        assertEquals("https://play.google.com/store/apps/details?id=com.opensourcebhaiya.otpsync", prompt.fallbackUri)
    }

    @Test
    fun laterCooldownAndMandatoryMinVersionWorkCorrectly() {
        val json = """
            {
              "version": "1.0.2",
              "versionCode": 6,
              "minSupportedVersionCode": 5,
              "apkUrl": "https://cfdwwcky9ol3hjoe.public.blob.vercel-storage.com/OTPSync.apk"
            }
        """.trimIndent()
        val now = 1_798_600_000_000L

        // Within 24h cooldown -> suppressed for v1.0.1 (code 5)
        val cooledDown = UpdateChecker.evaluateUpdateJson(
            rawJson = json,
            channel = UpdateChannel.DIRECT_APK,
            currentVersionName = "1.0.1",
            currentVersionCode = 5,
            dismissedVersion = "1.0.2",
            dismissedAtMs = now - 3_600_000L,
            nowMs = now
        )
        assertNull(cooledDown)

        // Below minSupportedVersionCode (code 4 < 5) -> mandatory update bypasses cooldown
        val mandatory = UpdateChecker.evaluateUpdateJson(
            rawJson = json,
            channel = UpdateChannel.DIRECT_APK,
            currentVersionName = "1.0.0",
            currentVersionCode = 4,
            dismissedVersion = "1.0.2",
            dismissedAtMs = now - 3_600_000L,
            nowMs = now
        )
        assertNotNull(mandatory)
        assertTrue(mandatory!!.isMandatory)
    }

    @Test
    fun unsafeHostsRejectedPerChannel() {
        assertFalse(UpdateChecker.isSafeUpdateUri("https://evil.example.com/OTPSync.apk", UpdateChannel.DIRECT_APK))
        assertFalse(UpdateChecker.isSafeUpdateUri("http://github.com/OpenSouceBhaiya/OtpSync", UpdateChannel.DIRECT_APK))
        assertFalse(UpdateChecker.isSafeUpdateUri("https://cfdwwcky9ol3hjoe.public.blob.vercel-storage.com/OTPSync.apk", UpdateChannel.PLAY_STORE))
        assertTrue(UpdateChecker.isSafeUpdateUri("market://details?id=com.opensourcebhaiya.otpsync", UpdateChannel.PLAY_STORE))
    }
}
