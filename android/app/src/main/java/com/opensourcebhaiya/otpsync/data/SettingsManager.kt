package com.opensourcebhaiya.otpsync.data

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Manages secure storage of the connected Google Account email.
 */
class SettingsManager(context: Context) {

    private val sharedPreferences: android.content.SharedPreferences = getOrCreatePrefs(context.applicationContext ?: context)
    
    fun clearConfig() {
        sharedPreferences.edit()
            .remove(KEY_CONNECTED_ACCOUNTS)
            .remove("connected_accounts_list")
            .apply()
    }
    
    fun incrementAppOpenCount() {
        val current = sharedPreferences.getInt("app_open_count", 0)
        sharedPreferences.edit().putInt("app_open_count", current + 1).apply()
    }
    
    fun getAppOpenCount(): Int {
        return sharedPreferences.getInt("app_open_count", 0)
    }

    fun addAccountEmail(email: String) {
        val accounts = getConnectedAccounts().toMutableList()
        if (!accounts.contains(email)) {
            accounts.add(email)
            sharedPreferences.edit()
                .putString("connected_accounts_list", accounts.joinToString(","))
                .putLong("account_enabled_time_$email", System.currentTimeMillis())
                .apply()
        }
    }

    fun removeAccountEmail(email: String) {
        val accounts = getConnectedAccounts().toMutableList()
        accounts.remove(email)
        sharedPreferences.edit()
            .putString("connected_accounts_list", accounts.joinToString(","))
            .remove("account_name_$email")
            .remove("refresh_token_$email")
            .remove("access_token_$email")
            .remove("access_token_expiry_$email")
            .remove("account_enabled_time_$email")
            .apply()
    }

    fun getConnectedAccounts(): List<String> {
        val listString = sharedPreferences.getString("connected_accounts_list", null)
        if (listString != null) {
            return if (listString.isEmpty()) emptyList() else listString.split(",")
        }
        
        // Migration from old StringSet
        val oldSet = sharedPreferences.getStringSet(KEY_CONNECTED_ACCOUNTS, null)
        if (oldSet != null) {
            val list = oldSet.toList()
            sharedPreferences.edit()
                .putString("connected_accounts_list", list.joinToString(","))
                .remove(KEY_CONNECTED_ACCOUNTS)
                .apply()
            return list
        }
        
        return emptyList()
    }
    
    fun setAccountName(email: String, name: String?) {
        if (name != null) {
            sharedPreferences.edit().putString("account_name_$email", name).apply()
        }
    }
    
    fun getAccountName(email: String): String? {
        return sharedPreferences.getString("account_name_$email", null)
    }
    
    fun setManualUserName(name: String) {
        sharedPreferences.edit().putString("manual_user_name", name).apply()
    }
    
    fun getManualUserName(): String? {
        return sharedPreferences.getString("manual_user_name", null)
    }
    
    fun setRefreshToken(email: String, token: String?) {
        if (token != null) {
            sharedPreferences.edit().putString("refresh_token_$email", token).apply()
        } else {
            sharedPreferences.edit().remove("refresh_token_$email").apply()
        }
    }
    
    fun getRefreshToken(email: String): String? {
        return sharedPreferences.getString("refresh_token_$email", null)
    }

    fun setAccessToken(email: String, token: String?, expiresInSeconds: Long = 3600L) {
        val editor = sharedPreferences.edit()
        if (token != null) {
            editor.putString("access_token_$email", token)
            // Expire 5 minutes early as a buffer
            val bufferSeconds = if (expiresInSeconds > 300) 300L else 0L
            val expiryMs = System.currentTimeMillis() + ((expiresInSeconds - bufferSeconds) * 1000L)
            editor.putLong("access_token_expiry_$email", expiryMs)
        } else {
            editor.remove("access_token_$email")
            editor.remove("access_token_expiry_$email")
        }
        editor.apply()
    }



    fun getAccessToken(email: String): String? {
        val token = sharedPreferences.getString("access_token_$email", null) ?: return null
        val expiry = sharedPreferences.getLong("access_token_expiry_$email", 0L)
        if (System.currentTimeMillis() >= expiry) {
            return null // Token expired
        }
        return token
    }
    
    fun getDisabledSyncAccounts(): Set<String> {
        return sharedPreferences.getStringSet(KEY_DISABLED_SYNC_ACCOUNTS, emptySet()) ?: emptySet()
    }
    
    fun setAccountSyncEnabled(email: String, enabled: Boolean) {
        val disabled = getDisabledSyncAccounts().toMutableSet()
        val editor = sharedPreferences.edit()
        if (enabled) {
            disabled.remove(email)
            // Reset the timestamp so we don't fetch OTPs from when it was disabled
            editor.putLong("account_enabled_time_$email", System.currentTimeMillis())
        } else {
            disabled.add(email)
        }
        editor.putStringSet(KEY_DISABLED_SYNC_ACCOUNTS, disabled).apply()
    }

