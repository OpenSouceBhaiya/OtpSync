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
        // Broadcast language update to all linked devices in Firebase
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val uuids = settingsManager.getLinkedDeviceUuids()
            for (uuid in uuids) {
                firebaseManager.updateDeviceLanguage(uuid, lang.code)
            }
        }
    }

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

    private val deviceListeners = mutableMapOf<String, com.google.firebase.database.ValueEventListener>()
    private val pendingLinkWrites = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val cachedLastSeenMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val cachedRemoteStatus = java.util.concurrent.ConcurrentHashMap<String, String>()

    private val prefListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { sharedPreferences, key ->
        if (key == "revoked_accounts") {
            _revokedAccounts.value = sharedPreferences.getStringSet("revoked_accounts", emptySet())?.toSet() ?: emptySet()
        } else if (key == "system_errors") {
            _systemErrors.value = parseSystemErrors(sharedPreferences.getString("system_errors", "[]"))
        }
    }

    init {
        otpPrefs.registerOnSharedPreferenceChangeListener(prefListener)
        checkForegroundServiceStatePublic()
        updateFirebaseAccountName()

        // Local deadline ticker: check cached heartbeat timestamps every 4s without redundant Firebase get() traffic
        viewModelScope.launch {
            while (kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive == true) {
                kotlinx.coroutines.delay(4000)
                val currentDevices = settingsManager.getLinkedDevicesMetadata()
                val nowTime = FirebaseManager.getServerNow()
                var changed = false
                for (dev in currentDevices) {
                    val uuid = dev.id
                    val lastSeen = cachedLastSeenMs[uuid] ?: continue
                    val remoteSt = cachedRemoteStatus[uuid] ?: dev.status
                    val isAlive = com.opensourcebhaiya.otpsync.data.OtpTargetRouter.isWithinWindow(
                        nowTime, lastSeen, FirebaseManager.PC_ONLINE_THRESHOLD_MS
                    ) && remoteSt == "active"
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

        // Sign in anonymously first so RTDB rules (auth != null) permit device listeners cleanly
        viewModelScope.launch {
            firebaseManager.ensureAuthUid()
            refreshLinkedDevices()
        }
    }

    private fun handleDeviceSnapshot(uuid: String, snapshot: com.google.firebase.database.DataSnapshot) {
        try {
            if (!snapshot.exists()) {
                cachedLastSeenMs.remove(uuid)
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
            if (lastSeen > 0L) {
                cachedLastSeenMs[uuid] = lastSeen
            }
            if (status != null) {
                cachedRemoteStatus[uuid] = status
            }

            val now = FirebaseManager.getServerNow()
            val isOnline = com.opensourcebhaiya.otpsync.data.OtpTargetRouter.isWithinWindow(
                now, lastSeen, FirebaseManager.PC_ONLINE_THRESHOLD_MS
            ) && status == "active"

            val finalStatus = when {
                status == "terminated" -> "terminated"
                isOnline -> "active"
                else -> "inactive"
            }

            if (finalStatus == "terminated") {
                settingsManager.updateLinkedDeviceStatus(uuid, "terminated")
                refreshLinkedDevices()
                return
            }

            settingsManager.updateLinkedDeviceStatus(uuid, finalStatus)
            if (name != null) {
                settingsManager.updateLinkedDeviceName(uuid, name)
            }
            if (lastOtp != null) {
                settingsManager.updateLinkedDeviceLastOtpTime(uuid, lastOtp)
            }
            val currentDevices = settingsManager.getLinkedDevicesMetadata()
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
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                com.opensourcebhaiya.otpsync.utils.ToastManager.show(context, "Session for '$names' was securely terminated. Please link again.", android.widget.Toast.LENGTH_LONG)
            }
            terminatedDevices.forEach { 
                settingsManager.removeLinkedDeviceKey(it.id)
                deviceListeners[it.id]?.let { listener ->
                    firebaseManager.devicesRef.child(it.id).removeEventListener(listener)
                    deviceListeners.remove(it.id)
                }
                firebaseManager.devicesRef.child(it.id).removeValue()
                firebaseManager.otpsRef.child(it.id).removeValue()
            }
            checkForegroundServiceStatePublic()
        }
        
        val newDevices = allDevices.filter { it.status != "terminated" }
        _linkedDevices.value = newDevices
        
        val uuids = newDevices.map { it.id }
        for (uuid in uuids) {
            if (!deviceListeners.containsKey(uuid) && !pendingLinkWrites.contains(uuid)) {
                val listener = object : com.google.firebase.database.ValueEventListener {
                    override fun onDataChange(snapshot: com.google.firebase.database.DataSnapshot) {
                        handleDeviceSnapshot(uuid, snapshot)
                    }
                    override fun onCancelled(error: com.google.firebase.database.DatabaseError) {
                        deviceListeners.remove(uuid)
                        android.util.Log.w("SettingsViewModel", "Listener cancelled for $uuid: ${error.message}")
                        viewModelScope.launch {
                            kotlinx.coroutines.delay(1500)
                            if (settingsManager.getLinkedDeviceUuids().contains(uuid) && !deviceListeners.containsKey(uuid)) {
                                firebaseManager.ensureAuthUid()
                                refreshLinkedDevices()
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
        pendingLinkWrites.add(uuid)
        cachedLastSeenMs[uuid] = FirebaseManager.getServerNow()
        cachedRemoteStatus[uuid] = "active"
        settingsManager.addLinkedDeviceKey(uuid, keyBase64, pcName, browser, dateLinked)
        refreshLinkedDevices()

        // Write dateLinked + pairing UIDs + lastSeen to Firebase using viewModelScope — lifecycle-safe
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val manualName = settingsManager.getManualUserName()
                val currentLang = settingsManager.getAppLanguage().code
                firebaseManager.linkDeviceMetadata(uuid, pcName, browser, manualName, currentLang, extUid)
                cachedLastSeenMs[uuid] = FirebaseManager.getServerNow()
                cachedRemoteStatus[uuid] = "active"
                checkForegroundServiceStatePublic()
                android.util.Log.d("SettingsViewModel", "linkDevice: Firebase write complete for uuid=$uuid")
            } catch (e: Exception) {
                android.util.Log.e("SettingsViewModel", "linkDevice: Firebase write FAILED for uuid=$uuid", e)
            } finally {
                pendingLinkWrites.remove(uuid)
                viewModelScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                    refreshLinkedDevices()
                }
            }
        }
    }

    fun unlinkLinkedDevice(uuid: String) {
        // Fully remove from local storage so list stays clean immediately
        settingsManager.removeLinkedDeviceKey(uuid)
        deviceListeners[uuid]?.let { listener ->
            firebaseManager.devicesRef.child(uuid).removeEventListener(listener)
            deviceListeners.remove(uuid)
        }
        refreshLinkedDevices()
        checkForegroundServiceStatePublic()

        viewModelScope.launch(kotlinx.coroutines.NonCancellable) {
            try {
                firebaseManager.ensureAuthUid()
                // Mark as terminated in Firebase so the extension knows immediately
                val updates = mapOf<String, Any>(
                    "status" to "terminated",
                    "syncEnabled" to false
                )
                firebaseManager.devicesRef.child(uuid).updateChildren(updates).await()
                // Give Firebase a moment, then delete the node entirely
                kotlinx.coroutines.delay(1500)
                firebaseManager.devicesRef.child(uuid).removeValue().await()
                firebaseManager.otpsRef.child(uuid).removeValue().await()
            } catch (e: Exception) {
                // Ignore if it fails due to network
            }
        }
    }
    
    fun renameLinkedDevice(uuid: String, newName: String) {
        settingsManager.updateLinkedDeviceName(uuid, newName)
        viewModelScope.launch {
            try {
                firebaseManager.ensureAuthUid()
                firebaseManager.devicesRef.child(uuid).child("name").setValue(newName).await()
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
        // In notification-only mode, the app is always "active" if sync is enabled
        val status = if (!enabled) "paused" else "active"

        viewModelScope.launch {
            val uuids = _linkedDevices.value.map { it.id }
            if (uuids.isNotEmpty()) {
                firebaseManager.updateSyncState(uuids, status == "active", status)
            }
        }

        if (status == "active") {
            com.opensourcebhaiya.otpsync.service.ServiceHelper.startForegroundService(context)
        } else {
            com.opensourcebhaiya.otpsync.service.ServiceHelper.stopForegroundService(context)
        }
    }
    
    val appOpenCount: Int get() = settingsManager.getAppOpenCount()

    fun setHasSeenOnboarding(hasSeen: Boolean) {
        settingsManager.setHasSeenOnboarding(hasSeen)
        _hasSeenOnboarding.value = hasSeen
    }

    fun clearConfig() {
        settingsManager.clearConfig()
        _isConfigured.value = false
        _accounts.value = emptyList()
    }

    override fun onCleared() {
        super.onCleared()
        try {
            otpPrefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        } catch (_: Exception) {}
        deviceListeners.forEach { (uuid, listener) ->
            try {
                firebaseManager.devicesRef.child(uuid).removeEventListener(listener)
            } catch (_: Exception) {}
        }
        deviceListeners.clear()
        cachedLastSeenMs.clear()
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

