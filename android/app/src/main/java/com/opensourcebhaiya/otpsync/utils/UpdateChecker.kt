package com.opensourcebhaiya.otpsync.utils

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.opensourcebhaiya.otpsync.BuildConfig
import java.net.URI

enum class UpdateChannel {
    PLAY_STORE,
    DIRECT_APK
}

data class ParsedVersion(
    val segments: List<Long>,
    val preRelease: List<String>
)

data class UpdatePromptInfo(
    val channel: UpdateChannel,
    val versionName: String,
    val versionCode: Long,
    val releaseNotes: String,
    val primaryUri: String,
    val fallbackUri: String,
    val isMandatory: Boolean
)

object UpdateChecker {

    private const val PREF_FILE = "otp_prefs"
    private const val KEY_DISMISSED_VER = "update_dismissed_version"
    private const val KEY_DISMISSED_AT_MS = "update_dismissed_at_ms"
    private const val DISMISS_COOLDOWN_MS = 24L * 60L * 60L * 1000L

    private const val PLAY_STORE_PACKAGE = "com.android.vending"
    private const val APP_PACKAGE = "com.opensourcebhaiya.otpsync"
    private const val DEFAULT_MARKET_URI = "market://details?id=$APP_PACKAGE"
    private const val DEFAULT_PLAY_WEB_URL = "https://play.google.com/store/apps/details?id=$APP_PACKAGE"

    private val ALLOWED_DIRECT_HOSTS = setOf(
        "cfdwwcky9ol3hjoe.public.blob.vercel-storage.com",
        "github.com",
        "www.opensourcebhaiya.com",
        "opensourcebhaiya.com"
    )

    private val ALLOWED_PLAY_HOSTS = setOf(
        "play.google.com"
    )

    fun parseVersion(raw: String?): ParsedVersion {
        val cleaned = (raw ?: "").trim().removePrefix("v").removePrefix("V")
            .substringBefore('+').trim()
        if (cleaned.isEmpty()) return ParsedVersion(listOf(0L), emptyList())

        val dashIdx = cleaned.indexOf('-')
        val corePart = if (dashIdx >= 0) cleaned.substring(0, dashIdx) else cleaned
        val prePart = if (dashIdx >= 0) cleaned.substring(dashIdx + 1).trim() else ""

        val segments = corePart.split('.').map { seg ->
            seg.takeWhile { it.isDigit() }.toLongOrNull() ?: 0L
        }.ifEmpty { listOf(0L) }

        val pre = if (prePart.isEmpty()) {
            emptyList()
        } else {
            prePart.split('.').filter { it.isNotEmpty() }
        }
        return ParsedVersion(segments, pre)
    }

    /**
     * Semantic version comparator returning > 0 if [remote] > [current],
     * < 0 if [remote] < [current], and 0 if equal (ignoring build metadata).
     */
    fun compareSemanticVersions(remote: String?, current: String?): Int {
        val r = parseVersion(remote)
        val c = parseVersion(current)
        val maxLen = maxOf(r.segments.size, c.segments.size)
        for (i in 0 until maxLen) {
            val rv = r.segments.getOrElse(i) { 0L }
            val cv = c.segments.getOrElse(i) { 0L }
            if (rv != cv) return rv.compareTo(cv)
        }
        // Pre-release has lower precedence than normal release (1.0.1-rc1 < 1.0.1)
        if (r.preRelease.isEmpty() && c.preRelease.isNotEmpty()) return 1
        if (r.preRelease.isNotEmpty() && c.preRelease.isEmpty()) return -1
        val maxPre = maxOf(r.preRelease.size, c.preRelease.size)
        for (i in 0 until maxPre) {
            if (i >= r.preRelease.size) return -1
            if (i >= c.preRelease.size) return 1
            val rp = r.preRelease[i]
            val cp = c.preRelease[i]
            val rNum = rp.toLongOrNull()
            val cNum = cp.toLongOrNull()
            val cmp = when {
                rNum != null && cNum != null -> rNum.compareTo(cNum)
                rNum != null -> -1 // Numeric identifiers have lower precedence than non-numeric
                cNum != null -> 1
                else -> rp.compareTo(cp, ignoreCase = true)
            }
            if (cmp != 0) return cmp
        }
        return 0
    }

