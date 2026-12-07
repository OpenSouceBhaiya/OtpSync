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
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.util.UUID

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

        val settingsManager = SettingsManager(context)
        FileLogger.log(context, "[SMS_RECEIVER] SMS broadcast received. isSyncEnabled=${settingsManager.isSyncEnabled()}")

        if (!settingsManager.isSyncEnabled()) {
            FileLogger.log(context, "[SMS_RECEIVER] Sync engine is disabled in settings. Skipping SMS extraction.")
            return
        }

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

        // Acquire Partial WakeLock and hand off all extraction/DB/network work off the Main Thread immediately
        // so Android's 10-second BroadcastReceiver timeout never triggers.
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        val wakeLock = powerManager?.newWakeLock(
            android.os.PowerManager.PARTIAL_WAKE_LOCK,
            "OtpSync:SmsReceiver"
        )?.apply {
            setReferenceCounted(false)
            acquire(15_000L)
        }

        val pendingResult = goAsync()
        val appContext = context.applicationContext ?: context
        val scope = CoroutineScope(Dispatchers.Default)

        scope.launch {
            try {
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
                        try {
                            val clipIntent = Intent(appContext, com.opensourcebhaiya.otpsync.ui.TransparentClipboardActivity::class.java).apply {
                                putExtra("EXTRA_OTP_CODE", otpCode)
                                putExtra("EXTRA_IS_DUPLICATE", isResentDuplicate)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                            }
                            appContext.startActivity(clipIntent)
                        } catch (e: Exception) {
                            Log.e("SmsReceiver", "Clipboard failed", e)
                        }
                    }

                    val defaultExpiry = System.currentTimeMillis() + 10 * 60 * 1000L
                    val validExpiry = extractedOtp.expiresAt?.takeIf { it > System.currentTimeMillis() + 30_000L } ?: defaultExpiry

                    try {
                        val db = AppDatabase.getDatabase(appContext)

                        // 1. INSTANT Room Database Insertion & Channel Merge (0ms latency, runs FIRST before network)
                        // Fresh OTPs and genuine Re-sends ALWAYS insert a distinct new card in the inbox with current timestamp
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

                        // 2. INSTANT Firebase Cloud Broadcast
                        val firebaseManager = FirebaseManager()
                        val allKeys = settingsManager.getAllLinkedDeviceKeys()

                        val sentDeviceUuids = firebaseManager.broadcastOtp(
                            otpCode = otpCode,
                            sender = sender,
                            activeDeviceKeys = allKeys,
                            expiresAt = extractedOtp.expiresAt ?: (System.currentTimeMillis() + 5 * 60 * 1000L),
                            isPhoneInteractive = com.opensourcebhaiya.otpsync.utils.DeviceUtils.isPhoneCurrentlyInUse(appContext),
                            messageBody = fullText
                        )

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
                                val current = db.otpDao().getOtpByCodeRecent(otpCode, System.currentTimeMillis() - 6 * 60 * 1000L)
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
