package com.opensourcebhaiya.otpsync.service

import android.app.job.JobParameters
import android.app.job.JobService
import com.opensourcebhaiya.otpsync.data.SettingsManager
import com.opensourcebhaiya.otpsync.utils.OnboardingNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Low-overhead system JobService that gently reminds users who installed or reset
 * OTP Sync and left onboarding unfinished, using progressive backoff (3h -> 1d -> 3d -> 7d -> 15d).
 */
class OnboardingReminderJobService : JobService() {
    private val jobScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override fun onStartJob(params: JobParameters?): Boolean {
        val ctx = applicationContext ?: this
        jobScope.launch {
            try {
                val settingsManager = SettingsManager(ctx)
                if (settingsManager.hasSeenOnboarding()) {
                    OnboardingNotifier.cancelOnboardingReminders(ctx)
                } else {
                    OnboardingNotifier.sendIdleSetupReminderNow(ctx)
                    OnboardingNotifier.scheduleIdleOnboardingReminder(ctx)
                }
            } catch (_: Throwable) {
            } finally {
                try { jobFinished(params, false) } catch (_: Exception) {}
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}