    fun getAccountEnabledTime(email: String): Long {
        // Return the recorded time, or 0 if not found (legacy fallback)
        return sharedPreferences.getLong("account_enabled_time_$email", 0L)
    }

    fun isConfigured(): Boolean {
        // In notification-only mode, the app is always configured as long as it's been set up
        return hasSeenOnboarding()
    }

    fun isBiometricLockEnabled(): Boolean {
        return sharedPreferences.getBoolean(KEY_BIOMETRIC_LOCK, false)
    }

    fun setBiometricLockEnabled(enabled: Boolean) {
        sharedPreferences.edit().putBoolean(KEY_BIOMETRIC_LOCK, enabled).apply()
    }

    fun isSyncEnabled(): Boolean {
        if (sharedPreferences.getBoolean("user_manually_paused", false)) {
            return false
        }
        return sharedPreferences.getBoolean(KEY_SYNC_ENABLED, true)
    }

    fun setSyncEnabled(enabled: Boolean) {
        sharedPreferences.edit()
            .putBoolean(KEY_SYNC_ENABLED, enabled)
            .putBoolean("user_manually_paused", !enabled)
            .apply()
    }

    fun hasSeenOnboarding(): Boolean {
        return sharedPreferences.getBoolean(KEY_HAS_SEEN_ONBOARDING, false)
    }

    fun setHasSeenOnboarding(hasSeen: Boolean) {
        sharedPreferences.edit().putBoolean(KEY_HAS_SEEN_ONBOARDING, hasSeen).apply()
    }

    fun isInstantSyncEnabled(): Boolean {
        return sharedPreferences.getBoolean("instant_sync_enabled", true)
    }

    fun setInstantSyncEnabled(enabled: Boolean) {
        val editor = sharedPreferences.edit().putBoolean("instant_sync_enabled", enabled)
        if (enabled) {
            editor.putLong("instant_sync_enabled_time", System.currentTimeMillis())
        }
        editor.apply()
    }
    
    fun getInstantSyncEnabledTime(): Long {
        return sharedPreferences.getLong("instant_sync_enabled_time", 0L)
    }
    
    fun isClipboardCopyEnabled(): Boolean {
        return sharedPreferences.getBoolean("clipboard_copy_enabled", true)
    }

    fun setClipboardCopyEnabled(enabled: Boolean) {
        sharedPreferences.edit().putBoolean("clipboard_copy_enabled", enabled).apply()
    }

    fun isBackendSyncEnabled(): Boolean {
        return sharedPreferences.getBoolean("backend_sync_enabled", true)
    }

    fun setBackendSyncEnabled(enabled: Boolean) {
        sharedPreferences.edit().putBoolean("backend_sync_enabled", enabled).apply()
    }
    
    fun isNotificationOnlyModeEnabled(): Boolean {
        // Always true — we are pure notification mode now
        return true
    }

    fun setNotificationOnlyModeEnabled(enabled: Boolean) {
        // No-op — always notification only mode
    }
    
    // ── Linked Devices (PCs) ───────────────────────────────────────────────

    fun addLinkedDeviceKey(uuid: String, keyBase64: String, name: String, browser: String, dateLinked: String) {
        val uuids = getLinkedDeviceUuids().toMutableSet()
        uuids.add(uuid)
        val now = System.currentTimeMillis()
        sharedPreferences.edit()
            .putStringSet(KEY_LINKED_DEVICE_UUIDS, uuids)
            .putString("device_key_$uuid", keyBase64)
            .putString("device_name_$uuid", name)
            .putString("device_browser_$uuid", browser)
            .putString("device_date_$uuid", dateLinked)
            .putString("device_status_$uuid", "active")
            .putLong("device_last_seen_$uuid", now)
            .putLong("device_last_active_$uuid", now)
            .putBoolean("device_is_idle_$uuid", false)
            .putBoolean("device_sync_enabled_$uuid", true)
            .putLong("device_online_since_$uuid", now)
            .putLong("device_added_at_$uuid", now)
            .apply()
    }

    fun removeLinkedDeviceKey(uuid: String) {
        val uuids = getLinkedDeviceUuids().toMutableSet()
        uuids.remove(uuid)
        sharedPreferences.edit()
            .putStringSet(KEY_LINKED_DEVICE_UUIDS, uuids)
            .remove("device_key_$uuid")
            .remove("device_name_$uuid")
            .remove("device_browser_$uuid")
            .remove("device_date_$uuid")
            .remove("device_status_$uuid")
            .remove("device_last_otp_time_$uuid")
            .remove("device_last_seen_$uuid")
            .remove("device_last_active_$uuid")
            .remove("device_is_idle_$uuid")
            .remove("device_sync_enabled_$uuid")
            .remove("device_online_since_$uuid")
            .remove("device_added_at_$uuid")
            .apply()
    }

