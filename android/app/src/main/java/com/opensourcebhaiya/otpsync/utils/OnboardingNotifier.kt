package com.opensourcebhaiya.otpsync.utils

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.opensourcebhaiya.otpsync.BuildConfig
import com.opensourcebhaiya.otpsync.MainActivity
import com.opensourcebhaiya.otpsync.R
import com.opensourcebhaiya.otpsync.service.OnboardingReminderJobService
import java.security.SecureRandom

data class OnboardingNotificationContent(
    val title: String,
    val body: String,
    val comboIndex: Int
)

/**
 * Handles friendly, non-spam onboarding reminders for two cases:
 * 1) An OTP arrived while onboarding was not yet completed (OTP is NOT extracted/saved).
 * 2) User installed or reset the app and left setup unfinished (progressive backoff: 3h -> 1d -> 3d -> 7d -> 15d).
 */
object OnboardingNotifier {

    private const val CHANNEL_ID = "onboarding_setup_reminders"
    private const val NOTIF_ID_OTP_PAUSED = 4210
    private const val NOTIF_ID_SETUP_IDLE = 4211
    private const val JOB_ID_REMINDER = 7421

    private const val PREFS_NAME = "otp_sync_prefs"
    private const val KEY_OTP_LAST_SENT_MS = "onboard_otp_last_sent_ms"
    private const val KEY_OTP_LAST_COMBO = "onboard_otp_last_combo"
    private const val KEY_IDLE_COUNT = "onboard_idle_reminder_count"
    private const val KEY_IDLE_LAST_COMBO = "onboard_idle_last_combo"

    private const val DEV_OTP_COOLDOWN_MS = 15_000L
    private const val PROD_OTP_COOLDOWN_MS = 2L * 60L * 60L * 1000L
    private const val MAX_IDLE_REMINDERS = 6

    private val OTP_TITLES = listOf(
        "OTP arrived — finish setup to sync it",
        "New %s code spotted",
        "Complete setup to extract your OTPs",
        "Your %s OTP is waiting on setup",
        "1 quick step left to capture OTPs",
        "Finish setup so OTP Sync can help",
        "New verification code detected",
        "Quick reminder: Finish OTP Sync setup",
        "%s sent a code — setup incomplete",
        "Ready to auto-copy your %s codes?"
    )

    private val OTP_CAUSES = listOf(
        "We noticed a new %s verification message, but OTP extraction stays paused until you finish onboarding.",
        "For your privacy, OTP Sync does not read or save codes like this %s message until setup is completed.",
        "An incoming %s OTP arrived while onboarding is still unfinished, so it wasn't copied or synced.",
        "Setup isn't complete yet, so your recent %s code stayed untouched on your phone.",
        "OTP Sync spotted a verification code from %s, but auto-sync starts only after you reach the home screen.",
        "Your privacy comes first — complete onboarding before OTP Sync extracts %s codes automatically.",
        "A %s code just arrived! Finish the quick profile & language step so OTP Sync can copy future OTPs.",
        "We held back reading your %s OTP because initial app setup hasn't been finished yet."
    )

    private val OTP_CTAS = listOf(
        "Tap to complete onboarding in 30 seconds.",
        "Tap here to finish setup and enable instant OTP sync.",
        "Open OTP Sync to complete the final step right now.",
        "Tap to wrap up setup so your next code copies automatically.",
        "Finish onboarding now to link your PC and start syncing."
    )

    private val IDLE_TITLES = listOf(
        "Finish setting up OTP Sync",
        "Still typing OTPs by hand?",
        "Your PC clipboard is waiting",
        "30 seconds left to finish setup",
        "Quick setup reminder from OTP Sync",
        "Ready for instant OTP copying?",
        "Complete onboarding to start syncing",
        "One quick step to skip typing codes",
        "Pick up where you left off",
        "Make logins effortless with OTP Sync"
    )

