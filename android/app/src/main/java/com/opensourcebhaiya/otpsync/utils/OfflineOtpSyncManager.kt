package com.opensourcebhaiya.otpsync.utils

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.opensourcebhaiya.otpsync.OtpSyncApplication
import com.opensourcebhaiya.otpsync.data.AppDatabase
import com.opensourcebhaiya.otpsync.data.FirebaseManager
import com.opensourcebhaiya.otpsync.data.SettingsManager
import com.opensourcebhaiya.otpsync.service.OfflineOtpRetryJobService
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToLong

data class PendingOfflineOtp(
    val otpId: String,
    val code: String,
    val sender: String,
    val receivedAtMs: Long,
    val expiresAtMs: Long,
    val messageBody: String,
    val channelLabel: String?,
    val burstChannels: String?
)

/**
 * Queues OTPs captured while the phone has no validated internet and automatically
 * delivers them to the active PC when connectivity returns — strictly respecting the
 * OTP's own expiry timer (e.g. if valid for 10m and internet returns at 5m, delivers
 * immediately with a delay notice; if expired before internet returns, marks as skipped).
 */
object OfflineOtpSyncManager {

    const val STATUS_OFFLINE_PENDING = "__OFFLINE_PENDING__"
    const val STATUS_OFFLINE_SKIPPED = "__OFFLINE_SKIPPED__"
    const val EXPIRY_SAFETY_BUFFER_MS = 10_000L
    const val DELAY_REPORT_THRESHOLD_MS = 15_000L
    private const val JOB_ID_OFFLINE_RETRY = 7422

    private val flushMutex = Mutex()

