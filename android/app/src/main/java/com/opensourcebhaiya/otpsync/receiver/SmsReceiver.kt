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
                kotlinx.coroutines.withTimeoutOrNull(9_500L) {
                    val settingsManager = SettingsManager(appContext)
                    if (!settingsManager.hasSeenOnboarding()) {
                        FileLogger.log(appContext, "[SMS_RECEIVER] Onboarding incomplete; skipping OTP extraction & storage.")
                        for ((sender, bodyBuilder) in senderToMessage) {
                            val peekText = bodyBuilder.toString()
                            if (peekText.any { it.isDigit() } &&
                                OtpExtractor.extractOtp(null, sender, peekText, null, System.currentTimeMillis()) != null
                            ) {
                                com.opensourcebhaiya.otpsync.utils.OnboardingNotifier.maybeNotifyOtpDuringOnboarding(appContext, "SMS")
                                break
                            }
                        }
                        return@withTimeoutOrNull
                    }
                    val syncEnabled = settingsManager.isSyncEnabled()
                    FileLogger.log(appContext, "[SMS_RECEIVER] SMS broadcast received. isSyncEnabled=$syncEnabled")

                    if (!syncEnabled) {
                        FileLogger.log(appContext, "[SMS_RECEIVER] Sync engine is disabled in settings. Skipping SMS extraction.")
                        return@withTimeoutOrNull
                    }

                    for ((sender, bodyBuilder) in senderToMessage) {
                    val evalStartMs = System.currentTimeMillis()
                    val fullText = bodyBuilder.toString()
                    val safeSender = FileLogger.maskSender(sender)
                    FileLogger.log(appContext, "[SMS_RECEIVED] Sender: $safeSender, Length: ${fullText.length}")

                    val extractedOtp = try {
                        OtpExtractor.extractOtp(
                            context = appContext,
                            subject = sender,
                            bodyText = fullText,
                            bodyHtml = null,
                            receivedTimeMs = evalStartMs
                        )
                    } catch (t: Throwable) {
                        FileLogger.logError(appContext, "[SMS_ERROR] Error extracting OTP from SMS: ${t.message}", t)
                        Log.e("SmsReceiver", "Error extracting OTP from SMS", t)
                        null
                    }

                    if (extractedOtp == null) {
                        FileLogger.log(appContext, "[SMS_FAIL] No OTP recognized in SMS from $safeSender (length: ${fullText.length})")
                        val looksOtpCandidate = fullText.any { it.isDigit() } &&
                            Regex("(?i)\\b(?:otp|aotp|verification|security code|passcode|c[oó]digo|code|ओटीपी)\\b").containsMatchIn(fullText)
                        if (looksOtpCandidate) {
                            settingsManager.recordExtractionOutcome(false)
                        }
                        com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.record(
                            com.opensourcebhaiya.otpsync.utils.OtpTraceEvent(
                                channel = "SMS",
                                sourcePackage = "sms",
                                sender = safeSender,
                                messagePreview = com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.sanitizePreview(fullText),
                                stage = com.opensourcebhaiya.otpsync.utils.OtpTraceStage.REJECTED,
                                dedupStatus = "NONE",
                                routeOutcome = "Not an OTP",
                                reasonDetail = if (looksOtpCandidate) "Keyword seen but no valid code matched" else "Ignored normal SMS",
                                latencyMs = System.currentTimeMillis() - evalStartMs
                            )
                        )
                        continue
                    }

                    settingsManager.recordExtractionOutcome(true)
                    val otpCode = extractedOtp.code
                    FileLogger.log(appContext, "[SMS_SUCCESS] Extracted OTP (Length: ${otpCode.length}) from $safeSender")
                    Log.d("SmsReceiver", "Found OTP of length ${otpCode.length} from $safeSender")

                    val nowMs = System.currentTimeMillis()
                    val defaultExpiry = nowMs + 10 * 60 * 1000L
                    val validExpiry = extractedOtp.expiresAt?.takeIf { it >= nowMs + 25_000L } ?: defaultExpiry
                    val expirySummary = com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.formatExpirySummary(extractedOtp.expiresAt, evalStartMs)

                    val status = com.opensourcebhaiya.otpsync.utils.OtpCache.recordSmsArrival(otpCode, sender)
                    if (status == com.opensourcebhaiya.otpsync.utils.OtpArrivalStatus.SAME_SMS_DUPLICATE) {
                        FileLogger.log(appContext, "SMS duplicate burst for [hidden] suppressed.")
                        com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.record(
                            com.opensourcebhaiya.otpsync.utils.OtpTraceEvent(
                                channel = "SMS",
                                sourcePackage = "sms",
                                sender = safeSender,
                                messagePreview = com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.sanitizePreview(fullText, otpCode),
                                stage = com.opensourcebhaiya.otpsync.utils.OtpTraceStage.SUPPRESSED,
                                maskedCode = com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.maskCodeForDisplay(otpCode),
                                codeLength = otpCode.length,
                                expirySummary = expirySummary,
                                dedupStatus = status.name,
                                routeOutcome = "Suppressed duplicate (<5s)",
                                reasonDetail = "Duplicate SMS within 5s window",
                                latencyMs = System.currentTimeMillis() - evalStartMs
                            )
                        )
                        continue
                    }
                    val isDualArrival = (status == com.opensourcebhaiya.otpsync.utils.OtpArrivalStatus.SIMULTANEOUS_BURST)
                    val burstChannelsStr = if (isDualArrival) {
                        val allSources = com.opensourcebhaiya.otpsync.utils.OtpCache.getSourcesForCode(otpCode)
                        if (allSources.size > 1) allSources.joinToString(" + ") else "SMS"
                    } else null
                    if (isDualArrival) {
                        FileLogger.log(appContext, "Dual arrival OTP [hidden] already captured. Merging SMS channel into database.")
                        val lang = settingsManager.getAppLanguage()
                        com.opensourcebhaiya.otpsync.utils.ToastManager.show(
                            appContext,
                            "${com.opensourcebhaiya.otpsync.data.AppStrings.get("same_otp_arrived_prefix", lang)} $burstChannelsStr",
                            android.widget.Toast.LENGTH_SHORT
                        )
                    }
                    val isResentDuplicate = (status == com.opensourcebhaiya.otpsync.utils.OtpArrivalStatus.RESENT_SAME_CODE)
                    if (isResentDuplicate) {
                        FileLogger.log(appContext, "Re-sent identical SMS OTP [hidden] from $safeSender detected. Re-copying and broadcasting.")
                        Log.d("SmsReceiver", "Re-sent identical SMS OTP [hidden] from $safeSender detected.")
                    }

                    val traceId = java.util.UUID.randomUUID().toString()
                    com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.record(
                        com.opensourcebhaiya.otpsync.utils.OtpTraceEvent(
                            id = traceId,
                            channel = "SMS",
                            sourcePackage = "sms",
                            sender = safeSender,
                            messagePreview = com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.sanitizePreview(fullText, otpCode),
                            stage = if (isDualArrival) com.opensourcebhaiya.otpsync.utils.OtpTraceStage.BURST_MERGED else com.opensourcebhaiya.otpsync.utils.OtpTraceStage.EXTRACTED,
                            maskedCode = com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.maskCodeForDisplay(otpCode),
                            codeLength = otpCode.length,
                            expirySummary = expirySummary,
                            dedupStatus = status.name,
                            routeOutcome = if (isDualArrival) "Merged with active OTP ($burstChannelsStr)" else "Evaluating PC targets...",
                            reasonDetail = if (isDualArrival) "Simultaneous burst merged cleanly" else "Copied & pushing to linked PC",
                            latencyMs = System.currentTimeMillis() - evalStartMs
                        )
                    )

                    com.opensourcebhaiya.otpsync.utils.OtpCache.markSmsContentHandled(sender, fullText)

                    // Start Firebase cloud push immediately at t=0ms in parallel with clipboard delivery (or queue if offline)
                    val firebaseManager = (appContext.applicationContext as? com.opensourcebhaiya.otpsync.OtpSyncApplication)?.sharedFirebaseManager
                        ?: FirebaseManager()
                    val allKeys = settingsManager.getAllLinkedDeviceKeys()
                    val hasInternetNow = com.opensourcebhaiya.otpsync.utils.OfflineOtpSyncManager.hasValidatedInternet(appContext)
                    if (allKeys.isNotEmpty() && hasInternetNow) {
                        firebaseManager.syncLiveDeviceListeners(allKeys)
                    }
                    val isInteractive = com.opensourcebhaiya.otpsync.utils.DeviceUtils.isPhoneCurrentlyInUse(appContext)
                    val broadcastDeferred = async(Dispatchers.IO) {
                        if (allKeys.isEmpty() || !hasInternetNow) emptyList()
                        else {
                            if (isDualArrival) kotlinx.coroutines.delay(150L)
                            firebaseManager.broadcastOtp(
                                otpCode = otpCode,
                                sender = sender,
                                activeDeviceKeys = allKeys,
                                expiresAt = validExpiry,
                                isPhoneInteractive = isInteractive,
                                messageBody = fullText,
                                burstChannels = burstChannelsStr,
                                channelLabel = "SMS"
                            )
                        }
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

                    try {

                        val db = AppDatabase.getDatabase(appContext)
                        var savedOtpId = traceId

                        // Local Room Database Insertion & Channel Merge (preserves SMS parsed expiry/sender if notification raced ahead)
                        AppDatabase.insertMutex.withLock {
                            val existing = db.otpDao().getOtpByCodeRecent(otpCode, System.currentTimeMillis() - 10 * 60 * 1000L)
                            if (existing == null || isResentDuplicate) {
                                val newId = traceId
                                savedOtpId = newId
                                db.otpDao().insertOtp(OtpEntity(
                                    id = newId,
                                    code = otpCode,
                                    sender = sender,
                                    subject = sender,
                                    account = if (isResentDuplicate) "SMS (Re-sent)" else "SMS",
                                    receivedAt = System.currentTimeMillis(),
                                    expiresAt = validExpiry,
                                    sourcePackage = "sms",
                                    sentToDevices = if (allKeys.isNotEmpty() && !hasInternetNow) com.opensourcebhaiya.otpsync.utils.OfflineOtpSyncManager.STATUS_OFFLINE_PENDING else null
                                ))
                            } else {
                                savedOtpId = existing.id
                                val existingParts = existing.account.split(" + ").map { it.trim() }.toMutableList()
                                if ("SMS" !in existingParts) {
                                    existingParts.add("SMS")
                                }
                                val mergedAccount = existingParts.distinct().joinToString(" + ")
                                val betterExpiry = if (extractedOtp.expiresAt != null) validExpiry else existing.expiresAt
                                val updated = existing.copy(
                                    account = mergedAccount,
                                    sender = if (sender.isNotBlank()) sender else existing.sender,
                                    expiresAt = betterExpiry,
                                    receivedAt = System.currentTimeMillis()
                                )
                                db.otpDao().updateOtp(updated)
                            }
                        }

                        var broadcastFailed = false
                        val sentDeviceUuids = try {
                            broadcastDeferred.await()
                        } catch (e: Exception) {
                            broadcastFailed = true
                            Log.e("SmsReceiver", "Firebase broadcast failed", e)
                            emptyList()
                        }

                        val offlineNoInternet = !hasInternetNow ||
                            !com.opensourcebhaiya.otpsync.utils.OfflineOtpSyncManager.hasValidatedInternet(appContext)
                        val shouldQueueOffline = !isDualArrival &&
                            allKeys.isNotEmpty() &&
                            sentDeviceUuids.isEmpty() &&
                            (offlineNoInternet || broadcastFailed) &&
                            com.opensourcebhaiya.otpsync.utils.OfflineOtpSyncManager.isStillValidForDelivery(validExpiry)

                        if (shouldQueueOffline) {
                            com.opensourcebhaiya.otpsync.utils.OfflineOtpSyncManager.enqueue(
                                appContext,
                                settingsManager,
                                com.opensourcebhaiya.otpsync.utils.PendingOfflineOtp(
                                    otpId = savedOtpId,
                                    code = otpCode,
                                    sender = sender,
                                    receivedAtMs = evalStartMs,
                                    expiresAtMs = validExpiry,
                                    messageBody = fullText,
                                    channelLabel = "SMS",
                                    burstChannels = burstChannelsStr
                                )
                            )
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
                        val sentToDevicesString = when {
                            sentDeviceNames.isNotEmpty() -> sentDeviceNames.joinToString(", ")
                            shouldQueueOffline -> com.opensourcebhaiya.otpsync.utils.OfflineOtpSyncManager.STATUS_OFFLINE_PENDING
                            else -> null
                        }

                        val finalLatency = System.currentTimeMillis() - evalStartMs
                        com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.updateById(traceId) { prev ->
                            when {
                                isDualArrival -> prev.copy(latencyMs = finalLatency)
                                allKeys.isEmpty() -> prev.copy(stage = com.opensourcebhaiya.otpsync.utils.OtpTraceStage.LOCAL_ONLY, routeOutcome = "No PC linked (Local Only)", latencyMs = finalLatency)
                                sentDeviceNames.isNotEmpty() -> prev.copy(stage = com.opensourcebhaiya.otpsync.utils.OtpTraceStage.DELIVERED, routeOutcome = "Sent -> ${sentDeviceNames.joinToString(", ")}", latencyMs = finalLatency)
                                shouldQueueOffline -> prev.copy(stage = com.opensourcebhaiya.otpsync.utils.OtpTraceStage.EXTRACTED, routeOutcome = "Pending PC Sync (No Internet)", reasonDetail = "Queued until internet returns before expiry", latencyMs = finalLatency)
                                else -> prev.copy(stage = com.opensourcebhaiya.otpsync.utils.OtpTraceStage.LOCAL_ONLY, routeOutcome = if (isInteractive) "Phone Active (Kept on Phone)" else "No active online PC (Local Only)", latencyMs = finalLatency)
                            }
                        }

                        if (sentToDevicesString != null) {
                            AppDatabase.insertMutex.withLock {
                                val current = db.otpDao().getOtpById(savedOtpId)
                                    ?: db.otpDao().getOtpByCodeRecent(otpCode, System.currentTimeMillis() - 10 * 60 * 1000L)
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