    fun updateLinkedDeviceStatus(uuid: String, status: String) {
        val editor = sharedPreferences.edit().putString("device_status_$uuid", status)
        if (status == "inactive") {
            editor.remove("device_online_since_$uuid")
        }
        editor.apply()
    }

    fun updateLinkedDevicePresence(
        uuid: String,
        status: String,
        lastSeenMs: Long,
        lastActiveMs: Long,
        isIdle: Boolean,
        syncEnabled: Boolean,
        name: String? = null,
        lastOtpTime: String? = null
    ) {
        val prevStatus = sharedPreferences.getString("device_status_$uuid", "inactive")
        val prevOnlineSince = sharedPreferences.getLong("device_online_since_$uuid", 0L)
        val editor = sharedPreferences.edit()
            .putString("device_status_$uuid", status)
            .putBoolean("device_is_idle_$uuid", isIdle)
            .putBoolean("device_sync_enabled_$uuid", syncEnabled)
        if (status == "active") {
            if (prevStatus != "active" || prevOnlineSince <= 0L) {
                editor.putLong("device_online_since_$uuid", System.currentTimeMillis())
            }
        } else if (status == "inactive" || status == "terminated") {
            editor.remove("device_online_since_$uuid")
        }
        if (lastSeenMs > 0L) editor.putLong("device_last_seen_$uuid", lastSeenMs)
        if (lastActiveMs > 0L) editor.putLong("device_last_active_$uuid", lastActiveMs)
        if (name != null) editor.putString("device_name_$uuid", name)
        if (lastOtpTime != null) editor.putString("device_last_otp_time_$uuid", lastOtpTime)
        editor.apply()
    }
    
    fun updateLinkedDeviceName(uuid: String, name: String) {
        sharedPreferences.edit().putString("device_name_$uuid", name).apply()
    }
    
    fun updateLinkedDeviceLastOtpTime(uuid: String, time: String) {
        sharedPreferences.edit().putString("device_last_otp_time_$uuid", time).apply()
    }

