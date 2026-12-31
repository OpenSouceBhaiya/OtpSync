package com.opensourcebhaiya.otpsync.service

import android.app.job.JobParameters
import android.app.job.JobService
import com.opensourcebhaiya.otpsync.data.SettingsManager
import com.opensourcebhaiya.otpsync.utils.OnboardingNotifier

/**
 * Low-overhead system JobService that gently reminds users who installed or reset
 * OTP Sync and left onboarding unfinished, using progressive backoff (3h -> 1d -> 3d -> 7d -> 15d).
 */
class OnboardingReminderJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        val ctx = applicationContext ?: this
        try {
            val settingsManager = SettingsManager(ctx)
            if (settingsManager.hasSeenOnboarding()) {
                OnboardingNotifier.cancelOnboardingReminders(ctx)
                return false
            }
            OnboardingNotifier.sendIdleSetupReminderNow(ctx)
            OnboardingNotifier.scheduleIdleOnboardingReminder(ctx)
        } catch (_: Throwable) {}
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}
