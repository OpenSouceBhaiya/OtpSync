package com.opensourcebhaiya.otpsync.utils

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.opensourcebhaiya.otpsync.BuildConfig
import com.opensourcebhaiya.otpsync.MainActivity
import com.opensourcebhaiya.otpsync.R
import java.security.SecureRandom

data class RcsNotificationContent(
    val title: String,
    val body: String,
    val comboIndex: Int
)

/**
 * Generates diverse, non-spammy notifications when Android 15+ / RCS privacy shields
 * redact incoming verification notifications ("Sensitive notification content hidden"),
 * and deep-links straight to the Known OS Limitation card inside Settings.
 */
object RcsLimitationNotifier {

    private const val CHANNEL_ID = "rcs_os_limitation_alerts"
    private const val NOTIFICATION_ID = 4150
    private const val PREFS_NAME = "otp_sync_prefs"
    private const val KEY_LAST_SENT_MS = "rcs_limitation_last_notif_ms"
    private const val KEY_LAST_COMBO_INDEX = "rcs_limitation_last_combo_idx"

    private const val PROD_COOLDOWN_MS = 4L * 60L * 60L * 1000L // 4 hours on GitHub / Play Store
    private const val DEV_COOLDOWN_MS = 15_000L // 15 seconds on Developer APK for rapid testing

    private val REDACTED_PHRASES = listOf(
        "sensitive notification content hidden",
        "sensitive content hidden",
        "notification content hidden",
        "hidden to protect sensitive"
    )

    private val TITLES = listOf(
        "RCS / Android 15+ hid an OTP",
        "OTP masked by Android privacy shield",
        "%s code was hidden by OS",
        "Action tip: Masked OTP detected",
        "Android hid a sensitive verification code",
        "Why an OTP couldn't be read",
        "%s OTP protection blocked sync",
        "Tap to fix hidden RCS OTPs",
        "RCS privacy filter concealed a code",
        "OS blocked preview for an OTP alert"
    )

    private val CAUSES = listOf(
        "Android 15+ marked this %s alert as sensitive and masked its text before OTP Sync could read it.",
        "A message in %s arrived via RCS/protected alert and its OTP content was hidden by Android.",
        "%s replaced the incoming message preview with \"Sensitive notification content hidden\".",
        "Because RCS skips standard carrier SMS, Android's privacy filter hid the incoming code.",
        "Your system's sensitive-notification shield concealed an incoming %s verification message.",
        "OTP Sync spotted a masked %s alert that bypassed direct SMS auto-read.",
        "Android redacted the text inside this %s notification for third-party listeners.",
        "This %s alert arrived masked or over RCS, preventing instant OTP capture."
    )

    private val DIRECT_SMS_CTAS = listOf(
        "Tap to view the 30-second RCS chats workaround in Settings.",
        "Open Settings to toggle off RCS chats for instant SMS sync.",
        "Tap here for 3 quick steps to restore direct SMS auto-read.",
        "See the Known OS Limitation guide in Settings to fix this permanently.",
        "Tap to switch back to standard SMS OTPs for 100% instant sync."
    )

    private val PLAY_STORE_CTAS = listOf(
        "Tap to see how disabling Enhanced notifications unmasks OTPs.",
        "Open Settings for the 30-second Android 15+ notification workaround.",
        "Tap here to view the Known OS Limitation steps in Settings.",
        "Open Settings to learn how to unmask future verification alerts.",
        "Tap for quick Android notification & RCS troubleshooting steps."
    )

    val TOTAL_COMBINATIONS: Int
        get() = TITLES.size * CAUSES.size * DIRECT_SMS_CTAS.size // 10 * 8 * 5 = 400

    private val rng = SecureRandom()

    fun isRedactedNotificationText(rawText: String?): Boolean {
        if (rawText.isNullOrBlank()) return false
        val lower = rawText.lowercase()
        return REDACTED_PHRASES.any { lower.contains(it) }
    }

    fun buildNotificationVariant(
        seedIndex: Int,
        sourceAppName: String,
        supportsDirectSms: Boolean
    ): RcsNotificationContent {
        val safeApp = sourceAppName.trim().ifEmpty { "Google Messages" }.take(32)
        val ctas = if (supportsDirectSms) DIRECT_SMS_CTAS else PLAY_STORE_CTAS
        val total = TITLES.size * CAUSES.size * ctas.size
        val normalized = ((seedIndex % total) + total) % total

        val ctaIdx = normalized % ctas.size
        val rem = normalized / ctas.size
        val causeIdx = rem % CAUSES.size
        val titleIdx = (rem / CAUSES.size) % TITLES.size

        val rawTitle = TITLES[titleIdx]
        val title = if (rawTitle.contains("%s")) rawTitle.replace("%s", safeApp) else rawTitle

        val rawCause = CAUSES[causeIdx]
        val cause = if (rawCause.contains("%s")) rawCause.replace("%s", safeApp) else rawCause

        val cta = ctas[ctaIdx]
        return RcsNotificationContent(
            title = title,
            body = "$cause $cta",
            comboIndex = normalized
        )
    }

    fun maybeNotifyRedactedOtp(
        context: Context,
        sourcePackage: String,
        sourceAppName: String,
        ignoreCooldown: Boolean = false
    ): Boolean {
        val appContext = context.applicationContext ?: context
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                FileLogger.log(appContext, "[RCS_ALERT] Skipped push notification: POST_NOTIFICATIONS not granted.")
                return false
            }
        }

        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val cooldownMs = if (BuildConfig.SHOW_DIAGNOSTICS) DEV_COOLDOWN_MS else PROD_COOLDOWN_MS
        val lastSent = prefs.getLong(KEY_LAST_SENT_MS, 0L)
        if (!ignoreCooldown && lastSent > 0L && (now - lastSent) < cooldownMs) {
            FileLogger.log(appContext, "[RCS_ALERT] Cooldown active (${(now - lastSent) / 1000}s elapsed); skipped duplicate push.")
            return false
        }

        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "RCS & OS Limitation Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Alerts when Android 15+ or RCS hides an incoming OTP notification"
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }

        val lastIdx = prefs.getInt(KEY_LAST_COMBO_INDEX, -1)
        val total = TOTAL_COMBINATIONS
        var nextIdx = rng.nextInt(total)
        if (total > 1 && nextIdx == lastIdx) {
            nextIdx = (nextIdx + 1 + rng.nextInt(total - 1)) % total
        }

        val displayApp = when {
            sourceAppName.equals("SMS", ignoreCase = true) || sourcePackage.contains("apps.messaging", ignoreCase = true) -> "Google Messages"
            sourceAppName.isNotBlank() -> sourceAppName
            else -> "Messaging App"
        }

        val variant = buildNotificationVariant(
            seedIndex = nextIdx,
            sourceAppName = displayApp,
            supportsDirectSms = BuildConfig.SUPPORTS_DIRECT_SMS
        )

        val deepLinkIntent = Intent(appContext, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("gmailotpsyncer://rcs_limitation")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            NOTIFICATION_ID,
            deepLinkIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_otp)
            .setContentTitle(variant.title)
            .setContentText(variant.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(variant.body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        manager.notify(NOTIFICATION_ID, notif)
        prefs.edit()
            .putLong(KEY_LAST_SENT_MS, now)
            .putInt(KEY_LAST_COMBO_INDEX, variant.comboIndex)
            .apply()

        FileLogger.log(
            appContext,
            "[RCS_ALERT] Sent masked-OTP guidance push (#${variant.comboIndex}/$total, pkg=$sourcePackage, devMode=${BuildConfig.SHOW_DIAGNOSTICS})"
        )
        return true
    }
}
