package com.opensourcebhaiya.otpsync.service

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.opensourcebhaiya.otpsync.data.OtpExtractor
import com.opensourcebhaiya.otpsync.data.SettingsManager
import com.opensourcebhaiya.otpsync.data.AppDatabase
import com.opensourcebhaiya.otpsync.data.OtpEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import com.opensourcebhaiya.otpsync.utils.safeBoolean

class OtpNotificationListenerService : NotificationListenerService() {
    private val serviceJob = kotlinx.coroutines.SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.Default + serviceJob)
    private lateinit var settingsManager: SettingsManager

    private var connectedListener: com.google.firebase.database.ValueEventListener? = null
    private var smsObserver: android.database.ContentObserver? = null
    private var loggedMissingReadSms = false
    private val seenNotifLock = Any()
    private val seenNotifMessagesByKey = object : LinkedHashMap<String, MutableSet<String>>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MutableSet<String>>?): Boolean = size > 120
    }
    private val extractedCodesByKey = object : LinkedHashMap<String, MutableMap<String, Long>>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MutableMap<String, Long>>?): Boolean = size > 120
    }
    private val processedSmsIds = java.util.Collections.synchronizedSet(object : LinkedHashSet<Long>() {
        override fun add(element: Long): Boolean {
            if (size >= 64) {
                val it = iterator()
                if (it.hasNext()) { it.next(); it.remove() }
            }
            return super.add(element)
        }
    })

    override fun onCreate() {
        super.onCreate()
        settingsManager = SettingsManager(applicationContext ?: this)
        Log.d("OtpNotification", "Notification Listener Service Created")
        if (com.opensourcebhaiya.otpsync.BuildConfig.SUPPORTS_DIRECT_SMS) {
            registerSmsObserver()
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.d("OtpNotification", "Notification Listener Connected")
        if (com.opensourcebhaiya.otpsync.BuildConfig.SUPPORTS_DIRECT_SMS) {
            registerSmsObserver()
        }
        connectedListener?.let { prev ->
            try {
                com.google.firebase.database.FirebaseDatabase.getInstance().getReference(".info/connected").removeEventListener(prev)
            } catch (_: Exception) {}
            connectedListener = null
        }
        val listener = object : com.google.firebase.database.ValueEventListener {
                override fun onDataChange(snapshot: com.google.firebase.database.DataSnapshot) {
                    try {
                        val connected = snapshot.safeBoolean()
                        val fm = (applicationContext as? com.opensourcebhaiya.otpsync.OtpSyncApplication)?.sharedFirebaseManager
                            ?: com.opensourcebhaiya.otpsync.data.FirebaseManager()
                        fm.setRealtimeConnected(connected)
                        if (connected) {
                            val keys = settingsManager.getAllLinkedDeviceKeys()
                            fm.syncLiveDeviceListeners(keys)
                            val uuids = keys.keys.toList()
                            if (uuids.isNotEmpty()) {
                                val enabled = settingsManager.isSyncEnabled()
                                scope.launch {
                                    fm.updateSyncState(uuids, enabled)
                                }
                            }
                            scope.launch(Dispatchers.IO) {
                                try {
                                    com.opensourcebhaiya.otpsync.utils.OfflineOtpSyncManager.flushPendingOtps(
                                        this@OtpNotificationListenerService,
                                        settingsManager,
                                        fm
                                    )
                                } catch (_: Exception) {}
                            }
                        }
                    } catch (t: Throwable) {
                        Log.e("OtpNotification", "Error in .info/connected listener: ${t.message}", t)
                    }
                }
                override fun onCancelled(error: com.google.firebase.database.DatabaseError) {}
            }
        connectedListener = com.google.firebase.database.FirebaseDatabase.getInstance().getReference(".info/connected")
            .addValueEventListener(listener)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        connectedListener?.let {
            try {
                com.google.firebase.database.FirebaseDatabase.getInstance().getReference(".info/connected").removeEventListener(it)
            } catch (_: Exception) {}
            connectedListener = null
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterSmsObserver()
        connectedListener?.let {
            try {
                com.google.firebase.database.FirebaseDatabase.getInstance().getReference(".info/connected").removeEventListener(it)
            } catch (_: Exception) {}
            connectedListener = null
        }
        synchronized(seenNotifLock) {
            seenNotifMessagesByKey.clear()
            extractedCodesByKey.clear()
        }
        serviceJob.cancel()
        Log.d("OtpNotification", "Notification Listener Service Destroyed")
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        val key = sbn?.key ?: return
        synchronized(seenNotifLock) {
            seenNotifMessagesByKey.remove(key)
            extractedCodesByKey.remove(key)
        }
    }

    private fun registerSmsObserver() {
        if (!com.opensourcebhaiya.otpsync.BuildConfig.SUPPORTS_DIRECT_SMS) return
        if (smsObserver != null) return
        if (androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.READ_SMS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            if (!loggedMissingReadSms) {
                loggedMissingReadSms = true
                com.opensourcebhaiya.otpsync.utils.FileLogger.log(this, "[SMS_OBSERVER] READ_SMS not granted; inbox ContentObserver inactive.")
            }
            return
        }
        try {
            val observer = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean, uri: android.net.Uri?) {
                    super.onChange(selfChange, uri)
                    if (!settingsManager.isSyncEnabled()) return
                    checkLatestSmsInbox()
                }
            }
            contentResolver.registerContentObserver(
                android.provider.Telephony.Sms.CONTENT_URI,
                true,
                observer
            )
            smsObserver = observer
            com.opensourcebhaiya.otpsync.utils.FileLogger.log(this, "ContentObserver registered on SMS inbox successfully.")
        } catch (e: Exception) {
            Log.e("OtpNotification", "Failed to register SMS ContentObserver", e)
        }
    }

    private fun unregisterSmsObserver() {
        smsObserver?.let {
            try {
                contentResolver.unregisterContentObserver(it)
            } catch (_: Exception) {}
            smsObserver = null
        }
    }

    private fun checkLatestSmsInbox() {
        if (!settingsManager.hasSeenOnboarding() || !settingsManager.isSyncEnabled()) return
        if (androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.READ_SMS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        scope.launch(Dispatchers.IO) {
            querySmsInboxForOtp("sms_observer")
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (com.opensourcebhaiya.otpsync.BuildConfig.SUPPORTS_DIRECT_SMS && smsObserver == null) {
            registerSmsObserver()
        }
        if (sbn == null) return
        val packageName = sbn.packageName ?: return

        val lowerPkg = packageName.lowercase()
        val systemPackages = setOf("android", "com.android.systemui", "com.android.settings",
            "com.android.packageinstaller", applicationContext.packageName)
        if (packageName in systemPackages) return

        // Ignore ongoing background service, media playback (e.g. Chrome video/audio), progress, & group-summary cards
        val notification = sbn.notification ?: return
        val extras = notification.extras ?: return
        val template = extras.getString("android.template") ?: ""
        val isMediaPlayback = notification.category == Notification.CATEGORY_TRANSPORT ||
            extras.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
            template.contains("MediaStyle", ignoreCase = true)
        val isIgnoredCategory = notification.category in setOf(
            Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_CALL,
            Notification.CATEGORY_NAVIGATION,
            Notification.CATEGORY_SYSTEM,
            Notification.CATEGORY_STATUS,
            Notification.CATEGORY_ALARM
        )
        val isOngoingOrProgress = (notification.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_GROUP_SUMMARY)) != 0 ||
            isMediaPlayback || isIgnoredCategory
        if (isOngoingOrProgress) return

        // Ignore file transfer, screenshot, cloud sync, camera, dialer, clock, and media apps that never contain authentic OTPs
        if (lowerPkg.contains("blip") || lowerPkg.contains("localsend") || lowerPkg.contains("shareme") ||
            lowerPkg.contains("quickshare") || lowerPkg.contains("nearbyshare") || lowerPkg.contains("airdrop") ||
            lowerPkg.contains("gallery") || lowerPkg.contains("photos") || lowerPkg.contains("screenshot") ||
            lowerPkg.contains("camera") || lowerPkg.contains("recorder") || lowerPkg.contains("youtube") ||
            lowerPkg.contains("spotify") || lowerPkg.contains("netflix") || lowerPkg.contains("download") ||
            lowerPkg.contains("incallui") || lowerPkg.contains("dialer") || lowerPkg.contains("telecom") ||
            lowerPkg.contains("clockpackage") || lowerPkg.contains("deskclock") || lowerPkg.contains("bixby") ||
            lowerPkg.contains("scloud")) {
            return
        }

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()
            ?: ""
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() ?: ""
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString() ?: ""
        val summaryText = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString() ?: ""

        if (!settingsManager.hasSeenOnboarding()) {
            // Do NOT extract, store, copy, or forward OTPs until onboarding is completed.
            val peekCombined = buildString {
                if (title.isNotBlank()) appendLine(title)
                if (text.isNotBlank()) appendLine(text)
                if (bigText.isNotBlank() && bigText != text) appendLine(bigText)
            }
            if (peekCombined.any { it.isDigit() }) {
                val peekLabel = resolveSourceLabel(packageName)
                scope.launch {
                    try {
                        if (OtpExtractor.extractOtp(null, title, peekCombined, null, System.currentTimeMillis()) != null) {
                            com.opensourcebhaiya.otpsync.utils.OnboardingNotifier.maybeNotifyOtpDuringOnboarding(
                                this@OtpNotificationListenerService,
                                peekLabel
                            )
                        }
                    } catch (_: Exception) {}
                }
            }
            return
        }

        if (!settingsManager.isSyncEnabled()) {
            com.opensourcebhaiya.otpsync.utils.FileLogger.log(this, "onNotificationPosted: Pkg $packageName skipped because sync engine is disabled in settings.")
            return
        }

        // Discard screenshot capture notifications, file transfers, and media downloads
        val combinedText = "$title $text $bigText $subText $summaryText".lowercase()
        if (combinedText.contains("screenshot") || combinedText.contains("screen capture") || 
            combinedText.contains("screen recording") || combinedText.contains("downloading") ||
            combinedText.contains("download complete") || combinedText.contains("file transfer") ||
            combinedText.contains("file received") || combinedText.contains("file sent") ||
            combinedText.contains("file shared")) {
            return
        }

        val compatMessagingStyle = try {
            androidx.core.app.NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(sbn.notification)
        } catch (_: Exception) { null }

        val conversationTitle = extras.getCharSequence("android.conversationTitle")?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
            ?: compatMessagingStyle?.conversationTitle?.toString()
            ?: compatMessagingStyle?.messages?.lastOrNull()?.person?.name?.toString()
            ?: ""
        
        val messagingItems = extractMessagingItems(sbn.notification, compatMessagingStyle)
        val textLinesList = extractTextLines(extras)
        val notifKey = sbn.key ?: "${packageName}_${sbn.id}"

        // Collect additional unhandled extras separately (never mix notification quick-action labels like "Copy" into body text)
        val extraUnhandledList = mutableListOf<String>()
        try {
            val handledKeys = setOf(
                Notification.EXTRA_TITLE, Notification.EXTRA_TITLE_BIG,
                Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT,
                Notification.EXTRA_MESSAGES, "android.messages",
                Notification.EXTRA_HISTORIC_MESSAGES, "android.messages.historic",
                Notification.EXTRA_TEXT_LINES, "android.textLines",
                Notification.EXTRA_SUB_TEXT, Notification.EXTRA_SUMMARY_TEXT,
                "android.conversationTitle",
                "android.publicVersion", "android.reducedContent", "android.appInfo",
                "android.people.list", "android.support.actionExtras",
                "android.wearable.EXTENSIONS"
            )
            for (key in extras.keySet()) {
                if (key in handledKeys || key.contains("publicVersion", ignoreCase = true) || key.contains("template", ignoreCase = true)) continue
                val value = extras.get(key)
                when (value) {
                    is CharSequence -> {
                        val strValue = value.toString().trim()
                        if (strValue.isNotBlank()) extraUnhandledList.add(strValue)
                    }
                    is Array<*> -> {
                        for (item in value) {
                            if (item is CharSequence && item.isNotBlank()) extraUnhandledList.add(item.toString().trim())
                        }
                    }
                    is Iterable<*> -> {
                        for (item in value) {
                            if (item is CharSequence && item.isNotBlank()) extraUnhandledList.add(item.toString().trim())
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w("OtpNotification", "Error inspecting notification extras: ${e.message}")
        }

        val actions = sbn.notification.actions
        val actionTitles = mutableListOf<String>()
        if (actions != null) {
            for (action in actions) {
                val actionTitle = action.title?.toString()
                if (!actionTitle.isNullOrBlank()) {
                    actionTitles.add(actionTitle)
                }
            }
        }

        // Per-notification stacked diffing: isolate ONLY newly arriving stacked messages/lines on this sbn.key
        // so old OTPs sitting in Google Messages/Gmail/WhatsApp stacks NEVER re-trigger or block new OTPs!
        val unseenMessagingTexts: List<String>
        val unseenTextLines: List<String>
        val unseenBigText: String
        val unseenText: String
        val unseenExtras: List<String>
        synchronized(seenNotifLock) {
            val seenSet = seenNotifMessagesByKey.getOrPut(notifKey) { LinkedHashSet() }
            fun markToken(token: String): Boolean {
                // Never suppress repeated OS redaction placeholders so subsequent RCS blocks still alert cleanly
                if (com.opensourcebhaiya.otpsync.utils.RcsLimitationNotifier.isRedactedNotificationText(token)) {
                    return true
                }
                val added = seenSet.add(token)
                if (seenSet.size > 200) {
                    val it = seenSet.iterator()
                    if (it.hasNext()) { it.next(); it.remove() }
                }
                return added
            }
            unseenMessagingTexts = messagingItems.filter { markToken(it.token) }.map { it.text }
            unseenTextLines = textLinesList.filter { markToken("line:${it.trim()}") }
            unseenBigText = if (bigText.isNotBlank() && markToken("txt:${bigText.trim()}")) bigText else ""
            unseenText = if (text.isNotBlank() && markToken("txt:${text.trim()}")) text else ""
            unseenExtras = extraUnhandledList.filter { markToken("ext:$it") }
        }

        val ticker = sbn.notification.tickerText?.toString() ?: ""
        val unseenBuilder = StringBuilder()
        if (ticker.isNotBlank()) unseenBuilder.append(ticker).append("\n")
        if (title.isNotBlank()) unseenBuilder.append(title).append("\n")
        if (unseenText.isNotBlank()) unseenBuilder.append(unseenText).append("\n")
        if (unseenBigText.isNotBlank() && unseenBigText != unseenText) unseenBuilder.append(unseenBigText).append("\n")
        for (m in unseenMessagingTexts) unseenBuilder.append(m).append("\n")
        for (l in unseenTextLines) unseenBuilder.append(l).append("\n")
        if (subText.isNotBlank() && subText != title) unseenBuilder.append(subText).append("\n")
        if (summaryText.isNotBlank() && summaryText != title) unseenBuilder.append(summaryText).append("\n")
        if (conversationTitle.isNotBlank() && conversationTitle != title) unseenBuilder.append(conversationTitle).append("\n")
        for (ex in unseenExtras) unseenBuilder.append(ex).append("\n")

        val hasNewContent = unseenMessagingTexts.isNotEmpty() || unseenTextLines.isNotEmpty() ||
            unseenBigText.isNotBlank() || unseenText.isNotBlank() || unseenExtras.isNotEmpty()
        if (!hasNewContent && actionTitles.isEmpty()) return

        val unseenFullText = unseenBuilder.toString().trim()
        if (unseenFullText.isBlank() && title.isBlank()) return

        val isTruecaller = lowerPkg.contains("truecaller")
        val isSmsApp = !isTruecaller && !lowerPkg.contains("securesms") && (lowerPkg.contains("messaging") || lowerPkg.contains("mms") ||
            lowerPkg.contains("sms") || lowerPkg.contains("telephony"))

        val capturedFullText = unseenFullText
        val capturedTitle = title
        val capturedText = unseenText
        val capturedBigText = unseenBigText
        val capturedSubText = subText
        val capturedConversationTitle = conversationTitle
        val capturedMessagingTexts = unseenMessagingTexts
        val capturedTextLines = unseenTextLines
        val capturedActionTitles = actionTitles.toList()
        val nowMs = System.currentTimeMillis()

        val powerManager = getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        val wakeLock = try {
            powerManager?.newWakeLock(
                android.os.PowerManager.PARTIAL_WAKE_LOCK,
                "OtpSync:NotifIntake"
            )?.apply {
                setReferenceCounted(false)
                acquire(15_000L)
            }
        } catch (_: Exception) { null }

        scope.launch {
            try {
                val appName = resolveSourceLabel(packageName)
                com.opensourcebhaiya.otpsync.utils.FileLogger.log(
                    this@OtpNotificationListenerService,
                    "Notification Received - Pkg: $packageName, TitleLen: ${capturedTitle.length}, UnseenLen: ${capturedFullText.length}, UnseenMsgCount: ${capturedMessagingTexts.size}, UnseenLines: ${capturedTextLines.size}"
                )

                var resolvedSender = capturedTitle.takeIf { it.isNotBlank() }
                    ?: capturedConversationTitle.takeIf { it.isNotBlank() }
                    ?: capturedSubText.takeIf { it.isNotBlank() }
                    ?: if (isSmsApp) "SMS" else packageName

                var extractedOtp: com.opensourcebhaiya.otpsync.data.ExtractionResult? = null
                var extractedVia = ""
                val evaluatedTexts = HashSet<String>(8)

                fun tryExtractDistinct(candidateText: String?, logSource: String): com.opensourcebhaiya.otpsync.data.ExtractionResult? {
                    val trimmed = candidateText?.trim() ?: return null
                    if (trimmed.isEmpty() || !trimmed.any { it.isDigit() }) return null
                    if (!evaluatedTexts.add(trimmed)) return null
                    val res = OtpExtractor.extractOtp(this@OtpNotificationListenerService, resolvedSender, trimmed, null, nowMs)
                    if (res != null) {
                        extractedVia = logSource
                        com.opensourcebhaiya.otpsync.utils.FileLogger.log(
                            this@OtpNotificationListenerService,
                            "Found OTP in $logSource (length: ${res.code.length})"
                        )
                    }
                    return res
                }

                // 1a. Unseen MessagingStyle messages (already sorted newest-first!)
                if (capturedMessagingTexts.isNotEmpty()) {
                    for (mText in capturedMessagingTexts) {
                        val res = tryExtractDistinct(mText, "messagingText")
                        if (res != null) {
                            extractedOtp = res
                            break
                        }
                    }
                }

                // 1b. Unseen bigText & text
                if (extractedOtp == null) {
                    extractedOtp = tryExtractDistinct(capturedBigText, "bigText")
                }
                if (extractedOtp == null) {
                    extractedOtp = tryExtractDistinct(capturedText, "text")
                }

                // 2. Unseen InboxStyle lines (Gmail puts newest email at index 0; evaluate forward first)
                if (extractedOtp == null && capturedTextLines.isNotEmpty()) {
                    for (lineStr in capturedTextLines) {
                        val res = tryExtractDistinct(lineStr, "inbox line")
                        if (res != null) {
                            extractedOtp = res
                            val lineSender = extractSenderFromLine(lineStr)
                            if (!lineSender.isNullOrBlank() && !OtpExtractor.isInvalidOrOtpSender(lineSender, res.code)) {
                                resolvedSender = lineSender
                            }
                            break
                        }
                    }
                }

                // 3. Action buttons (e.g. "Copy 888618")
                if (extractedOtp == null && capturedActionTitles.isNotEmpty()) {
                    for (aTitle in capturedActionTitles) {
                        val res = tryExtractDistinct(aTitle, "action button")
                        if (res != null) {
                            extractedOtp = res
                            break
                        }
                    }
                }

                // 4. Combined unseen notification body fallback
                if (extractedOtp == null && capturedFullText.isNotBlank() && evaluatedTexts.add(capturedFullText) && capturedFullText.any { it.isDigit() }) {
                    val res = OtpExtractor.extractOtp(this@OtpNotificationListenerService, resolvedSender, capturedFullText, null, nowMs)
                    if (res != null) {
                        extractedOtp = res
                        extractedVia = "combined unseen text"
                    }
                }

                // Resolve clean company sender if title is a generic group counter
                if (isGenericGroupTitle(resolvedSender)) {
                    val betterSender = capturedConversationTitle.takeIf { it.isNotBlank() && !isGenericGroupTitle(it) }
                        ?: capturedSubText.takeIf { it.isNotBlank() && !isGenericGroupTitle(it) }
                        ?: appName
                    resolvedSender = betterSender
                }

                val finalAccountName = when {
                    isTruecaller -> "Truecaller"
                    isSmsApp -> "SMS"
                    packageName.contains("com.google.android.gm") -> {
                        if (capturedSubText.isNotBlank() && capturedSubText.contains("@")) "$capturedSubText (Gmail)" else "Gmail"
                    }
                    capturedSubText.isNotBlank() -> "$capturedSubText ($appName)"
                    else -> appName
                }

                if (extractedOtp != null) {
                    resolvedSender = OtpExtractor.resolveCleanNotificationSender(
                        rawSender = resolvedSender,
                        otpCode = extractedOtp.code,
                        conversationTitle = capturedConversationTitle,
                        subText = capturedSubText,
                        messageBody = capturedFullText,
                        fallbackAppName = if (isSmsApp) "SMS" else appName
                    )
                    // Guard against same-notification visual updates (e.g. Truecaller tag enrichment / relative timestamps) re-triggering the same OTP
                    if (extractedVia != "messagingText") {
                        val suppressedSameNotif = synchronized(seenNotifLock) {
                            val codesMap = extractedCodesByKey.getOrPut(notifKey) { LinkedHashMap() }
                            val prevTs = codesMap[extractedOtp.code]
                            if (prevTs != null && (nowMs - prevTs) < 120_000L) {
                                true
                            } else {
                                codesMap[extractedOtp.code] = nowMs
                                false
                            }
                        }
                        if (suppressedSameNotif) {
                            com.opensourcebhaiya.otpsync.utils.FileLogger.log(this@OtpNotificationListenerService, "Suppressed re-extraction of same OTP from updated notification $packageName")
                            return@launch
                        }
                    } else {
                        synchronized(seenNotifLock) {
                            extractedCodesByKey.getOrPut(notifKey) { LinkedHashMap() }[extractedOtp.code] = nowMs
                        }
                    }

                    settingsManager.recordExtractionOutcome(true)
                    val safeResolvedSender = com.opensourcebhaiya.otpsync.utils.FileLogger.maskSender(resolvedSender)
                    val safeChannelLog = com.opensourcebhaiya.otpsync.utils.FileLogger.maskSender(finalAccountName)
                    Log.d("OtpNotification", "Found OTP of length ${extractedOtp.code.length} from $packageName (Sender: $safeResolvedSender)")
                    com.opensourcebhaiya.otpsync.utils.FileLogger.log(
                        this@OtpNotificationListenerService,
                        "[NOTIF_SUCCESS] Extracted OTP (Length: ${extractedOtp.code.length}) from $packageName (Sender: $safeResolvedSender, Channel: $safeChannelLog)"
                    )
                    handleExtractedOtp(extractedOtp, resolvedSender, finalAccountName, packageName, capturedFullText, nowMs, extractedVia)
                } else {
                    val isRedacted = com.opensourcebhaiya.otpsync.utils.RcsLimitationNotifier.isRedactedNotificationText(capturedFullText) ||
                        com.opensourcebhaiya.otpsync.utils.RcsLimitationNotifier.isRedactedNotificationText(capturedTitle)
                    if (isRedacted) {
                        com.opensourcebhaiya.otpsync.utils.FileLogger.log(this@OtpNotificationListenerService, "REDACTION DETECTED! OS blocked notification content (Android 15+ restricted). Pkg: $packageName")
                    }
                    val looksOtpCandidate = capturedFullText.any { it.isDigit() } &&
                        Regex("(?i)\\b(?:otp|aotp|verification|security code|passcode|c[oó]digo|code|ओटीपी)\\b").containsMatchIn(capturedFullText)
                    if (looksOtpCandidate) {
                        settingsManager.recordExtractionOutcome(false)
                    }
                    com.opensourcebhaiya.otpsync.utils.FileLogger.log(this@OtpNotificationListenerService, "[NOTIF_FAIL] No OTP recognized in notification from $packageName (length: ${capturedFullText.length})")
                    com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.record(
                        com.opensourcebhaiya.otpsync.utils.OtpTraceEvent(
                            channel = finalAccountName,
                            sourcePackage = packageName,
                            sender = com.opensourcebhaiya.otpsync.utils.FileLogger.maskSender(resolvedSender),
                            messagePreview = com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.sanitizePreview(capturedFullText),
                            stage = com.opensourcebhaiya.otpsync.utils.OtpTraceStage.REJECTED,
                            dedupStatus = "NONE",
                            routeOutcome = if (isRedacted) "OS Redacted Notification" else "Not an OTP",
                            reasonDetail = if (isRedacted) "Android hid sensitive notification content" else if (looksOtpCandidate) "Keyword seen but no valid code matched" else "Ignored normal notification",
                            latencyMs = System.currentTimeMillis() - nowMs
                        )
                    )
                    if (isSmsApp && com.opensourcebhaiya.otpsync.BuildConfig.SUPPORTS_DIRECT_SMS) {
                        trySmsInboxFallback(
                            sourcePkg = packageName,
                            delayMs = if (isRedacted) 1000 else 500,
                            notifyRcsIfMissing = isRedacted
                        )
                    } else if (isRedacted) {
                        com.opensourcebhaiya.otpsync.utils.RcsLimitationNotifier.maybeNotifyRedactedOtp(
                            context = this@OtpNotificationListenerService,
                            sourcePackage = packageName,
                            sourceAppName = appName
                        )
                    }
                }
            } catch (t: Throwable) {
                Log.e("OtpNotification", "Error processing notification from $packageName", t)
                com.opensourcebhaiya.otpsync.utils.FileLogger.logError(this@OtpNotificationListenerService, "OtpNotification", "Error processing notification from $packageName", t)
            } finally {
                try {
                    if (wakeLock?.isHeld == true) {
                        wakeLock.release()
                    }
                } catch (_: Exception) {}
            }
        }
    }

    private fun trySmsInboxFallback(sourcePkg: String, delayMs: Long = 500, notifyRcsIfMissing: Boolean = false) {
        if (!com.opensourcebhaiya.otpsync.BuildConfig.SUPPORTS_DIRECT_SMS) {
            if (notifyRcsIfMissing) {
                com.opensourcebhaiya.otpsync.utils.RcsLimitationNotifier.maybeNotifyRedactedOtp(
                    context = this,
                    sourcePackage = sourcePkg,
                    sourceAppName = resolveSourceLabel(sourcePkg)
                )
            }
            return
        }
        if (androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.READ_SMS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            if (notifyRcsIfMissing) {
                com.opensourcebhaiya.otpsync.utils.RcsLimitationNotifier.maybeNotifyRedactedOtp(
                    context = this,
                    sourcePackage = sourcePkg,
                    sourceAppName = resolveSourceLabel(sourcePkg)
                )
            }
            return
        }
        com.opensourcebhaiya.otpsync.utils.FileLogger.log(this, "Attempting SMS inbox fallback extraction for $sourcePkg (delay ${delayMs}ms)...")
        scope.launch {
            if (delayMs > 0) kotlinx.coroutines.delay(delayMs)
            val extracted = querySmsInboxForOtp(sourcePkg)
            if (!extracted) {
                // Retry after 1200ms in case telephony DB write was delayed by the OS
                kotlinx.coroutines.delay(1200L)
                val retryExtracted = querySmsInboxForOtp(sourcePkg)
                if (!retryExtracted && notifyRcsIfMissing) {
                    com.opensourcebhaiya.otpsync.utils.RcsLimitationNotifier.maybeNotifyRedactedOtp(
                        context = this@OtpNotificationListenerService,
                        sourcePackage = sourcePkg,
                        sourceAppName = resolveSourceLabel(sourcePkg)
                    )
                }
            }
        }
    }

    private fun querySmsInboxForOtp(sourcePkg: String): Boolean {
        if (!com.opensourcebhaiya.otpsync.BuildConfig.SUPPORTS_DIRECT_SMS) return false
        try {
            val currentT = System.currentTimeMillis()
            val windowMs = if (sourcePkg == "sms_observer") 90_000L else 120_000L
            val cursor = contentResolver.query(
                android.provider.Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf("_id", "address", "body", "date"),
                null,
                null,
                "date DESC"
            )
            var checkedRows = 0
            cursor?.use { c ->
                val idIdx = c.getColumnIndex("_id")
                val addrIdx = c.getColumnIndex("address")
                val bodyIdx = c.getColumnIndex("body")
                val dateIdx = c.getColumnIndex("date")
                while (c.moveToNext() && checkedRows < 8) {
                    checkedRows++
                    val msgId = if (idIdx >= 0) c.getLong(idIdx) else -1L
                    if (msgId >= 0L) {
                        val alreadyProcessed = synchronized(processedSmsIds) {
                            if (processedSmsIds.contains(msgId)) true
                            else {
                                processedSmsIds.add(msgId)
                                false
                            }
                        }
                        if (alreadyProcessed) continue
                    }

                    val address = (if (addrIdx >= 0) c.getString(addrIdx) else null) ?: ""
                    val body = (if (bodyIdx >= 0) c.getString(bodyIdx) else null) ?: ""
                    val date = if (dateIdx >= 0) c.getLong(dateIdx) else 0L

                    if (kotlin.math.abs(currentT - date) < windowMs) {
                        if (com.opensourcebhaiya.otpsync.utils.OtpCache.wasSmsContentHandled(address, body, currentT)) {
                            continue
                        }
                        val fallbackOtp = OtpExtractor.extractOtp(this@OtpNotificationListenerService, address, body, null, date)
                        if (fallbackOtp != null) {
                            com.opensourcebhaiya.otpsync.utils.FileLogger.log(
                                this@OtpNotificationListenerService,
                                "Success! Instant fallback extracted SMS OTP (length: ${fallbackOtp.code.length}) from ${com.opensourcebhaiya.otpsync.utils.FileLogger.maskSender(address)}"
                            )
                            handleExtractedOtp(fallbackOtp, address, "SMS", sourcePkg, body)
                            return true
                        }
                    } else {
                        break // Sorted by date DESC; older rows are outside window
                    }
                }
            }
        } catch (e: Exception) {
            com.opensourcebhaiya.otpsync.utils.FileLogger.log(this@OtpNotificationListenerService, "Instant fallback failed: ${e.message}")
        }
        return false
    }

    private fun handleExtractedOtp(
        extractedOtp: com.opensourcebhaiya.otpsync.data.ExtractionResult,
        senderName: String,
        finalAccountName: String,
        packageName: String,
        messageBody: String = "",
        evalStartMs: Long = System.currentTimeMillis(),
        extractedVia: String = "notification"
    ) {
        val otpCode = extractedOtp.code
        val status = com.opensourcebhaiya.otpsync.utils.OtpCache.checkNotificationArrival(otpCode, senderName, packageName, finalAccountName)
        val safeSender = com.opensourcebhaiya.otpsync.utils.FileLogger.maskSender(senderName)
        val nowMs = System.currentTimeMillis()
        val defaultExpiry = nowMs + 10 * 60 * 1000L
        val validExpiry = extractedOtp.expiresAt?.takeIf { it >= nowMs + 25_000L } ?: defaultExpiry
        val expirySummary = com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.formatExpirySummary(extractedOtp.expiresAt, evalStartMs)

        if (status == com.opensourcebhaiya.otpsync.utils.OtpArrivalStatus.SAME_SMS_DUPLICATE) {
            com.opensourcebhaiya.otpsync.utils.FileLogger.log(this, "SMS app notification for already-captured SMS OTP [hidden] suppressed.")
            Log.d("OtpNotification", "SMS app notification for already-captured SMS OTP [hidden] suppressed.")
            com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.record(
                com.opensourcebhaiya.otpsync.utils.OtpTraceEvent(
                    channel = finalAccountName,
                    sourcePackage = packageName,
                    sender = safeSender,
                    messagePreview = com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.sanitizePreview(messageBody, otpCode),
                    stage = com.opensourcebhaiya.otpsync.utils.OtpTraceStage.SUPPRESSED,
                    maskedCode = com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.maskCodeForDisplay(otpCode),
                    codeLength = otpCode.length,
                    expirySummary = expirySummary,
                    dedupStatus = status.name,
                    routeOutcome = "Suppressed duplicate (<5s)",
                    reasonDetail = "Already processed via $extractedVia",
                    latencyMs = System.currentTimeMillis() - evalStartMs
                )
            )
            return
        }

        if (status == com.opensourcebhaiya.otpsync.utils.OtpArrivalStatus.SIMULTANEOUS_BURST) {
            com.opensourcebhaiya.otpsync.utils.FileLogger.log(this, "Dual arrival OTP [hidden] from $finalAccountName merged.")
            Log.d("OtpNotification", "Dual arrival OTP [hidden] from $finalAccountName merged.")

            val allSources = com.opensourcebhaiya.otpsync.utils.OtpCache.getSourcesForCode(otpCode)
            val channelText = if (allSources.size > 1) allSources.joinToString(" + ") else finalAccountName
            val lang = settingsManager.getAppLanguage()
            com.opensourcebhaiya.otpsync.utils.ToastManager.show(
                this,
                "${com.opensourcebhaiya.otpsync.data.AppStrings.get("same_otp_arrived_prefix", lang)} $channelText",
                android.widget.Toast.LENGTH_SHORT
            )

            com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.record(
                com.opensourcebhaiya.otpsync.utils.OtpTraceEvent(
                    channel = finalAccountName,
                    sourcePackage = packageName,
                    sender = safeSender,
                    messagePreview = com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.sanitizePreview(messageBody, otpCode),
                    stage = com.opensourcebhaiya.otpsync.utils.OtpTraceStage.BURST_MERGED,
                    maskedCode = com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.maskCodeForDisplay(otpCode),
                    codeLength = otpCode.length,
                    expirySummary = expirySummary,
                    dedupStatus = status.name,
                    routeOutcome = "Merged channels: $channelText",
                    reasonDetail = "Matched in $extractedVia",
                    latencyMs = System.currentTimeMillis() - evalStartMs
                )
            )

            // Update Room Database to merge account labels & silently inform Chrome PC in-place
            scope.launch(Dispatchers.IO) {
                try {
                    val db = AppDatabase.getDatabase(this@OtpNotificationListenerService)
                    AppDatabase.insertMutex.withLock {
                        val existing = db.otpDao().getOtpByCodeRecent(otpCode, System.currentTimeMillis() - 10 * 60 * 1000L)
                        if (existing != null) {
                            val existingParts = existing.account.split(" + ").map { it.trim() }.toMutableList()
                            val cleanNewSource = when {
                                finalAccountName.contains("truecaller", ignoreCase = true) -> "Truecaller"
                                finalAccountName.contains("whatsapp", ignoreCase = true) -> "WhatsApp"
                                finalAccountName.contains("telegram", ignoreCase = true) -> "Telegram"
                                finalAccountName.contains("gmail", ignoreCase = true) -> "Gmail"
                                finalAccountName.contains("sms", ignoreCase = true) -> "SMS"
                                else -> finalAccountName
                            }
                            if (cleanNewSource !in existingParts) {
                                existingParts.add(cleanNewSource)
                            }
                            val mergedAccount = existingParts.distinct().joinToString(" + ")
                            val betterExpiry = if (extractedOtp.expiresAt != null) validExpiry else existing.expiresAt
                            val updated = existing.copy(account = mergedAccount, expiresAt = betterExpiry, receivedAt = System.currentTimeMillis())
                            db.otpDao().updateOtp(updated)
                        } else {
                            db.otpDao().insertOtp(OtpEntity(
                                id = UUID.randomUUID().toString(),
                                code = otpCode,
                                sender = senderName,
                                subject = senderName,
                                account = finalAccountName,
                                receivedAt = System.currentTimeMillis(),
                                expiresAt = validExpiry,
                                sourcePackage = packageName,
                                sentToDevices = null
                            ))
                        }
                    }

                    // Push burst channel merge immediately after brief 150ms yield so primary SSE settles cleanly
                    val keys = settingsManager.getAllLinkedDeviceKeys()
                    if (keys.isNotEmpty()) {
                        kotlinx.coroutines.delay(150L)
                        val fm = (applicationContext as? com.opensourcebhaiya.otpsync.OtpSyncApplication)?.sharedFirebaseManager
                            ?: com.opensourcebhaiya.otpsync.data.FirebaseManager()
                        val isInteractive = com.opensourcebhaiya.otpsync.utils.DeviceUtils.isPhoneCurrentlyInUse(this@OtpNotificationListenerService)
                        val singleChannel = com.opensourcebhaiya.otpsync.utils.OtpCache.resolveChannel(packageName, finalAccountName)
                        fm.broadcastOtp(
                            otpCode = otpCode,
                            sender = senderName,
                            activeDeviceKeys = keys,
                            expiresAt = validExpiry,
                            isPhoneInteractive = isInteractive,
                            messageBody = messageBody,
                            burstChannels = channelText,
                            channelLabel = singleChannel
                        )
                    }
                } catch (e: Exception) {
                    Log.e("OtpNotification", "Database/burst merge failed", e)
                }
            }
            return
        }

        val isResentDuplicate = (status == com.opensourcebhaiya.otpsync.utils.OtpArrivalStatus.RESENT_SAME_CODE)
        if (isResentDuplicate) {
            com.opensourcebhaiya.otpsync.utils.FileLogger.log(this, "Re-sent identical OTP [hidden] from $safeSender detected. Re-copying and broadcasting.")
            Log.d("OtpNotification", "Re-sent identical OTP [hidden] from $safeSender detected.")
        }

        val traceId = UUID.randomUUID().toString()
        com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.record(
            com.opensourcebhaiya.otpsync.utils.OtpTraceEvent(
                id = traceId,
                channel = finalAccountName,
                sourcePackage = packageName,
                sender = safeSender,
                messagePreview = com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.sanitizePreview(messageBody, otpCode),
                stage = com.opensourcebhaiya.otpsync.utils.OtpTraceStage.EXTRACTED,
                maskedCode = com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.maskCodeForDisplay(otpCode),
                codeLength = otpCode.length,
                expirySummary = expirySummary,
                dedupStatus = status.name,
                routeOutcome = "Evaluating PC targets...",
                reasonDetail = "Extracted via $extractedVia",
                latencyMs = System.currentTimeMillis() - evalStartMs
            )
        )

        // Start Firebase cloud broadcast IMMEDIATELY in parallel with clipboard delivery!
        val cleanChannel = com.opensourcebhaiya.otpsync.utils.OtpCache.resolveChannel(packageName, finalAccountName)
        val powerManager = getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        val wakeLock = try {
            powerManager?.newWakeLock(
                android.os.PowerManager.PARTIAL_WAKE_LOCK,
                "OtpSync:NotifListener"
            )?.apply {
                setReferenceCounted(false)
                acquire(15_000L)
            }
        } catch (_: Exception) { null }
        scope.launch(Dispatchers.IO) {
            try {
                val firebaseManager = (applicationContext as? com.opensourcebhaiya.otpsync.OtpSyncApplication)?.sharedFirebaseManager
                    ?: com.opensourcebhaiya.otpsync.data.FirebaseManager()
                val isInteractive = com.opensourcebhaiya.otpsync.utils.DeviceUtils.isPhoneCurrentlyInUse(this@OtpNotificationListenerService)
                val keys = settingsManager.getAllLinkedDeviceKeys()
                val hasInternetNow = com.opensourcebhaiya.otpsync.utils.OfflineOtpSyncManager.hasValidatedInternet(this@OtpNotificationListenerService)
                if (keys.isNotEmpty() && hasInternetNow) {
                    firebaseManager.syncLiveDeviceListeners(keys)
                }
                val broadcastDeferred = async(Dispatchers.IO) {
                    if (keys.isEmpty() || !hasInternetNow) emptyList()
                    else firebaseManager.broadcastOtp(
                        otpCode = otpCode,
                        sender = senderName,
                        activeDeviceKeys = keys,
                        expiresAt = validExpiry,
                        isPhoneInteractive = isInteractive,
                        messageBody = messageBody,
                        channelLabel = cleanChannel
                    )
                }

                // Instant Clipboard Copy (or tap-to-copy notification) in parallel while Firebase push flies
                if (settingsManager.isClipboardCopyEnabled()) {
                    com.opensourcebhaiya.otpsync.utils.ToastManager.deliverOtpToClipboard(
                        this@OtpNotificationListenerService,
                        otpCode,
                        isResentDuplicate,
                        senderName
                    )
                }

                // 2a. Concurrent Room Database Insertion
                val db = AppDatabase.getDatabase(this@OtpNotificationListenerService)
                var savedOtpId = traceId
                AppDatabase.insertMutex.withLock {
                    val existing = db.otpDao().getOtpByCodeRecent(otpCode, System.currentTimeMillis() - 10 * 60 * 1000L)
                    if (existing == null || isResentDuplicate) {
                        savedOtpId = traceId
                        db.otpDao().insertOtp(OtpEntity(
                            id = traceId,
                            code = otpCode,
                            sender = senderName,
                            subject = senderName,
                            account = if (isResentDuplicate) "$finalAccountName (Re-sent)" else finalAccountName,
                            receivedAt = System.currentTimeMillis(),
                            expiresAt = validExpiry,
                            sourcePackage = packageName,
                            sentToDevices = if (keys.isNotEmpty() && !hasInternetNow) com.opensourcebhaiya.otpsync.utils.OfflineOtpSyncManager.STATUS_OFFLINE_PENDING else null
                        ))
                    } else {
                        savedOtpId = existing.id
                        val existingParts = existing.account.split(" + ").map { it.trim() }.toMutableList()
                        val cleanSource = cleanChannel
                        if (cleanSource !in existingParts) {
                            existingParts.add(cleanSource)
                        }
                        val betterExpiry = if (extractedOtp.expiresAt != null) validExpiry else existing.expiresAt
                        db.otpDao().updateOtp(existing.copy(
                            account = existingParts.distinct().joinToString(" + "),
                            expiresAt = betterExpiry,
                            receivedAt = System.currentTimeMillis()
                        ))
                    }
                }

                var broadcastFailed = false
                val sentDeviceUuids = try {
                    broadcastDeferred.await()
                } catch (e: Exception) {
                    broadcastFailed = true
                    Log.e("OtpNotification", "Firebase broadcast failed", e)
                    emptyList()
                }

                val offlineNoInternet = !hasInternetNow ||
                    !com.opensourcebhaiya.otpsync.utils.OfflineOtpSyncManager.hasValidatedInternet(this@OtpNotificationListenerService)
                val shouldQueueOffline = keys.isNotEmpty() &&
                    sentDeviceUuids.isEmpty() &&
                    (offlineNoInternet || broadcastFailed) &&
                    com.opensourcebhaiya.otpsync.utils.OfflineOtpSyncManager.isStillValidForDelivery(validExpiry)

                if (shouldQueueOffline) {
                    com.opensourcebhaiya.otpsync.utils.OfflineOtpSyncManager.enqueue(
                        this@OtpNotificationListenerService,
                        settingsManager,
                        com.opensourcebhaiya.otpsync.utils.PendingOfflineOtp(
                            otpId = savedOtpId,
                            code = otpCode,
                            sender = senderName,
                            receivedAtMs = evalStartMs,
                            expiresAtMs = validExpiry,
                            messageBody = messageBody,
                            channelLabel = cleanChannel,
                            burstChannels = null
                        )
                    )
                }

                val finalLatency = System.currentTimeMillis() - evalStartMs
                val sentDeviceNames = if (sentDeviceUuids.isNotEmpty()) {
                    val currentTime = java.text.SimpleDateFormat("MMM dd, hh:mm a", java.util.Locale.getDefault()).format(java.util.Date())
                    for (deviceId in sentDeviceUuids) {
                        settingsManager.updateLinkedDeviceLastOtpTime(deviceId, currentTime)
                    }
                    val names = sentDeviceUuids.map { settingsManager.getLinkedDeviceName(it) }.distinct()
                    val sentToDevicesString = names.joinToString(", ")

                    // Update sentToDevices in Room Database
                    AppDatabase.insertMutex.withLock {
                        val currentEntry = db.otpDao().getOtpById(savedOtpId)
                            ?: db.otpDao().getOtpByCodeRecent(otpCode, System.currentTimeMillis() - 10 * 60 * 1000L)
                        if (currentEntry != null) {
                            db.otpDao().updateOtp(currentEntry.copy(sentToDevices = sentToDevicesString))
                        }
                    }
                    names
                } else {
                    if (shouldQueueOffline) {
                        AppDatabase.insertMutex.withLock {
                            val currentEntry = db.otpDao().getOtpById(savedOtpId)
                                ?: db.otpDao().getOtpByCodeRecent(otpCode, System.currentTimeMillis() - 10 * 60 * 1000L)
                            if (currentEntry != null) {
                                db.otpDao().updateOtp(currentEntry.copy(sentToDevices = com.opensourcebhaiya.otpsync.utils.OfflineOtpSyncManager.STATUS_OFFLINE_PENDING))
                            }
                        }
                    }
                    emptyList()
                }

                com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.updateById(traceId) { prev ->
                    when {
                        keys.isEmpty() -> prev.copy(stage = com.opensourcebhaiya.otpsync.utils.OtpTraceStage.LOCAL_ONLY, routeOutcome = "No PC linked (Local Only)", latencyMs = finalLatency)
                        sentDeviceNames.isNotEmpty() -> prev.copy(stage = com.opensourcebhaiya.otpsync.utils.OtpTraceStage.DELIVERED, routeOutcome = "Sent -> ${sentDeviceNames.joinToString(", ")}", latencyMs = finalLatency)
                        shouldQueueOffline -> prev.copy(stage = com.opensourcebhaiya.otpsync.utils.OtpTraceStage.EXTRACTED, routeOutcome = "Pending PC Sync (No Internet)", reasonDetail = "Queued until internet returns before expiry", latencyMs = finalLatency)
                        else -> prev.copy(stage = com.opensourcebhaiya.otpsync.utils.OtpTraceStage.LOCAL_ONLY, routeOutcome = if (isInteractive) "Phone Active (Kept on Phone)" else "No active online PC (Local Only)", latencyMs = finalLatency)
                    }
                }
            } catch (e: Exception) {
                Log.e("OtpNotification", "Room DB insert or Firebase broadcast failed", e)
                com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.updateById(traceId) { prev ->
                    prev.copy(
                        stage = com.opensourcebhaiya.otpsync.utils.OtpTraceStage.FAILED_PUSH,
                        routeOutcome = "Error: ${e.message ?: "unknown"}",
                        latencyMs = System.currentTimeMillis() - evalStartMs
                    )
                }
            } finally {
                try {
                    if (wakeLock?.isHeld == true) {
                        wakeLock.release()
                    }
                } catch (_: Exception) {}
            }
        }
    }

    private fun resolveSourceLabel(pkg: String): String = when {
        pkg.contains("truecaller") -> "Truecaller"
        pkg.contains("whatsapp") -> "WhatsApp"
        pkg.contains("telegram") -> "Telegram"
        pkg.contains("com.google.android.gm") -> "Gmail"
        pkg.contains("mms") || pkg.contains("messaging") || pkg.contains(".sms") -> "SMS"
        pkg.contains("jio") -> "Jio SMS"
        pkg.contains("paytm") -> "Paytm"
        pkg.contains("phonepe") -> "PhonePe"
        pkg.contains("gpay") || pkg.contains("tez") -> "Google Pay"
        pkg.contains("amazon") -> "Amazon"
        pkg.contains("hdfc") -> "HDFC Bank"
        pkg.contains("icici") -> "ICICI Bank"
        pkg.contains("sbi") -> "SBI"
        pkg.contains("axis") -> "Axis Bank"
        pkg.contains("kotak") -> "Kotak Bank"
        pkg.contains("airtel") -> "Airtel"
        pkg.contains("vi.") || pkg.contains("vodafone") -> "Vi"
        else -> try {
            val info = applicationContext.packageManager.getApplicationInfo(pkg, 0)
            applicationContext.packageManager.getApplicationLabel(info).toString()
        } catch (e: Exception) { pkg.substringAfterLast(".") }
    }

    private fun isGenericGroupTitle(title: String): Boolean {
        val t = title.trim().lowercase()
        if (t.matches(Regex("^\\d+\\s+(?:new|unread)\\s+(?:messages?|emails?|mails?).*"))) return true
        if (t.matches(Regex("^\\d+\\s+(?:nuevos?|novas?)\\s+(?:mensajes?|mensagens?).*"))) return true
        if (t.matches(Regex("^\\d+\\s+nouvelles?\\s+(?:messages?|e-mails?).*"))) return true
        if (t.matches(Regex("^\\d+\\s+neue\\s+nachrichten.*"))) return true
        if (t.matches(Regex("^\\d+\\s+नए\\s+संदेश.*"))) return true
        if (t in listOf("gmail", "messages", "inbox", "mail", "outlook", "email", "sms")) return true
        return false
    }

    private fun extractSenderFromLine(line: String): String? {
        val tabSplit = line.split('\t')
        if (tabSplit.size > 1 && tabSplit[0].isNotBlank()) {
            return tabSplit[0].trim()
        }
        val spaceSplit = line.split(Regex("\\s{2,}"))
        if (spaceSplit.size > 1 && spaceSplit[0].isNotBlank()) {
            return spaceSplit[0].trim()
        }
        val colonSplit = line.split(':')
        if (colonSplit.size > 1 && colonSplit[0].isNotBlank() && colonSplit[0].length < 40) {
            val prefix = colonSplit[0].trim()
            val lower = prefix.lowercase()
            if (!lower.contains("otp") && !lower.contains("code") && !lower.contains("pin") &&
                !lower.contains("verification") && !lower.contains("passcode") && !lower.contains("security")) {
                return prefix
            }
        }
        return null
    }

    private data class MessagingTextItem(
        val text: String,
        val timestampMs: Long,
        val orderIdx: Int
    ) {
        val token: String get() = if (timestampMs > 0L) "ts:$timestampMs|${text.trim()}" else "msg:${text.trim()}"
    }

    private fun extractMessagingItems(
        notification: Notification,
        preExtractedCompat: androidx.core.app.NotificationCompat.MessagingStyle? = null
    ): List<MessagingTextItem> {
        val items = mutableListOf<MessagingTextItem>()
        var seq = 0

        // 1. Current active MessagingStyle messages ONLY (exclude historicMessages unless active messages are empty!)
        try {
            val compatStyle = preExtractedCompat
                ?: androidx.core.app.NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
            if (compatStyle != null) {
                val activeMsgs = compatStyle.messages
                val chosen = if (activeMsgs.isNotEmpty()) activeMsgs else compatStyle.historicMessages
                for (msg in chosen) {
                    val t = msg.text?.toString()?.trim()
                    if (!t.isNullOrBlank()) {
                        items.add(MessagingTextItem(t, msg.timestamp, seq++))
                    }
                }
            }
        } catch (_: Exception) {}

        // 2. Framework EXTRA_MESSAGES / "android.messages" (only fall back to historic if active list is empty)
        val extras = notification.extras
        if (extras != null) {
            val activeKeys = listOf(Notification.EXTRA_MESSAGES, "android.messages")
            val historicKeys = listOf(Notification.EXTRA_HISTORIC_MESSAGES, "android.messages.historic")

            fun readMessageBundles(keys: List<String>) {
                for (k in keys) {
                    val raw = extras.get(k) ?: continue
                    val bundles = mutableListOf<android.os.Bundle>()
                    when (raw) {
                        is Array<*> -> for (item in raw) { if (item is android.os.Bundle) bundles.add(item) }
                        is Iterable<*> -> for (item in raw) { if (item is android.os.Bundle) bundles.add(item) }
                    }
                    if (bundles.isNotEmpty() && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                        try {
                            val frameworkMessages = Notification.MessagingStyle.Message.getMessagesFromBundleArray(bundles.toTypedArray())
                            for (m in frameworkMessages) {
                                val t = m.text?.toString()?.trim()
                                if (!t.isNullOrBlank()) {
                                    items.add(MessagingTextItem(t, m.timestamp, seq++))
                                }
                            }
                        } catch (_: Exception) {}
                    }
                    for (b in bundles) {
                        val ts = b.getLong("time", 0L)
                        val directText = (b.getCharSequence("text")?.toString()
                            ?: b.getCharSequence("android.text")?.toString()
                            ?: b.getCharSequence("body")?.toString()
                            ?: b.getCharSequence("message")?.toString())?.trim()
                        if (!directText.isNullOrBlank()) {
                            items.add(MessagingTextItem(directText, ts, seq++))
                        }
                    }
                }
            }

            readMessageBundles(activeKeys)
            if (items.isEmpty()) {
                readMessageBundles(historicKeys)
            }
        }

        // Deduplicate by message text + timestamp, ordered strictly NEWEST FIRST
        val deduped = LinkedHashMap<String, MessagingTextItem>(items.size)
        for (item in items) {
            val existing = deduped[item.token]
            if (existing == null || item.timestampMs > existing.timestampMs || item.orderIdx > existing.orderIdx) {
                deduped[item.token] = item
            }
        }
        return deduped.values.sortedWith(
            compareByDescending<MessagingTextItem> { it.timestampMs }
                .thenByDescending { it.orderIdx }
        )
    }

    private fun extractTextLines(extras: android.os.Bundle?): List<String> {
        if (extras == null) return emptyList()
        val list = mutableListOf<String>()
        val raw = extras.get(Notification.EXTRA_TEXT_LINES) ?: extras.get("android.textLines")
        when (raw) {
            is Array<*> -> {
                for (item in raw) {
                    if (item is CharSequence && item.isNotBlank()) list.add(item.toString())
                }
            }
            is Iterable<*> -> {
                for (item in raw) {
                    if (item is CharSequence && item.isNotBlank()) list.add(item.toString())
                }
            }
        }
        return list
    }
}

