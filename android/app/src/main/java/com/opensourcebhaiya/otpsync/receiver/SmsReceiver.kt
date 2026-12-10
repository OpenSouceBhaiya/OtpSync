package com.opensourcebhaiya.otpsync.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log
import com.opensourcebhaiya.otpsync.data.AppDatabase
import com.opensourcebhaiya.otpsync.data.FirebaseManager
import com.opensourcebhaiya.otpsync.data.OtpEntity
import com.opensourcebhaiya.otpsync.data.OtpExtractor
import com.opensourcebhaiya.otpsync.data.SettingsManager
import com.opensourcebhaiya.otpsync.utils.FileLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.util.UUID

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) {
            FileLogger.log(context, "[SMS_RECEIVER] Intent returned empty or null SMS message bundle.")
            return
        }

        // Group messages by sender in case of multi-part SMS
        val senderToMessage = mutableMapOf<String, StringBuilder>()
        for (sms in messages) {
            val sender = sms.displayOriginatingAddress ?: sms.originatingAddress ?: "Unknown"
            val body = sms.displayMessageBody ?: sms.messageBody ?: continue
            senderToMessage.getOrPut(sender) { StringBuilder() }.append(body)
        }
        if (senderToMessage.isEmpty()) return

        // Hand off ALL Keystore/SettingsManager/extraction/DB/network work off the Main Thread immediately
        // so Android's 10-second BroadcastReceiver ANR limit is never threatened on cold start.
        val appContext = context.applicationContext ?: context
        val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        val wakeLock = try {
            powerManager?.newWakeLock(
                android.os.PowerManager.PARTIAL_WAKE_LOCK,
                "OtpSync:SmsReceiver"
            )?.apply {
                setReferenceCounted(false)
                acquire(15_000L)
            }
        } catch (_: Exception) { null }

        val pendingResult = goAsync()
        val scope = CoroutineScope(Dispatchers.Default)

        scope.launch {
            try {
                kotlinx.coroutines.withTimeoutOrNull(8_500L) {
                    val settingsManager = SettingsManager(appContext)
                    val syncEnabled = settingsManager.isSyncEnabled()
                    FileLogger.log(appContext, "[SMS_RECEIVER] SMS broadcast received. isSyncEnabled=$syncEnabled")

                    if (!syncEnabled) {
                        FileLogger.log(appContext, "[SMS_RECEIVER] Sync engine is disabled in settings. Skipping SMS extraction.")
                        return@withTimeoutOrNull
                    }

                    for ((sender, bodyBuilder) in senderToMessage) {
                    val fullText = bodyBuilder.toString()
                    val safeSender = FileLogger.maskSender(sender)
                    FileLogger.log(appContext, "[SMS_RECEIVED] Sender: $safeSender, Length: ${fullText.length}")

                    val extractedOtp = try {
                        OtpExtractor.extractOtp(
                            context = appContext,
                            subject = sender,
                            bodyText = fullText,
                            bodyHtml = null,
                            receivedTimeMs = System.currentTimeMillis()
                        )
                    } catch (t: Throwable) {
                        FileLogger.logError(appContext, "[SMS_ERROR] Error extracting OTP from SMS: ${t.message}", t)
                        Log.e("SmsReceiver", "Error extracting OTP from SMS", t)
                        null
                    }

                    if (extractedOtp == null) {
                        FileLogger.log(appContext, "[SMS_FAIL] No OTP recognized in SMS from $safeSender (length: ${fullText.length})")
                        continue
                    }

                    val otpCode = extractedOtp.code
                    FileLogger.log(appContext, "[SMS_SUCCESS] Extracted OTP (Length: ${otpCode.length}) from $safeSender")
                    Log.d("SmsReceiver", "Found OTP of length ${otpCode.length} from $safeSender")

                    val status = com.opensourcebhaiya.otpsync.utils.OtpCache.recordSmsArrival(otpCode, sender)
                    if (status == com.opensourcebhaiya.otpsync.utils.OtpArrivalStatus.SAME_SMS_DUPLICATE) {
                        FileLogger.log(appContext, "SMS duplicate burst for [hidden] suppressed.")
                        continue
                    }
                    val isDualArrival = (status == com.opensourcebhaiya.otpsync.utils.OtpArrivalStatus.SIMULTANEOUS_BURST)
                    if (isDualArrival) {
                        FileLogger.log(appContext, "Dual arrival OTP [hidden] already captured. Merging SMS channel into database.")
                        val allSources = com.opensourcebhaiya.otpsync.utils.OtpCache.getSourcesForCode(otpCode)
                        val channelText = if (allSources.size > 1) allSources.joinToString(" + ") else "SMS"
                        com.opensourcebhaiya.otpsync.utils.ToastManager.show(appContext, "Same OTP also arrived on $channelText", android.widget.Toast.LENGTH_SHORT)
                    }
                    val isResentDuplicate = (status == com.opensourcebhaiya.otpsync.utils.OtpArrivalStatus.RESENT_SAME_CODE)
                    if (isResentDuplicate) {
                        FileLogger.log(appContext, "Re-sent identical SMS OTP [hidden] from $safeSender detected. Re-copying and broadcasting.")
                        Log.d("SmsReceiver", "Re-sent identical SMS OTP [hidden] from $safeSender detected.")
                    }

                    // 1. INSTANT Clipboard Copy (ONLY for fresh OTP or genuine resend, NEVER on simultaneous dual arrival!)
                    if (!isDualArrival && settingsManager.isClipboardCopyEnabled()) {
                        com.opensourcebhaiya.otpsync.utils.ToastManager.deliverOtpToClipboard(
                            appContext,
                            otpCode,
                            isResentDuplicate,
                            sender
                        )
                    }

                    val nowMs = System.currentTimeMillis()
                    val defaultExpiry = nowMs + 10 * 60 * 1000L
                    val validExpiry = extractedOtp.expiresAt?.takeIf { it > nowMs + 30_000L } ?: defaultExpiry

                    try {
                        // Broadcast to PC immediately in parallel with local SQLCipher Room write
                        val firebaseManager = (appContext.applicationContext as? com.opensourcebhaiya.otpsync.OtpSyncApplication)?.sharedFirebaseManager
                            ?: FirebaseManager()
                        val allKeys = settingsManager.getAllLinkedDeviceKeys()
                        val isInteractive = com.opensourcebhaiya.otpsync.utils.DeviceUtils.isPhoneCurrentlyInUse(appContext)
                        val broadcastDeferred = kotlinx.coroutines.coroutineScope {
                            async {
                                if (allKeys.isEmpty()) emptyList()
                                else firebaseManager.broadcastOtp(
                                    otpCode = otpCode,
                                    sender = sender,
                                    activeDeviceKeys = allKeys,
                                    expiresAt = validExpiry,
                                    isPhoneInteractive = isInteractive,
                                    messageBody = fullText
                                )
                            }
                        }

                        val db = AppDatabase.getDatabase(appContext)

                        // Local Room Database Insertion & Channel Merge
                        AppDatabase.insertMutex.withLock {
                            val existing = db.otpDao().getOtpByCodeRecent(otpCode, System.currentTimeMillis() - 10 * 60 * 1000L)
                            if (existing == null || isResentDuplicate) {
                                db.otpDao().insertOtp(OtpEntity(
                                    id = UUID.randomUUID().toString(),
                                    code = otpCode,
                                    sender = sender,
                                    subject = sender,
                                    account = if (isResentDuplicate) "SMS (Re-sent)" else "SMS",
                                    receivedAt = System.currentTimeMillis(),
                                    expiresAt = validExpiry,
                                    sourcePackage = "sms",
                                    sentToDevices = null
                                ))
                            } else {
                                val existingParts = existing.account.split(" + ").map { it.trim() }.toMutableList()
                                if ("SMS" !in existingParts) {
                                    existingParts.add("SMS")
                                }
                                val mergedAccount = existingParts.distinct().joinToString(" + ")
                                val updated = existing.copy(
                                    account = mergedAccount,
                                    receivedAt = System.currentTimeMillis()
                                )
                                db.otpDao().updateOtp(updated)
                            }
                        }

                        val sentDeviceUuids = try {
                            broadcastDeferred.await()
                        } catch (e: Exception) {
                            Log.e("SmsReceiver", "Firebase broadcast failed", e)
                            emptyList()
                        }

                        val sentDeviceNames = if (sentDeviceUuids.isNotEmpty()) {
                            val currentTime = java.text.SimpleDateFormat("MMM dd, hh:mm a", java.util.Locale.getDefault()).format(java.util.Date())
                            for (deviceId in sentDeviceUuids) {
                                settingsManager.updateLinkedDeviceLastOtpTime(deviceId, currentTime)
                            }
                            sentDeviceUuids.map { settingsManager.getLinkedDeviceName(it) }.distinct()
                        } else {
                            emptyList()
                        }
                        val sentToDevicesString = if (sentDeviceNames.isNotEmpty()) {
                            sentDeviceNames.joinToString(", ")
                        } else {
                            null
                        }

                        if (sentToDevicesString != null) {
                            AppDatabase.insertMutex.withLock {
                                val current = db.otpDao().getOtpByCodeRecent(otpCode, System.currentTimeMillis() - 10 * 60 * 1000L)
                                if (current != null) {
                                    db.otpDao().updateOtp(current.copy(sentToDevices = sentToDevicesString))
                                }
                            }
                        }
                    } catch (e: Exception) {
                        Log.e("SmsReceiver", "Error saving SMS OTP", e)
                        FileLogger.logError(appContext, "SmsReceiver", "Error saving SMS OTP", e)
                    }
                }
                }
            } finally {
                try {
                    if (wakeLock?.isHeld == true) {
                        wakeLock.release()
                    }
                } catch (_: Exception) {}
                pendingResult.finish()
            }
        }
    }
}
