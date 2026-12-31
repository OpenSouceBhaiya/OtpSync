package com.opensourcebhaiya.otpsync.service

import android.app.job.JobParameters
import android.app.job.JobService
import com.opensourcebhaiya.otpsync.utils.OfflineOtpSyncManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Automatically flushes queued offline OTPs the moment validated internet returns,
 * as long as each OTP's own expiry timer is still active.
 */
class OfflineOtpRetryJobService : JobService() {
    private val jobScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override fun onStartJob(params: JobParameters?): Boolean {
        val ctx = applicationContext ?: this
        jobScope.launch {
            try {
                OfflineOtpSyncManager.flushPendingOtps(ctx)
            } catch (_: Throwable) {
            } finally {
                try { jobFinished(params, false) } catch (_: Exception) {}
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = true
}