    private val IDLE_HOOKS = listOf(
        "Finish the short onboarding flow to copy incoming codes automatically on your phone and PC.",
        "Complete your profile and setup once so bank, email, and app OTPs sync in milliseconds.",
        "You're only a couple of taps away from never manually typing a 6-digit code again.",
        "Finish onboarding inside OTP Sync to unlock encrypted phone-to-PC clipboard sync.",
        "Wrap up your quick setup whenever you're free so OTP Sync can run quietly in the background.",
        "Complete onboarding to enable instant OTP capture and link your Chrome extension.",
        "Just choose your language and tap Continue so OTP Sync is ready whenever a code arrives.",
        "Take 30 seconds to finish setup and save time on every login."
    )

    private val IDLE_CTAS = listOf(
        "Tap to continue setup.",
        "Open OTP Sync to finish in seconds.",
        "Tap here to resume onboarding.",
        "Finish now to start auto-syncing OTPs.",
        "Tap to jump straight back into setup."
    )

    val TOTAL_OTP_COMBINATIONS: Int
        get() = OTP_TITLES.size * OTP_CAUSES.size * OTP_CTAS.size // 400

    val TOTAL_IDLE_COMBINATIONS: Int
        get() = IDLE_TITLES.size * IDLE_HOOKS.size * IDLE_CTAS.size // 400

    private val rng = SecureRandom()

    fun buildOtpDuringOnboardingVariant(seedIndex: Int, sourceLabel: String): OnboardingNotificationContent {
        val safeSource = sourceLabel.trim().ifEmpty { "SMS" }.take(28)
        val total = TOTAL_OTP_COMBINATIONS
        val normalized = ((seedIndex % total) + total) % total
        val ctaIdx = normalized % OTP_CTAS.size
        val rem = normalized / OTP_CTAS.size
        val causeIdx = rem % OTP_CAUSES.size
        val titleIdx = (rem / OTP_CAUSES.size) % OTP_TITLES.size

        val title = OTP_TITLES[titleIdx].replace("%s", safeSource)
        val cause = OTP_CAUSES[causeIdx].replace("%s", safeSource)
        val cta = OTP_CTAS[ctaIdx]
        return OnboardingNotificationContent(title = title, body = "$cause $cta", comboIndex = normalized)
    }

    fun buildIdleReminderVariant(seedIndex: Int): OnboardingNotificationContent {
        val total = TOTAL_IDLE_COMBINATIONS
        val normalized = ((seedIndex % total) + total) % total
        val ctaIdx = normalized % IDLE_CTAS.size
        val rem = normalized / IDLE_CTAS.size
        val hookIdx = rem % IDLE_HOOKS.size
        val titleIdx = (rem / IDLE_HOOKS.size) % IDLE_TITLES.size

        return OnboardingNotificationContent(
            title = IDLE_TITLES[titleIdx],
            body = "${IDLE_HOOKS[hookIdx]} ${IDLE_CTAS[ctaIdx]}",
            comboIndex = normalized
        )
    }

    /**
     * Progressive anti-spam backoff delay in milliseconds:
     * 0 -> 3h, 1 -> 24h, 2 -> 72h (3d), 3 -> 7d, 4 -> 15d, 5 -> 15d, >=6 -> null (stop reminding).
     */
    fun nextReminderDelayMs(remindersAlreadySent: Int): Long? = when {
        remindersAlreadySent < 0 -> 3L * 60L * 60L * 1000L
        remindersAlreadySent == 0 -> 3L * 60L * 60L * 1000L
        remindersAlreadySent == 1 -> 24L * 60L * 60L * 1000L
        remindersAlreadySent == 2 -> 72L * 60L * 60L * 1000L
        remindersAlreadySent == 3 -> 7L * 24L * 60L * 60L * 1000L
        remindersAlreadySent < MAX_IDLE_REMINDERS -> 15L * 24L * 60L * 60L * 1000L
        else -> null
    }

