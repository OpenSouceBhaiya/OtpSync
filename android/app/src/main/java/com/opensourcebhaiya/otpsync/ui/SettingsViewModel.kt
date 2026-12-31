package com.opensourcebhaiya.otpsync.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.opensourcebhaiya.otpsync.data.OtpRepository
import com.opensourcebhaiya.otpsync.data.SettingsManager
import com.opensourcebhaiya.otpsync.service.ServiceHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.tasks.await

import com.opensourcebhaiya.otpsync.data.FirebaseManager
import com.opensourcebhaiya.otpsync.utils.safeString
import com.opensourcebhaiya.otpsync.utils.safeBoolean
import com.opensourcebhaiya.otpsync.utils.safeLong

class SettingsViewModel(
    private val context: android.content.Context,
    private val repository: OtpRepository,
    val settingsManager: SettingsManager,
    val firebaseManager: FirebaseManager
) : ViewModel() {
    private val otpPrefs = context.getSharedPreferences("otp_sync_prefs", android.content.Context.MODE_PRIVATE)

    private val _revokedAccounts = MutableStateFlow(otpPrefs.getStringSet("revoked_accounts", emptySet())?.toSet() ?: emptySet())
    val revokedAccounts: StateFlow<Set<String>> = _revokedAccounts.asStateFlow()

    private val _isConfigured = MutableStateFlow(settingsManager.isConfigured())
    val isConfigured: StateFlow<Boolean> = _isConfigured.asStateFlow()

    private val _accounts = MutableStateFlow<List<String>>(settingsManager.getConnectedAccounts())
    val accounts: StateFlow<List<String>> = _accounts.asStateFlow()

    private val _linkedDevices = MutableStateFlow<List<com.opensourcebhaiya.otpsync.ui.LinkedDevice>>(settingsManager.getLinkedDevicesMetadata())
    val linkedDevices: StateFlow<List<com.opensourcebhaiya.otpsync.ui.LinkedDevice>> = _linkedDevices.asStateFlow()

    private val _disabledSyncAccounts = MutableStateFlow(settingsManager.getDisabledSyncAccounts())
    val disabledSyncAccounts: StateFlow<Set<String>> = _disabledSyncAccounts.asStateFlow()

    private val _isSyncEnabled = MutableStateFlow(settingsManager.isSyncEnabled())
    val isSyncEnabled: StateFlow<Boolean> = _isSyncEnabled.asStateFlow()

    private val _appLanguage = MutableStateFlow(settingsManager.getAppLanguage())
    val appLanguage: StateFlow<com.opensourcebhaiya.otpsync.data.AppLanguage> = _appLanguage.asStateFlow()

    private val _userPhoneNumber = MutableStateFlow(settingsManager.getUserPhoneNumber() ?: "")
    val userPhoneNumber: StateFlow<String> = _userPhoneNumber.asStateFlow()

    fun setAppLanguage(lang: com.opensourcebhaiya.otpsync.data.AppLanguage) {
        settingsManager.setAppLanguage(lang)
        _appLanguage.value = lang
        try {
            java.util.Locale.setDefault(java.util.Locale(lang.code))
        } catch (_: Exception) {}
        // Broadcast language update to all linked devices in Firebase
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val uuids = settingsManager.getLinkedDeviceUuids()
            for (uuid in uuids) {
                firebaseManager.updateDeviceLanguage(uuid, lang.code)
            }
        }
    }

    fun getRealSuccessRate(totalOtps: Int): String = settingsManager.getRealSuccessRateFormatted(totalOtps)

    fun setUserPhoneNumber(phone: String) {
        settingsManager.setUserPhoneNumber(phone)
        _userPhoneNumber.value = phone
    }
    
    private val _systemErrors = MutableStateFlow<List<String>>(
        parseSystemErrors(otpPrefs.getString("system_errors", "[]"))
    )
    val systemErrors: StateFlow<List<String>> = _systemErrors.asStateFlow()

    private fun parseSystemErrors(jsonStr: String?): List<String> {
        if (jsonStr.isNullOrEmpty()) return emptyList()
        try {
            val arr = org.json.JSONArray(jsonStr)
            val list = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                list.add(arr.getString(i))
            }
            return list
        } catch (e: Exception) {
            return emptyList()
        }
    }

    private val _isNotificationOnlyMode = MutableStateFlow(settingsManager.isNotificationOnlyModeEnabled())
    val isNotificationOnlyMode: StateFlow<Boolean> = _isNotificationOnlyMode.asStateFlow()

    private val _hasSeenOnboarding = MutableStateFlow(settingsManager.hasSeenOnboarding())
    val hasSeenOnboarding: StateFlow<Boolean> = _hasSeenOnboarding.asStateFlow()

    private val deviceListeners = java.util.concurrent.ConcurrentHashMap<String, com.google.firebase.database.ValueEventListener>()
    private val pendingLinkWrites = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val failedLinkWrites = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val cachedLastSeenMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val cachedLastActiveMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val lastAdvanceRealtimeMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val lastPingSentRealtimeMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val cachedRemoteStatus = java.util.concurrent.ConcurrentHashMap<String, String>()

    private val otpPrefListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { sharedPreferences, key ->
        if (key == "revoked_accounts") {
            _revokedAccounts.value = sharedPreferences.getStringSet("revoked_accounts", emptySet())?.toSet() ?: emptySet()
        } else if (key == "system_errors") {
            _systemErrors.value = parseSystemErrors(sharedPreferences.getString("system_errors", "[]"))
        }
    }

    private val securePrefListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != null && (key.startsWith("device_last_otp_time_") || key.startsWith("device_name_") || key == "linked_device_uuids")) {
            _linkedDevices.value = settingsManager.getLinkedDevicesMetadata().filter { it.status != "terminated" }
        }
    }

    init {
        otpPrefs.registerOnSharedPreferenceChangeListener(otpPrefListener)
        settingsManager.registerPrefsListener(securePrefListener)
        settingsManager.getLinkedDevicesMetadata().forEach { dev ->
            if (dev.lastSeenMs > 0L) cachedLastSeenMs[dev.id] = dev.lastSeenMs
            if (dev.lastActiveMs > 0L) cachedLastActiveMs[dev.id] = dev.lastActiveMs
            cachedRemoteStatus[dev.id] = dev.status
        }
        checkForegroundServiceStatePublic()
        updateFirebaseAccountName()

        // Fast 1s local deadline ticker + active livePeep ping: checks monotonic heartbeat advance so live PCs never flicker,
        // and unreachable PCs drop offline cleanly within ~8s (or <1s when Chrome sends inactive on close).
        viewModelScope.launch {
            while (kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive == true) {
                kotlinx.coroutines.delay(1000)
                val currentDevices = settingsManager.getLinkedDevicesMetadata()
                val nowTime = FirebaseManager.getServerNow()
                val nowElapsed = android.os.SystemClock.elapsedRealtime()
                var changed = false
                for (dev in currentDevices) {
                    val uuid = dev.id
                    val lastSeen = cachedLastSeenMs[uuid] ?: dev.lastSeenMs
                    val remoteSt = cachedRemoteStatus[uuid] ?: dev.status
                    val advElapsed = lastAdvanceRealtimeMs[uuid]
                    val freshByObservation = advElapsed != null && (nowElapsed - advElapsed) <= FirebaseManager.PC_ONLINE_THRESHOLD_MS
                    val freshByServerClock = lastSeen > 0L && com.opensourcebhaiya.otpsync.data.OtpTargetRouter.isWithinWindow(
                        nowTime, lastSeen, FirebaseManager.PC_ONLINE_THRESHOLD_MS
                    )
                    val isAlive = remoteSt != "inactive" && remoteSt != "offline" && remoteSt != "terminated" &&
                        (freshByObservation || (advElapsed == null && freshByServerClock))

                    // Active ping when PC hasn't pulsed for >3.5s so live Chrome proves liveness in ~150ms
                    if (isAlive && advElapsed != null && (nowElapsed - advElapsed) > 3500L) {
                        val prevPing = lastPingSentRealtimeMs[uuid] ?: 0L
                        if (nowElapsed - prevPing > 4000L) {
                            lastPingSentRealtimeMs[uuid] = nowElapsed
                            launch { firebaseManager.pingDeviceLive(uuid) }
                        }
                    }

                    val calculatedStatus = if (remoteSt == "terminated") "terminated" else if (isAlive) "active" else "inactive"
                    if (dev.status != calculatedStatus) {
                        settingsManager.updateLinkedDeviceStatus(uuid, calculatedStatus)
                        changed = true
                    }
                }
                if (changed) {
                    refreshLinkedDevices()
                }
            }
        }

        // Sign in anonymously first, then attach listeners + trigger fast REST presence sync
        viewModelScope.launch {
            firebaseManager.ensureAuthUid()
            refreshLinkedDevices()
            refreshDevicePresenceFast()
        }
    }

    fun refreshDevicePresenceFast() {
        val uuids = settingsManager.getLinkedDeviceUuids().toList()
        if (uuids.isEmpty()) return
        try {
            com.google.firebase.database.FirebaseDatabase.getInstance().goOnline()
        } catch (_: Exception) {}
        viewModelScope.launch {
            for (uuid in uuids) {
                if (pendingLinkWrites.contains(uuid) || failedLinkWrites.contains(uuid)) continue
                launch { firebaseManager.pingDeviceLive(uuid) }
                launch {
                    val snap = firebaseManager.fetchDeviceStatusForUi(uuid) ?: return@launch
                    applyFetchedUiSnapshot(uuid, snap)
                }
            }
        }
    }

    private fun applyFetchedUiSnapshot(uuid: String, snap: FirebaseManager.DeviceUiSnapshot) {
        if (!snap.exists) return
        val status = snap.status
        val lastSeen = snap.lastSeenMs
        val lastActive = snap.lastActiveMs
        val prevSeen = cachedLastSeenMs[uuid] ?: 0L
        val now = FirebaseManager.getServerNow()
        val nowElapsed = android.os.SystemClock.elapsedRealtime()
        if (lastSeen > 0L) {
            cachedLastSeenMs[uuid] = lastSeen
            val isFreshSnapshot = com.opensourcebhaiya.otpsync.data.OtpTargetRouter.isWithinWindow(now, lastSeen, FirebaseManager.PC_ONLINE_THRESHOLD_MS)
            if (lastSeen > prevSeen || (status == "active" && lastAdvanceRealtimeMs[uuid] == null && isFreshSnapshot)) {
                lastAdvanceRealtimeMs[uuid] = nowElapsed
            }
        }
        if (lastActive > 0L) cachedLastActiveMs[uuid] = lastActive
        if (status != null) cachedRemoteStatus[uuid] = status

        val advElapsed = lastAdvanceRealtimeMs[uuid]
        val freshByObs = advElapsed != null && (nowElapsed - advElapsed) <= FirebaseManager.PC_ONLINE_THRESHOLD_MS
        val freshByClock = lastSeen > 0L && com.opensourcebhaiya.otpsync.data.OtpTargetRouter.isWithinWindow(
            now, lastSeen, FirebaseManager.PC_ONLINE_THRESHOLD_MS
        )
        val isOnline = status != "inactive" && status != "offline" && status != "terminated" && (freshByObs || freshByClock)

        val finalStatus = when {
            status == "terminated" -> "terminated"
            isOnline -> "active"
            else -> "inactive"
        }
        settingsManager.updateLinkedDevicePresence(
            uuid = uuid,
            status = finalStatus,
            lastSeenMs = lastSeen,
            lastActiveMs = lastActive,
            isIdle = snap.isIdle,
            syncEnabled = snap.syncEnabled,
            name = snap.name,
            lastOtpTime = snap.lastOtpCapturedTime
        )
        if (finalStatus == "terminated") {
            refreshLinkedDevices()
        } else {
            val currentDevices = settingsManager.getLinkedDevicesMetadata().filter { it.status != "terminated" }
            if (_linkedDevices.value != currentDevices) {
                _linkedDevices.value = currentDevices
            }
        }
    }

    private fun handleDeviceSnapshot(uuid: String, snapshot: com.google.firebase.database.DataSnapshot) {
        try {
            if (!snapshot.exists()) {
                cachedLastSeenMs.remove(uuid)
                cachedLastActiveMs.remove(uuid)
                lastAdvanceRealtimeMs.remove(uuid)
                cachedRemoteStatus.remove(uuid)
                deviceListeners.remove(uuid)?.let { listener ->
                    firebaseManager.devicesRef.child(uuid).removeEventListener(listener)
                }
                settingsManager.removeLinkedDeviceKey(uuid)
                refreshLinkedDevices()
                checkForegroundServiceStatePublic()
                return
            }

            val status = snapshot.child("status").safeString()
            val name = snapshot.child("name").safeString()
            val lastOtp = snapshot.child("lastOtpCapturedTime").safeString()
            val lastSeen = snapshot.child("lastSeen").safeLong()
            val lastActive = snapshot.child("lastActive").safeLong()
            val isIdle = snapshot.child("isIdle").safeBoolean(false)
            val syncEnabled = if (snapshot.child("syncEnabled").exists()) snapshot.child("syncEnabled").safeBoolean(true) else true

            val prevSeen = cachedLastSeenMs[uuid] ?: 0L
            val now = FirebaseManager.getServerNow()
            val nowElapsed = android.os.SystemClock.elapsedRealtime()
            if (lastSeen > 0L) {
                cachedLastSeenMs[uuid] = lastSeen
                val isFreshSnapshot = com.opensourcebhaiya.otpsync.data.OtpTargetRouter.isWithinWindow(now, lastSeen, FirebaseManager.PC_ONLINE_THRESHOLD_MS)
                if (lastSeen > prevSeen || (status == "active" && lastAdvanceRealtimeMs[uuid] == null && isFreshSnapshot)) {
                    lastAdvanceRealtimeMs[uuid] = nowElapsed
                }
            }
            if (lastActive > 0L) cachedLastActiveMs[uuid] = lastActive
            if (status != null) cachedRemoteStatus[uuid] = status

            val advElapsed = lastAdvanceRealtimeMs[uuid]
            val freshByObs = advElapsed != null && (nowElapsed - advElapsed) <= FirebaseManager.PC_ONLINE_THRESHOLD_MS
            val freshByClock = lastSeen > 0L && com.opensourcebhaiya.otpsync.data.OtpTargetRouter.isWithinWindow(
                now, lastSeen, FirebaseManager.PC_ONLINE_THRESHOLD_MS
            )
            val isOnline = status != "inactive" && status != "offline" && status != "terminated" && (freshByObs || freshByClock)

            val finalStatus = when {
                status == "terminated" -> "terminated"
                isOnline -> "active"
                else -> "inactive"
            }

            settingsManager.updateLinkedDevicePresence(
                uuid = uuid,
                status = finalStatus,
                lastSeenMs = lastSeen,
                lastActiveMs = lastActive,
                isIdle = isIdle,
                syncEnabled = syncEnabled,
                name = name,
                lastOtpTime = lastOtp
            )

            if (finalStatus == "terminated") {
                refreshLinkedDevices()
                return
            }

            val currentDevices = settingsManager.getLinkedDevicesMetadata().filter { it.status != "terminated" }
            if (_linkedDevices.value != currentDevices) {
                _linkedDevices.value = currentDevices
            }
        } catch (t: Throwable) {
            android.util.Log.e("SettingsViewModel", "Error in device listener onDataChange: ${t.message}", t)
        }
    }

    fun refreshLinkedDevices() {
        val allDevices = settingsManager.getLinkedDevicesMetadata()
        val terminatedDevices = allDevices.filter { it.status == "terminated" }
        
        if (terminatedDevices.isNotEmpty()) {
            val names = terminatedDevices.map { it.name }.joinToString(", ")
            val lang = _appLanguage.value
            val msg = String.format(com.opensourcebhaiya.otpsync.data.AppStrings.get("session_terminated_fmt", lang), names)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                com.opensourcebhaiya.otpsync.utils.ToastManager.show(context, msg, android.widget.Toast.LENGTH_LONG)
            }
            terminatedDevices.forEach { 
                settingsManager.removeLinkedDeviceKey(it.id)
                cachedLastSeenMs.remove(it.id)
                cachedLastActiveMs.remove(it.id)
                cachedRemoteStatus.remove(it.id)
                deviceListeners.remove(it.id)?.let { listener ->
                    firebaseManager.devicesRef.child(it.id).removeEventListener(listener)
                }
                firebaseManager.otpsRef.child(it.id).removeValue()
                firebaseManager.devicesRef.child(it.id).removeValue()
            }
            checkForegroundServiceStatePublic()
        }
        
        val newDevices = allDevices.filter { it.status != "terminated" }
        _linkedDevices.value = newDevices
        
        val uuids = newDevices.map { it.id }.toSet()
        // Prune stale listeners for removed UUIDs
        deviceListeners.keys.toList().forEach { activeUuid ->
            if (activeUuid !in uuids) {
                deviceListeners.remove(activeUuid)?.let { listener ->
                    firebaseManager.devicesRef.child(activeUuid).removeEventListener(listener)
                }
            }
        }
        for (uuid in uuids) {
            if (!deviceListeners.containsKey(uuid) && !pendingLinkWrites.contains(uuid) && !failedLinkWrites.contains(uuid)) {
                val listener = object : com.google.firebase.database.ValueEventListener {
                    override fun onDataChange(snapshot: com.google.firebase.database.DataSnapshot) {
                        handleDeviceSnapshot(uuid, snapshot)
                    }
                    override fun onCancelled(error: com.google.firebase.database.DatabaseError) {
                        deviceListeners.remove(uuid)
                        android.util.Log.w("SettingsViewModel", "Listener cancelled for $uuid: ${error.message}")
                        if (error.code == com.google.firebase.database.DatabaseError.PERMISSION_DENIED) {
                            viewModelScope.launch {
                                kotlinx.coroutines.delay(2500)
                                val snap = firebaseManager.fetchDeviceStatusForUi(uuid)
                                if (snap != null && !snap.exists) {
                                    // Node never existed or was deleted remotely; don't spin forever
                                    return@launch
                                }
                                if (settingsManager.getLinkedDeviceUuids().contains(uuid) && !deviceListeners.containsKey(uuid)) {
                                    firebaseManager.ensureAuthUid(forceRefreshToken = true)
                                    refreshLinkedDevices()
                                }
                            }
                        } else {
                            viewModelScope.launch {
                                kotlinx.coroutines.delay(1500)
                                if (settingsManager.getLinkedDeviceUuids().contains(uuid) && !deviceListeners.containsKey(uuid)) {
                                    firebaseManager.ensureAuthUid()
                                    refreshLinkedDevices()
                                }
                            }
                        }
                    }
                }
                firebaseManager.devicesRef.child(uuid).addValueEventListener(listener)
                deviceListeners[uuid] = listener
            }
        }
    }

    /**
     * Link a new PC device from a scanned QR code.
     * Uses viewModelScope so the Firebase write is guaranteed to complete
     * even when the QR scanner composable navigates away immediately after scanning.
     */
    fun linkDevice(
        uuid: String,
        keyBase64: String,
        pcName: String,
        browser: String,
        dateLinked: String,
        extUid: String
    ) {
        // Defer RTDB listener attachment until linkDeviceMetadata writes extUid/phoneUid/lastSeen on Firebase
        failedLinkWrites.remove(uuid)
        lastPingSentRealtimeMs.remove(uuid)
        pendingLinkWrites.add(uuid)
        val initialServerNow = FirebaseManager.getServerNow()
        cachedLastSeenMs[uuid] = initialServerNow
        cachedLastActiveMs[uuid] = initialServerNow
        lastAdvanceRealtimeMs[uuid] = android.os.SystemClock.elapsedRealtime()
        cachedRemoteStatus[uuid] = "active"
        settingsManager.addLinkedDeviceKey(uuid, keyBase64, pcName, browser, dateLinked)
        firebaseManager.syncLiveDeviceListeners(settingsManager.getAllLinkedDeviceKeys())
        refreshLinkedDevices()

        // Write dateLinked + pairing UIDs + lastSeen to Firebase using viewModelScope — lifecycle-safe
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            var written = false
            try {
                val manualName = settingsManager.getManualUserName()
                val currentLang = settingsManager.getAppLanguage().code
                for (attempt in 0..1) {
                    try {
                        firebaseManager.linkDeviceMetadata(uuid, pcName, browser, manualName, currentLang, extUid)
                        written = true
                        break
                    } catch (e: Exception) {
                        if (attempt == 0) {
                            firebaseManager.ensureAuthUid(forceRefreshToken = true)
                            kotlinx.coroutines.delay(900)
                        } else {
                            throw e
                        }
                    }
                }
                if (written) {
                    val syncedNow = FirebaseManager.getServerNow()
                    cachedLastSeenMs[uuid] = syncedNow
                    cachedLastActiveMs[uuid] = syncedNow
                    lastAdvanceRealtimeMs[uuid] = android.os.SystemClock.elapsedRealtime()
                    cachedRemoteStatus[uuid] = "active"
                    firebaseManager.syncLiveDeviceListeners(settingsManager.getAllLinkedDeviceKeys())
                    firebaseManager.warmUpConnection(uuid)
                    checkForegroundServiceStatePublic()
                    android.util.Log.d("SettingsViewModel", "linkDevice: Firebase write complete for uuid=$uuid")
                }
            } catch (e: Exception) {
                failedLinkWrites.add(uuid)
                android.util.Log.e("SettingsViewModel", "linkDevice: Firebase write FAILED for uuid=$uuid", e)
            } finally {
                pendingLinkWrites.remove(uuid)
                viewModelScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                    refreshLinkedDevices()
                    if (written) {
                        refreshDevicePresenceFast()
                    }
                }
            }
        }
    }

    fun unlinkLinkedDevice(uuid: String) {
        // Fully remove from local storage so list stays clean immediately
        settingsManager.removeLinkedDeviceKey(uuid)
        cachedLastSeenMs.remove(uuid)
        cachedLastActiveMs.remove(uuid)
        cachedRemoteStatus.remove(uuid)
        failedLinkWrites.remove(uuid)
        deviceListeners.remove(uuid)?.let { listener ->
            firebaseManager.devicesRef.child(uuid).removeEventListener(listener)
        }
        firebaseManager.syncLiveDeviceListeners(settingsManager.getAllLinkedDeviceKeys())
        refreshLinkedDevices()
        checkForegroundServiceStatePublic()

        viewModelScope.launch(kotlinx.coroutines.NonCancellable + kotlinx.coroutines.Dispatchers.IO) {
            try {
                firebaseManager.terminateAndDeleteDevice(uuid)
            } catch (_: Exception) {
                // Ignore if offline
            }
        }
    }
    
    fun renameLinkedDevice(uuid: String, newName: String) {
        if (!Regex("^[a-zA-Z0-9_-]{10,64}$").matches(uuid)) return
        val clamped = newName.trim().take(60)
        if (clamped.isEmpty()) return
        settingsManager.updateLinkedDeviceName(uuid, clamped)
        viewModelScope.launch {
            try {
                firebaseManager.ensureAuthUid()
                firebaseManager.devicesRef.child(uuid).child("name").setValue(clamped).await()
            } catch (_: Exception) {}
        }
        refreshLinkedDevices()
    }

    private val _isBiometricEnabled = MutableStateFlow(settingsManager.isBiometricLockEnabled())
    val isBiometricEnabled: StateFlow<Boolean> = _isBiometricEnabled.asStateFlow()

    private val _highlightBugReport = MutableStateFlow(false)
    val highlightBugReport: StateFlow<Boolean> = _highlightBugReport.asStateFlow()

    fun triggerHighlightBugReport() {
        _highlightBugReport.value = true
    }

    fun clearHighlightBugReport() {
        _highlightBugReport.value = false
    }

    private val _highlightContactUs = MutableStateFlow(false)
    val highlightContactUs: StateFlow<Boolean> = _highlightContactUs.asStateFlow()

    fun triggerHighlightContactUs() {
        _highlightContactUs.value = true
    }

    fun clearHighlightContactUs() {
        _highlightContactUs.value = false
    }

    private val _highlightSyncMode = MutableStateFlow(false)
    val highlightSyncMode: StateFlow<Boolean> = _highlightSyncMode.asStateFlow()

    fun triggerHighlightSyncMode() {
        _highlightSyncMode.value = true
    }

    fun clearHighlightSyncMode() {
        _highlightSyncMode.value = false
    }

    private val _highlightLanguage = MutableStateFlow(false)
    val highlightLanguage: StateFlow<Boolean> = _highlightLanguage.asStateFlow()

    fun triggerHighlightLanguage() {
        _highlightLanguage.value = true
    }

    fun clearHighlightLanguage() {
        _highlightLanguage.value = false
    }

    private val _highlightRcsLimitation = MutableStateFlow(false)
    val highlightRcsLimitation: StateFlow<Boolean> = _highlightRcsLimitation.asStateFlow()

    fun triggerHighlightRcsLimitation() {
        _highlightRcsLimitation.value = true
    }

    fun clearHighlightRcsLimitation() {
        _highlightRcsLimitation.value = false
    }

    fun addAccountEmail(email: String, displayName: String?, serverAuthCode: String?, context: android.content.Context) {
        viewModelScope.launch {
            settingsManager.addAccountEmail(email)
            settingsManager.setAccountName(email, displayName)
            _accounts.value = settingsManager.getConnectedAccounts()
            _isConfigured.value = true
            setSyncEnabled(true)
            setAccountSyncEnabled(email, true)
            updateFirebaseAccountName()
        }
    }
    
    fun getAccountName(email: String): String? {
        return settingsManager.getAccountName(email)
    }
    
    fun removeAccountEmail(email: String) {
        settingsManager.removeAccountEmail(email)
        settingsManager.setAccountSyncEnabled(email, true)
        val revoked = otpPrefs.getStringSet("revoked_accounts", mutableSetOf())?.toMutableSet() ?: mutableSetOf()
        if (revoked.remove(email)) {
            otpPrefs.edit().putStringSet("revoked_accounts", revoked).apply()
        }
        _revokedAccounts.value = revoked.toSet()

        _accounts.value = settingsManager.getConnectedAccounts()
        _disabledSyncAccounts.value = settingsManager.getDisabledSyncAccounts()
        _isConfigured.value = settingsManager.isConfigured()
        checkForegroundServiceStatePublic()
        updateFirebaseAccountName()
    }
    
    fun getManualUserName(): String? {
        return settingsManager.getManualUserName()
    }
    
    fun setManualUserName(name: String) {
        settingsManager.setManualUserName(name)
        updateFirebaseAccountName()
    }

    private fun updateFirebaseAccountName() {
        val firstAccount = _accounts.value.firstOrNull()
        val accountName = getManualUserName() ?: firstAccount?.let { getAccountName(it) }
        val uuids = settingsManager.getLinkedDevicesMetadata().map { it.id }
        if (uuids.isNotEmpty()) {
            viewModelScope.launch {
                firebaseManager.updateAccountName(uuids, accountName)
            }
        }
    }

    fun setAccountSyncEnabled(email: String, enabled: Boolean) {
        settingsManager.setAccountSyncEnabled(email, enabled)
        _disabledSyncAccounts.value = settingsManager.getDisabledSyncAccounts()
        checkForegroundServiceStatePublic()
    }

    fun setBiometricEnabled(enabled: Boolean) {
        settingsManager.setBiometricLockEnabled(enabled)
        _isBiometricEnabled.value = enabled
    }


    fun setSyncEnabled(enabled: Boolean) {
        settingsManager.setSyncEnabled(enabled)
        _isSyncEnabled.value = enabled
        checkForegroundServiceStatePublic()
    }
    
    private val _isInstantSyncEnabled = MutableStateFlow(settingsManager.isInstantSyncEnabled())
    val isInstantSyncEnabled: StateFlow<Boolean> = _isInstantSyncEnabled.asStateFlow()
    
    fun setInstantSyncEnabled(enabled: Boolean) {
        settingsManager.setInstantSyncEnabled(enabled)
        _isInstantSyncEnabled.value = enabled
    }
    
    private val _isClipboardCopyEnabled = MutableStateFlow(settingsManager.isClipboardCopyEnabled())
    val isClipboardCopyEnabled: StateFlow<Boolean> = _isClipboardCopyEnabled.asStateFlow()
    
    fun setClipboardCopyEnabled(enabled: Boolean) {
        settingsManager.setClipboardCopyEnabled(enabled)
        _isClipboardCopyEnabled.value = enabled
    }

    private val _isBackendSyncEnabled = MutableStateFlow(settingsManager.isBackendSyncEnabled())
    val isBackendSyncEnabled: StateFlow<Boolean> = _isBackendSyncEnabled.asStateFlow()

    fun setBackendSyncEnabled(enabled: Boolean) {
        settingsManager.setBackendSyncEnabled(enabled)
        _isBackendSyncEnabled.value = enabled
    }

    fun setNotificationOnlyMode(enabled: Boolean) {
        settingsManager.setNotificationOnlyModeEnabled(enabled)
        _isNotificationOnlyMode.value = enabled
        _isConfigured.value = settingsManager.isConfigured()
        checkForegroundServiceStatePublic()
    }

    
    fun checkForegroundServiceStatePublic() {
        val enabled = _isSyncEnabled.value
        val uuids = settingsManager.getAllLinkedDeviceKeys().keys.toList()

        viewModelScope.launch(kotlinx.coroutines.NonCancellable) {
            if (uuids.isNotEmpty()) {
                firebaseManager.updateSyncState(uuids, enabled)
            }
        }

        if (enabled) {
            com.opensourcebhaiya.otpsync.service.ServiceHelper.startForegroundService(context)
        }
    }
    
    val appOpenCount: Int get() = settingsManager.getAppOpenCount()

    fun setHasSeenOnboarding(hasSeen: Boolean) {
        settingsManager.setHasSeenOnboarding(hasSeen)
        _hasSeenOnboarding.value = hasSeen
        if (hasSeen) {
            com.opensourcebhaiya.otpsync.utils.OnboardingNotifier.cancelOnboardingReminders(context)
        } else {
            com.opensourcebhaiya.otpsync.utils.OnboardingNotifier.scheduleIdleOnboardingReminder(context)
        }
    }

    fun clearConfig() {
        settingsManager.clearConfig()
        _isConfigured.value = false
        _accounts.value = emptyList()
    }

    fun deleteAllUserData(onComplete: () -> Unit) {
        val linkedUuids = settingsManager.getLinkedDeviceUuids().toList()
        deviceListeners.forEach { (uuid, listener) ->
            try { firebaseManager.devicesRef.child(uuid).removeEventListener(listener) } catch (_: Exception) {}
        }
        deviceListeners.clear()
        cachedLastSeenMs.clear()
        cachedLastActiveMs.clear()
        lastAdvanceRealtimeMs.clear()
        lastPingSentRealtimeMs.clear()
        cachedRemoteStatus.clear()
        failedLinkWrites.clear()
        pendingLinkWrites.clear()

        viewModelScope.launch(kotlinx.coroutines.NonCancellable + kotlinx.coroutines.Dispatchers.IO) {
            try {
                for (uuid in linkedUuids) {
                    try {
                        firebaseManager.terminateAndDeleteDevice(uuid)
                    } catch (_: Exception) {}
                }
                try { repository.deleteAllOtps() } catch (_: Exception) {}
                try { com.opensourcebhaiya.otpsync.utils.OtpCache.clearAll() } catch (_: Exception) {}
                try { com.opensourcebhaiya.otpsync.utils.OtpPipelineTracker.clear() } catch (_: Exception) {}
                try { com.opensourcebhaiya.otpsync.utils.FileLogger.clearLog(context) } catch (_: Exception) {}
                try { com.opensourcebhaiya.otpsync.utils.OfflineOtpSyncManager.cancelRetries(context) } catch (_: Exception) {}
                try { settingsManager.wipeAllData(context) } catch (_: Exception) {}
                firebaseManager.clearAuthAndDeviceCache()
                try {
                    val user = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
                    if (user != null) {
                        kotlinx.coroutines.withTimeoutOrNull(3000) {
                            user.delete().await()
                        }
                    }
                    com.google.firebase.auth.FirebaseAuth.getInstance().signOut()
                } catch (_: Exception) {
                    try { com.google.firebase.auth.FirebaseAuth.getInstance().signOut() } catch (_: Exception) {}
                }
                firebaseManager.clearAuthAndDeviceCache()
                try {
                    com.opensourcebhaiya.otpsync.AppState.permissionPromptSnoozeUntilMs = 0L
                } catch (_: Exception) {}
                com.opensourcebhaiya.otpsync.utils.OnboardingNotifier.cancelOnboardingReminders(context)
                com.opensourcebhaiya.otpsync.utils.OnboardingNotifier.scheduleIdleOnboardingReminder(context)
            } finally {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    _linkedDevices.value = emptyList()
                    _appLanguage.value = com.opensourcebhaiya.otpsync.data.AppLanguage.EN
                    _userPhoneNumber.value = ""
                    _revokedAccounts.value = emptySet()
                    _systemErrors.value = emptyList()
                    _disabledSyncAccounts.value = emptySet()
                    _isInstantSyncEnabled.value = true
                    _isClipboardCopyEnabled.value = true
                    _isBackendSyncEnabled.value = false
                    _isBiometricEnabled.value = false
                    _isSyncEnabled.value = false
                    _hasSeenOnboarding.value = false
                    _isConfigured.value = false
                    _accounts.value = emptyList()
                    onComplete()
                }
                // Pre-mint fresh anonymous UID asynchronously after navigation so dialog never stalls
                viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    firebaseManager.ensureAuthUid(forceRefreshToken = true)
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        try {
            otpPrefs.unregisterOnSharedPreferenceChangeListener(otpPrefListener)
        } catch (_: Exception) {}
        try {
            settingsManager.unregisterPrefsListener(securePrefListener)
        } catch (_: Exception) {}
        deviceListeners.forEach { (uuid, listener) ->
            try {
                firebaseManager.devicesRef.child(uuid).removeEventListener(listener)
            } catch (_: Exception) {}
        }
        deviceListeners.clear()
        cachedLastSeenMs.clear()
        cachedLastActiveMs.clear()
        lastAdvanceRealtimeMs.clear()
        cachedRemoteStatus.clear()
    }

    class Factory(
        private val context: android.content.Context,
        private val repository: OtpRepository,
        private val settingsManager: SettingsManager,
        private val firebaseManager: FirebaseManager
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(SettingsViewModel::class.java)) {
                return SettingsViewModel(context, repository, settingsManager, firebaseManager) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class")
        }
    }
}