    fun isRemoteStrictlyNewer(
        remoteVersionName: String?,
        remoteVersionCode: Long,
        currentVersionName: String?,
        currentVersionCode: Long
    ): Boolean {
        val rName = remoteVersionName?.trim().orEmpty()
        if (rName.isEmpty()) {
            return remoteVersionCode > 0L && currentVersionCode > 0L && remoteVersionCode > currentVersionCode
        }
        val semCmp = compareSemanticVersions(rName, currentVersionName)
        return when {
            semCmp > 0 -> true
            semCmp < 0 -> false
            remoteVersionCode > 0L && currentVersionCode > 0L -> remoteVersionCode > currentVersionCode
            else -> false
        }
    }

    fun detectUpdateChannel(context: Context): UpdateChannel {
        if (BuildConfig.FLAVOR == "playstore") {
            return UpdateChannel.PLAY_STORE
        }
        return try {
            val pm = context.packageManager
            val pkg = context.packageName
            val installer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val info = pm.getInstallSourceInfo(pkg)
                info.installingPackageName ?: info.initiatingPackageName
            } else {
                @Suppress("DEPRECATION")
                pm.getInstallerPackageName(pkg)
            }
            if (installer == PLAY_STORE_PACKAGE) UpdateChannel.PLAY_STORE else UpdateChannel.DIRECT_APK
        } catch (_: Throwable) {
            UpdateChannel.DIRECT_APK
        }
    }

    fun isSafeUpdateUri(uriStr: String, channel: UpdateChannel): Boolean {
        if (uriStr.isBlank()) return false
        return try {
            val uri = URI(uriStr.trim())
            val scheme = uri.scheme?.lowercase() ?: return false
            val host = uri.host?.lowercase() ?: return false
            when (channel) {
                UpdateChannel.PLAY_STORE -> {
                    (scheme == "market" && host == "details") ||
                        (scheme == "https" && host in ALLOWED_PLAY_HOSTS)
                }
                UpdateChannel.DIRECT_APK -> {
                    scheme == "https" && host in ALLOWED_DIRECT_HOSTS
                }
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun extractJsonString(rawJson: String, key: String): String {
        val regex = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
        val raw = regex.find(rawJson)?.groupValues?.get(1) ?: return ""
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\' && i + 1 < raw.length) {
                when (val next = raw[i + 1]) {
                    'n' -> { sb.append('\n'); i += 2 }
                    'r' -> { sb.append('\r'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    '"', '\\', '/' -> { sb.append(next); i += 2 }
                    'u' -> {
                        val hex = if (i + 5 < raw.length) raw.substring(i + 2, i + 6) else ""
                        val code = hex.toIntOrNull(16)
                        if (code != null) {
                            sb.append(code.toChar())
                            i += 6
                        } else {
                            sb.append('u')
                            i += 2
                        }
                    }
                    else -> { sb.append(next); i += 2 }
                }
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString().trim()
    }

    private fun extractJsonLong(rawJson: String, key: String, default: Long = 0L): Long {
        val regex = Regex("\"${Regex.escape(key)}\"\\s*:\\s*(-?\\d+)")
        return regex.find(rawJson)?.groupValues?.get(1)?.toLongOrNull() ?: default
    }

    private fun extractJsonBoolean(rawJson: String, key: String, default: Boolean = false): Boolean {
        val regex = Regex("\"${Regex.escape(key)}\"\\s*:\\s*(true|false)", RegexOption.IGNORE_CASE)
        return regex.find(rawJson)?.groupValues?.get(1)?.lowercase()?.toBooleanStrictOrNull() ?: default
    }

    fun evaluateUpdateJson(
        rawJson: String,
        channel: UpdateChannel,
        currentVersionName: String,
        currentVersionCode: Long,
        dismissedVersion: String? = null,
        dismissedAtMs: Long = 0L,
        nowMs: Long = System.currentTimeMillis()
    ): UpdatePromptInfo? {
        if (rawJson.isBlank() || !rawJson.trimStart().startsWith("{")) return null

        val minSupportedCode = extractJsonLong(rawJson, "minSupportedVersionCode", 0L)
        val flagForce = extractJsonBoolean(rawJson, "forceUpdate", false)
        val notes = extractJsonString(rawJson, "releaseNotes")

        return when (channel) {
            UpdateChannel.PLAY_STORE -> {
                val remoteVer = extractJsonString(rawJson, "playVersion")
                val remoteCode = extractJsonLong(rawJson, "playVersionCode", 0L)
                if (!isRemoteStrictlyNewer(remoteVer, remoteCode, currentVersionName, currentVersionCode)) {
                    return null
                }
                val mandatory = flagForce || (minSupportedCode > 0L && currentVersionCode < minSupportedCode)
                if (!mandatory && isWithinCooldown(remoteVer, dismissedVersion, dismissedAtMs, nowMs)) {
                    return null
                }
                val webFallback = extractJsonString(rawJson, "playUrl")
                    .takeIf { isSafeUpdateUri(it, UpdateChannel.PLAY_STORE) } ?: DEFAULT_PLAY_WEB_URL
                UpdatePromptInfo(
                    channel = UpdateChannel.PLAY_STORE,
                    versionName = remoteVer.ifEmpty { currentVersionName },
                    versionCode = remoteCode,
                    releaseNotes = notes,
                    primaryUri = DEFAULT_MARKET_URI,
                    fallbackUri = webFallback,
                    isMandatory = mandatory
                )
            }
            UpdateChannel.DIRECT_APK -> {
                val remoteVer = extractJsonString(rawJson, "version")
                val remoteCode = extractJsonLong(rawJson, "versionCode", 0L)
                if (!isRemoteStrictlyNewer(remoteVer, remoteCode, currentVersionName, currentVersionCode)) {
                    return null
                }
                val apkUrl = extractJsonString(rawJson, "apkUrl")
                if (!isSafeUpdateUri(apkUrl, UpdateChannel.DIRECT_APK)) {
                    return null
                }
                val mandatory = flagForce || (minSupportedCode > 0L && currentVersionCode < minSupportedCode)
                if (!mandatory && isWithinCooldown(remoteVer, dismissedVersion, dismissedAtMs, nowMs)) {
                    return null
                }
                UpdatePromptInfo(
                    channel = UpdateChannel.DIRECT_APK,
                    versionName = remoteVer,
                    versionCode = remoteCode,
                    releaseNotes = notes,
                    primaryUri = apkUrl,
                    fallbackUri = apkUrl,
                    isMandatory = mandatory
                )
            }
        }
    }

    private fun isWithinCooldown(
        remoteVersion: String,
        dismissedVersion: String?,
        dismissedAtMs: Long,
        nowMs: Long
    ): Boolean {
        if (dismissedVersion.isNullOrBlank() || dismissedAtMs <= 0L) return false
        if (compareSemanticVersions(remoteVersion, dismissedVersion) != 0) return false
        val elapsed = nowMs - dismissedAtMs
        return elapsed in 0L until DISMISS_COOLDOWN_MS
    }

    fun checkForUpdate(context: Context, rawJson: String): UpdatePromptInfo? {
        val channel = detectUpdateChannel(context)
        val pkgInfo = try {
            context.packageManager.getPackageInfo(context.packageName, 0)
        } catch (_: Throwable) {
            null
        }
        val currentName = pkgInfo?.versionName ?: BuildConfig.VERSION_NAME
        val currentCode = if (pkgInfo != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkgInfo.longVersionCode
            else @Suppress("DEPRECATION") pkgInfo.versionCode.toLong()
        } else {
            BuildConfig.VERSION_CODE.toLong()
        }
        val prefs = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
        val dismissedVer = prefs.getString(KEY_DISMISSED_VER, null)
        val dismissedAt = prefs.getLong(KEY_DISMISSED_AT_MS, 0L)
        return evaluateUpdateJson(
            rawJson = rawJson,
            channel = channel,
            currentVersionName = currentName,
            currentVersionCode = currentCode,
            dismissedVersion = dismissedVer,
            dismissedAtMs = dismissedAt
        )
    }

    fun markUpdateDismissed(context: Context, versionName: String) {
        context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DISMISSED_VER, versionName)
            .putLong(KEY_DISMISSED_AT_MS, System.currentTimeMillis())
            .apply()
    }

    fun launchUpdateTarget(context: Context, info: UpdatePromptInfo): Boolean {
        if (isSafeUpdateUri(info.primaryUri, info.channel)) {
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(info.primaryUri)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                return true
            } catch (_: Throwable) {
                // Fall through to fallback URI (e.g. Play Store app missing -> Play web URL)
            }
        }
        if (info.fallbackUri != info.primaryUri && isSafeUpdateUri(info.fallbackUri, info.channel)) {
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(info.fallbackUri)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                return true
            } catch (_: Throwable) {
                return false
            }
        }
        return false
    }
}