    fun hasValidatedInternet(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } catch (_: Exception) {
            false
        }
    }

    fun isStillValidForDelivery(expiresAtMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        return expiresAtMs > nowMs + EXPIRY_SAFETY_BUFFER_MS
    }

    fun formatDelayDuration(delayMs: Long): String {
        if (delayMs < 1_000L) return "1s"
        val totalSecs = (delayMs / 1000.0).roundToLong()
        if (totalSecs < 60L) return "${totalSecs}s"
        val mins = totalSecs / 60L
        val remSecs = totalSecs % 60L
        return if (remSecs >= 15L && mins < 3L) "${mins}m ${remSecs}s" else "${mins} min"
    }

    fun enqueue(context: Context, settingsManager: SettingsManager, item: PendingOfflineOtp) {
        val list = loadQueue(settingsManager).toMutableList()
        list.removeAll { it.otpId == item.otpId || (it.code == item.code && it.receivedAtMs == item.receivedAtMs) }
        list.add(item)
        while (list.size > 12) {
            list.removeAt(0)
        }
        saveQueue(settingsManager, list)
        scheduleRetryOnNetwork(context)
        FileLogger.log(
            context,
            "[OFFLINE_QUEUE] Queued OTP (${item.code.length} chars) waiting for internet; expiresAt=${item.expiresAtMs}"
        )
    }

    fun scheduleRetryOnNetwork(context: Context) {
        val appContext = context.applicationContext ?: context
        try {
            val scheduler = appContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            val component = ComponentName(appContext, OfflineOtpRetryJobService::class.java)
            val jobInfo = JobInfo.Builder(JOB_ID_OFFLINE_RETRY, component)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setMinimumLatency(500L)
                .build()
            scheduler.schedule(jobInfo)
        } catch (_: Exception) {}
    }

    fun cancelRetries(context: Context) {
        val appContext = context.applicationContext ?: context
        try {
            val scheduler = appContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
            scheduler?.cancel(JOB_ID_OFFLINE_RETRY)
        } catch (_: Exception) {}
    }

    suspend fun flushPendingOtps(
        context: Context,
        settingsManager: SettingsManager = SettingsManager(context.applicationContext ?: context),
        firebaseManager: FirebaseManager = (context.applicationContext as? OtpSyncApplication)?.sharedFirebaseManager
            ?: FirebaseManager()
    ): Int = flushMutex.withLock {
        val appContext = context.applicationContext ?: context
        val queue = loadQueue(settingsManager)
        if (queue.isEmpty()) {
            cancelRetries(appContext)
            return@withLock 0
        }

        if (!settingsManager.hasSeenOnboarding() || !settingsManager.isSyncEnabled()) {
            return@withLock 0
        }

        val now = System.currentTimeMillis()
        val db = AppDatabase.getDatabase(appContext)
        val remaining = mutableListOf<PendingOfflineOtp>()
        var deliveredCount = 0

        val internetAvailable = hasValidatedInternet(appContext)
        val keys = settingsManager.getAllLinkedDeviceKeys()
        if (keys.isNotEmpty()) {
            firebaseManager.syncLiveDeviceListeners(keys)
        }

        for (item in queue) {
            if (!isStillValidForDelivery(item.expiresAtMs, now)) {
                markRoomStatus(db, item.otpId, STATUS_OFFLINE_SKIPPED)
                FileLogger.log(appContext, "[OFFLINE_QUEUE] Skipped expired offline OTP (${item.code.length} chars)")
                continue
            }

            if (!internetAvailable) {
                remaining.add(item)
                continue
            }

            if (keys.isEmpty()) {
                markRoomStatus(db, item.otpId, null)
                continue
            }

            val delayMs = (System.currentTimeMillis() - item.receivedAtMs).coerceAtLeast(0L)
            val sentUuids = try {
                firebaseManager.broadcastOtp(
                    otpCode = item.code,
                    sender = item.sender,
                    activeDeviceKeys = keys,
                    expiresAt = item.expiresAtMs,
                    isPhoneInteractive = false,
                    messageBody = item.messageBody,
                    burstChannels = item.burstChannels,
                    channelLabel = item.channelLabel,
                    offlineDelayMs = delayMs
                )
            } catch (_: Exception) {
                emptyList()
            }

            if (sentUuids.isNotEmpty()) {
                deliveredCount++
                val currentTime = SimpleDateFormat("MMM dd, hh:mm a", Locale.getDefault()).format(Date())
                for (deviceId in sentUuids) {
                    settingsManager.updateLinkedDeviceLastOtpTime(deviceId, currentTime)
                }
                val deviceNames = sentUuids.map { settingsManager.getLinkedDeviceName(it) }.distinct().joinToString(", ")
                val finalStatus = if (delayMs >= DELAY_REPORT_THRESHOLD_MS) {
                    "$deviceNames · Delayed ${formatDelayDuration(delayMs)} (Offline)"
                } else {
                    deviceNames
                }
                markRoomStatus(db, item.otpId, finalStatus)
                FileLogger.log(
                    appContext,
                    "[OFFLINE_QUEUE] Delivered queued OTP to $deviceNames after ${delayMs / 1000}s offline delay"
                )
            } else if (!hasValidatedInternet(appContext)) {
                // Connection dropped again mid-flush; keep queued while still valid
                remaining.add(item)
            } else {
                // Internet is back, but target PC was offline/locked/not active
                markRoomStatus(db, item.otpId, STATUS_OFFLINE_SKIPPED)
            }
        }

        saveQueue(settingsManager, remaining)
        if (remaining.isNotEmpty()) {
            scheduleRetryOnNetwork(appContext)
        } else {
            cancelRetries(appContext)
        }
        deliveredCount
    }

    private suspend fun markRoomStatus(db: AppDatabase, otpId: String, status: String?) {
        try {
            AppDatabase.insertMutex.withLock {
                val existing = db.otpDao().getOtpById(otpId)
                if (existing != null) {
                    db.otpDao().updateOtp(existing.copy(sentToDevices = status))
                }
            }
        } catch (_: Exception) {}
    }

    private fun loadQueue(settingsManager: SettingsManager): List<PendingOfflineOtp> {
        val raw = settingsManager.getOfflineOtpQueueJson()
        if (raw.isBlank()) return emptyList()
        val result = mutableListOf<PendingOfflineOtp>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val otpId = obj.optString("otpId", "")
                val code = obj.optString("code", "")
                val sender = obj.optString("sender", "")
                val receivedAtMs = obj.optLong("receivedAtMs", 0L)
                val expiresAtMs = obj.optLong("expiresAtMs", 0L)
                if (otpId.isNotBlank() && code.isNotBlank() && expiresAtMs > 0L) {
                    result.add(
                        PendingOfflineOtp(
                            otpId = otpId,
                            code = code,
                            sender = sender,
                            receivedAtMs = receivedAtMs,
                            expiresAtMs = expiresAtMs,
                            messageBody = obj.optString("messageBody", ""),
                            channelLabel = obj.optString("channelLabel", "").ifBlank { null },
                            burstChannels = obj.optString("burstChannels", "").ifBlank { null }
                        )
                    )
                }
            }
        } catch (_: Exception) {}
        return result
    }

    private fun saveQueue(settingsManager: SettingsManager, items: List<PendingOfflineOtp>) {
        if (items.isEmpty()) {
            settingsManager.setOfflineOtpQueueJson("")
            return
        }
        val arr = JSONArray()
        for (item in items) {
            arr.put(
                JSONObject().apply {
                    put("otpId", item.otpId)
                    put("code", item.code)
                    put("sender", item.sender)
                    put("receivedAtMs", item.receivedAtMs)
                    put("expiresAtMs", item.expiresAtMs)
                    put("messageBody", item.messageBody)
                    if (!item.channelLabel.isNullOrBlank()) put("channelLabel", item.channelLabel)
                    if (!item.burstChannels.isNullOrBlank()) put("burstChannels", item.burstChannels)
                }
            )
        }
        settingsManager.setOfflineOtpQueueJson(arr.toString())
    }
}
