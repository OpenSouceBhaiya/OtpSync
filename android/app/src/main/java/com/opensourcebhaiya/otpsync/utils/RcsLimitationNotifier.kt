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
        "Android privacy hid one of your codes",
        "Quick tip: One OTP preview was hidden",
        "%s kept a verification code private",
        "Missed an OTP from a major service?",
        "Why this OTP stayed hidden",
        "System privacy blocked one code",
        "%s hid a sensitive code preview",
        "Heads-up: RCS/Android hid a code",
        "One code couldn't be read automatically",
        "Optional 30-sec tip for hidden OTPs"
    )

    private val CAUSES = listOf(
        "Most OTPs sync fine, but %s hid this alert as private under Android security rules.",
        "For extra security, Android or RCS chats hid this verification preview in %s.",
        "This wasn't an OTP Sync issue — %s locked the code preview for your privacy.",
        "Some big services (like Google or Microsoft) send RCS codes that Android keeps private in %s.",
        "Your phone protected a sensitive %s message so companion apps couldn't read the code.",
        "Around 85%+ of OTPs sync normally, while this %s message was hidden by Android privacy.",
        "Android hid the code inside this %s alert to protect sensitive verification messages.",
        "This verification message in %s stayed private on your phone before OTP Sync could read it."
    )

    private val DIRECT_SMS_CTAS = listOf(
        "Tap for an easy 3-step tip if you want every code to sync.",
        "Everything else stays fine — tap here to see our quick RCS tip.",
        "Tap to view the simple 30-second fix inside OTP Sync Settings.",
        "Want 100% auto-read? Tap to see the optional RCS chats tip.",
        "Tap here to open Settings and review the quick SMS fallback tip."
    )

    private val PLAY_STORE_CTAS = listOf(
        "Tap for a quick tip on unmasking future codes in Settings.",
        "Everything else stays fine — tap here for the 30-second Android tip.",
        "Tap to open Settings and view the easy privacy workaround.",
        "Want fewer missed codes? Tap to see the Enhanced notifications tip.",
        "Tap here for quick steps so Android stops hiding code previews."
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