    fun registerPrefsListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener) {
        sharedPreferences.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterPrefsListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener) {
        sharedPreferences.unregisterOnSharedPreferenceChangeListener(listener)
    }

    fun recordExtractionOutcome(extracted: Boolean) {
        val attempts = sharedPreferences.getInt("otp_eval_attempts", 0) + 1
        val successes = sharedPreferences.getInt("otp_eval_successes", 0) + if (extracted) 1 else 0
        sharedPreferences.edit()
            .putInt("otp_eval_attempts", attempts)
            .putInt("otp_eval_successes", successes)
            .apply()
    }

    fun getRealSuccessRateFormatted(totalCapturedInDb: Int): String {
        val attempts = sharedPreferences.getInt("otp_eval_attempts", 0)
        val successes = sharedPreferences.getInt("otp_eval_successes", 0)
        if (attempts <= 0) {
            return if (totalCapturedInDb > 0) "100%" else "—"
        }
        val pct = ((successes.toDouble() / attempts.toDouble()) * 100.0).coerceIn(0.0, 100.0)
        val rounded = kotlin.math.round(pct * 10.0) / 10.0
        return if (rounded % 1.0 == 0.0) "${rounded.toInt()}%" else "${rounded}%"
    }

    fun getLinkedDeviceName(uuid: String): String {
        val customName = sharedPreferences.getString("device_name_$uuid", null)?.trim()
        if (!customName.isNullOrEmpty()) return customName
        val browser = sharedPreferences.getString("device_browser_$uuid", null)?.trim()
        if (!browser.isNullOrEmpty()) return "$browser PC"
        return "Linked PC"
    }

    fun getLinkedDeviceUuids(): Set<String> {
        return sharedPreferences.getStringSet(KEY_LINKED_DEVICE_UUIDS, emptySet()) ?: emptySet()
    }

    fun getAllLinkedDeviceKeys(): Map<String, String> {
        val uuids = getLinkedDeviceUuids()
        val keys = mutableMapOf<String, String>()
        for (uuid in uuids) {
            // Only return keys for active devices
            val status = sharedPreferences.getString("device_status_$uuid", "active")
            if (status != "terminated") {
                val key = sharedPreferences.getString("device_key_$uuid", null)
                if (key != null) {
                    keys[uuid] = key
                }
            }
        }
        return keys
    }

    fun getLinkedDevicesMetadata(): List<com.opensourcebhaiya.otpsync.ui.LinkedDevice> {
        val uuids = getLinkedDeviceUuids().sortedBy { uuid ->
            sharedPreferences.getLong("device_added_at_$uuid", 0L)
        }
        val devices = mutableListOf<com.opensourcebhaiya.otpsync.ui.LinkedDevice>()
        for (uuid in uuids) {
            val name = sharedPreferences.getString("device_name_$uuid", "Unknown PC") ?: "Unknown PC"
            val browser = sharedPreferences.getString("device_browser_$uuid", "Chrome") ?: "Chrome"
            val date = sharedPreferences.getString("device_date_$uuid", "") ?: ""
            val status = sharedPreferences.getString("device_status_$uuid", "inactive") ?: "inactive"
            val lastOtp = sharedPreferences.getString("device_last_otp_time_$uuid", null)
            val lastSeenMs = sharedPreferences.getLong("device_last_seen_$uuid", 0L)
            val lastActiveMs = sharedPreferences.getLong("device_last_active_$uuid", 0L)
            val isIdle = sharedPreferences.getBoolean("device_is_idle_$uuid", false)
            val syncEnabled = sharedPreferences.getBoolean("device_sync_enabled_$uuid", true)
            val onlineSinceMs = sharedPreferences.getLong("device_online_since_$uuid", 0L)
            devices.add(
                com.opensourcebhaiya.otpsync.ui.LinkedDevice(
                    id = uuid,
                    name = name,
                    browser = browser,
                    dateLinked = date,
                    status = status,
                    lastOtpCapturedTime = lastOtp,
                    lastSeenMs = lastSeenMs,
                    lastActiveMs = lastActiveMs,
                    isIdle = isIdle,
                    syncEnabled = syncEnabled,
                    onlineSinceMs = onlineSinceMs
                )
            )
        }
        return devices
    }

        fun getAppLanguage(): AppLanguage {
            val code = sharedPreferences.getString("app_language_code", "en")
            return AppLanguage.fromCode(code)
        }

        fun setAppLanguage(lang: AppLanguage) {
            sharedPreferences.edit().putString("app_language_code", lang.code).apply()
        }

        fun getUserPhoneNumber(): String? {
            return sharedPreferences.getString("user_phone_number", null)
        }

        fun setUserPhoneNumber(phone: String) {
            sharedPreferences.edit().putString("user_phone_number", phone).apply()
        }

        fun getOfflineOtpQueueJson(): String {
            return sharedPreferences.getString("offline_otp_queue_json", "") ?: ""
        }

        fun setOfflineOtpQueueJson(json: String) {
            if (json.isEmpty()) {
                sharedPreferences.edit().remove("offline_otp_queue_json").apply()
            } else {
                sharedPreferences.edit().putString("offline_otp_queue_json", json).apply()
            }
        }

        fun wipeAllData(appContext: Context) {
            try {
                // Clear entries via EncryptedSharedPreferences so Tink keysets in secure_otp_prefs remain intact
                sharedPreferences.edit().clear().commit()
            } catch (_: Exception) {}
            listOf("secure_otp_prefs_fallback", "otp_prefs", "otp_sync_prefs", "crash_logs").forEach { name ->
                try {
                    appContext.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
                } catch (_: Exception) {}
            }
        }

    companion object {
        @Volatile
        private var cachedPrefs: android.content.SharedPreferences? = null

        private fun getOrCreatePrefs(appContext: Context): android.content.SharedPreferences {
            return cachedPrefs ?: synchronized(this) {
                cachedPrefs ?: try {
                    val masterKey = MasterKey.Builder(appContext)
                        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                        .build()
                    try {
                        EncryptedSharedPreferences.create(
                            appContext,
                            "secure_otp_prefs",
                            masterKey,
                            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                        )
                    } catch (e: Exception) {
                        appContext.getSharedPreferences("secure_otp_prefs", Context.MODE_PRIVATE).edit().clear().commit()
                        EncryptedSharedPreferences.create(
                            appContext,
                            "secure_otp_prefs",
                            masterKey,
                            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                        )
                    }
                } catch (e: Exception) {
                    appContext.getSharedPreferences("secure_otp_prefs_fallback", Context.MODE_PRIVATE)
                }.also { cachedPrefs = it }
            }
        }

        private const val KEY_CONNECTED_ACCOUNTS = "connected_accounts"
        private const val KEY_DISABLED_SYNC_ACCOUNTS = "disabled_sync_accounts"
        private const val KEY_BIOMETRIC_LOCK = "biometric_lock"
        private const val KEY_SYNC_ENABLED = "sync_enabled"
        private const val KEY_HAS_SEEN_ONBOARDING = "has_seen_onboarding"
        private const val KEY_AUTO_STOP_DELAY = "auto_stop_delay"
        private const val KEY_LINKED_DEVICE_UUIDS = "linked_device_uuids"
    }
}