    fun maybeNotifyOtpDuringOnboarding(
        context: Context,
        sourceLabel: String,
        ignoreCooldown: Boolean = false
    ): Boolean {
        val appContext = context.applicationContext ?: context
        if (!hasPostNotificationPermission(appContext)) return false

        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val cooldownMs = if (BuildConfig.SHOW_DIAGNOSTICS) DEV_OTP_COOLDOWN_MS else PROD_OTP_COOLDOWN_MS
        val lastSent = prefs.getLong(KEY_OTP_LAST_SENT_MS, 0L)
        if (!ignoreCooldown && lastSent > 0L && (now - lastSent) < cooldownMs) {
            return false
        }

        val lastIdx = prefs.getInt(KEY_OTP_LAST_COMBO, -1)
        val nextIdx = pickNonRepeatingIndex(TOTAL_OTP_COMBINATIONS, lastIdx)
        val variant = buildOtpDuringOnboardingVariant(nextIdx, sourceLabel)

        postNotification(appContext, NOTIF_ID_OTP_PAUSED, variant.title, variant.body, NotificationCompat.PRIORITY_HIGH)
        prefs.edit()
            .putLong(KEY_OTP_LAST_SENT_MS, now)
            .putInt(KEY_OTP_LAST_COMBO, variant.comboIndex)
            .apply()
        FileLogger.log(appContext, "[ONBOARD_ALERT] Notified OTP arrived pre-onboarding (#${variant.comboIndex}/$TOTAL_OTP_COMBINATIONS)")
        return true
    }

    fun sendIdleSetupReminderNow(context: Context): Boolean {
        val appContext = context.applicationContext ?: context
        if (!hasPostNotificationPermission(appContext)) return false

        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val sentCount = prefs.getInt(KEY_IDLE_COUNT, 0)
        if (sentCount >= MAX_IDLE_REMINDERS) return false

        val lastIdx = prefs.getInt(KEY_IDLE_LAST_COMBO, -1)
        val nextIdx = pickNonRepeatingIndex(TOTAL_IDLE_COMBINATIONS, lastIdx)
        val variant = buildIdleReminderVariant(nextIdx)

        postNotification(appContext, NOTIF_ID_SETUP_IDLE, variant.title, variant.body, NotificationCompat.PRIORITY_DEFAULT)
        prefs.edit()
            .putInt(KEY_IDLE_COUNT, sentCount + 1)
            .putInt(KEY_IDLE_LAST_COMBO, variant.comboIndex)
            .apply()
        FileLogger.log(appContext, "[ONBOARD_REMINDER] Sent idle onboarding reminder #${sentCount + 1} (combo=${variant.comboIndex})")
        return true
    }

    fun scheduleIdleOnboardingReminder(context: Context) {
        val appContext = context.applicationContext ?: context
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val sentCount = prefs.getInt(KEY_IDLE_COUNT, 0)
        val delayMs = nextReminderDelayMs(sentCount) ?: return

        try {
            val scheduler = appContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            val component = ComponentName(appContext, OnboardingReminderJobService::class.java)
            val jobInfo = JobInfo.Builder(JOB_ID_REMINDER, component)
                .setMinimumLatency(delayMs)
                .setOverrideDeadline(delayMs + (2L * 60L * 60L * 1000L))
                .build()
            scheduler.schedule(jobInfo)
        } catch (_: Exception) {}
    }

    fun cancelOnboardingReminders(context: Context) {
        val appContext = context.applicationContext ?: context
        try {
            val scheduler = appContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
            scheduler?.cancel(JOB_ID_REMINDER)
            val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            manager?.cancel(NOTIF_ID_OTP_PAUSED)
            manager?.cancel(NOTIF_ID_SETUP_IDLE)
            appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_IDLE_COUNT)
                .remove(KEY_OTP_LAST_SENT_MS)
                .apply()
        } catch (_: Exception) {}
    }

    private fun pickNonRepeatingIndex(total: Int, lastIdx: Int): Int {
        var next = rng.nextInt(total)
        if (total > 1 && next == lastIdx) {
            next = (next + 1 + rng.nextInt(total - 1)) % total
        }
        return next
    }

    private fun hasPostNotificationPermission(context: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    private fun postNotification(
        appContext: Context,
        notifId: Int,
        title: String,
        body: String,
        priority: Int
    ) {
        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Setup & Onboarding Reminders",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Helpful reminders to finish OTP Sync setup"
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }

        val launchIntent = Intent(appContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            notifId,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_otp)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(priority)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        manager.notify(notifId, notif)
    }
}
