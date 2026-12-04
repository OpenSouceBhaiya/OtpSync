package com.opensourcebhaiya.otpsync.data

import android.util.Base64
import android.util.Log
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import com.opensourcebhaiya.otpsync.utils.safeBoolean
import com.opensourcebhaiya.otpsync.utils.safeLong
import com.opensourcebhaiya.otpsync.utils.safeString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class FirebaseManager {
    companion object {
        const val PC_ONLINE_THRESHOLD_MS = OtpTargetRouter.PC_ONLINE_THRESHOLD_MS
        const val FRESH_INTENT_THRESHOLD_MS = OtpTargetRouter.FRESH_INTENT_THRESHOLD_MS
        private const val RTDB_BASE_URL = "https://otpsync-adf52-default-rtdb.asia-southeast1.firebasedatabase.app"
        private val UUID_SAFE_REGEX = Regex("^[a-zA-Z0-9_-]{10,64}$")

        @Volatile
        var serverTimeOffsetMs: Long = 0L
            private set

        @Volatile
        private var offsetListenerRegistered = false

        private val httpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(2500, TimeUnit.MILLISECONDS)
                .readTimeout(2500, TimeUnit.MILLISECONDS)
                .writeTimeout(2500, TimeUnit.MILLISECONDS)
                .build()
        }

        fun getServerNow(): Long = System.currentTimeMillis() + serverTimeOffsetMs

        fun updateOffsetFromHttpDate(dateHeader: String?) {
            if (dateHeader.isNullOrBlank()) return
            try {
                val rfcFormat = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)
                val serverDate = rfcFormat.parse(dateHeader)
                if (serverDate != null) {
                    serverTimeOffsetMs = serverDate.time - System.currentTimeMillis()
                }
            } catch (_: Exception) {}
        }
    }

    private val managerScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val database = FirebaseDatabase.getInstance()

    val otpsRef = database.getReference("otps")
    val devicesRef = database.getReference("devices")

    private val _linkedDevices = MutableStateFlow<List<com.opensourcebhaiya.otpsync.ui.LinkedDevice>>(emptyList())
    val linkedDevices: StateFlow<List<com.opensourcebhaiya.otpsync.ui.LinkedDevice>> = _linkedDevices.asStateFlow()

    init {
        ensureServerTimeSync()
    }

    private fun ensureServerTimeSync() {
        if (offsetListenerRegistered) return
        offsetListenerRegistered = true
        try {
            database.getReference(".info/serverTimeOffset")
                .addValueEventListener(object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        val offset = snapshot.safeLong(0L)
                        if (snapshot.exists()) {
                            serverTimeOffsetMs = offset
                        }
                    }

                    override fun onCancelled(error: DatabaseError) {}
                })
        } catch (e: Exception) {
            offsetListenerRegistered = false
            Log.w("FirebaseManager", "Server time offset sync failed: ${e.message}")
        }
    }

    suspend fun removeDevice(uuid: String) {
        devicesRef.child(uuid).removeValue().await()
        otpsRef.child(uuid).removeValue().await()
    }

    suspend fun linkDeviceMetadata(uuid: String, name: String, browser: String, accountName: String? = null, language: String? = "en") {
        val dateLinked = SimpleDateFormat("MMM dd 'at' h:mm a", Locale.getDefault()).format(Date())
        val publicDeviceData = mutableMapOf<String, Any>(
            "name" to name,
            "browser" to browser,
            "dateLinked" to dateLinked,
            "status" to "active",
            "syncEnabled" to true,
            "language" to (language ?: "en")
        )
        if (accountName != null) {
            publicDeviceData["accountName"] = accountName
        }
        devicesRef.child(uuid).setValue(publicDeviceData).await()
    }

    suspend fun updateDeviceLanguage(uuid: String, language: String) {
        try {
            devicesRef.child(uuid).child("language").setValue(language).await()
        } catch (e: Exception) {
            Log.e("FirebaseManager", "Failed to update device language for $uuid", e)
        }
    }

    suspend fun updateSyncState(uuids: List<String>, isEnabled: Boolean, status: String = "active") {
        for (uuid in uuids) {
            try {
                devicesRef.child(uuid).child("syncEnabled").setValue(isEnabled).await()
                devicesRef.child(uuid).child("status").setValue(status).await()
            } catch (e: Exception) {
                Log.e("FirebaseManager", "Failed to update sync state for $uuid", e)
            }
        }
    }

    suspend fun updateAccountName(uuids: List<String>, accountName: String?) {
        for (uuid in uuids) {
            try {
                if (accountName != null) {
                    devicesRef.child(uuid).child("accountName").setValue(accountName).await()
                } else {
                    devicesRef.child(uuid).child("accountName").removeValue().await()
                }
            } catch (e: Exception) {
                Log.e("FirebaseManager", "Failed to update account name for $uuid", e)
            }
        }
    }

    /**
     * Multi-signal intelligent OTP dispatcher with cold-wake REST fast-path,
     * server-synced timestamps, and zero-leakage target selection.
     */
    suspend fun broadcastOtp(
        otpCode: String,
        sender: String,
        activeDeviceKeys: Map<String, String>,
        expiresAt: Long,
        isPhoneInteractive: Boolean = false,
        messageBody: String = ""
    ): List<String> {
        if (activeDeviceKeys.isEmpty()) return emptyList()

        val sentDeviceUuids = mutableListOf<String>()
        val brandTokens = OtpTargetRouter.extractBrandTokens(sender, messageBody)

        // Fetch device snapshots in parallel via fast HTTPS REST + Firebase SDK fallback
        val fetchedSnapshots = fetchDeviceSnapshots(activeDeviceKeys)
        val serverNow = getServerNow()
        val candidates = fetchedSnapshots.map { snapData ->
            OtpTargetRouter.evaluateCandidate(snapData, serverNow, brandTokens)
        }

        val targetsToSend = OtpTargetRouter.selectTargets(candidates, serverNow, isPhoneInteractive)

        if (targetsToSend.isEmpty()) {
            Log.d("FirebaseManager", "No qualified active PC target found (isPhoneInteractive=$isPhoneInteractive). Keeping OTP on phone.")
            return emptyList()
        }

        // Dispatch encrypted payload concurrently to selected target(s)
        coroutineScope {
            targetsToSend.map { candidate ->
                async {
                    val uuid = candidate.uuid
                    val keyBase64 = candidate.keyBase64
                    try {
                        val dispatchTime = getServerNow()
                        // Non-blocking Live Peep notification
                        devicesRef.child(uuid).child("lastPeep").setValue(dispatchTime)

                        val targetTag = if (targetsToSend.size == 1) uuid else "ALL"
                        val encryptedData = encryptAesGcm(otpCode, sender, dispatchTime, expiresAt, keyBase64, targetTag)

                        val sdkSent = withTimeoutOrNull(2000) {
                            otpsRef.child(uuid).setValue(encryptedData).await()
                            true
                        } ?: false

                        if (!sdkSent) {
                            val restSent = pushOtpViaRest(uuid, encryptedData)
                            if (!restSent) {
                                throw IllegalStateException("Both SDK and REST OTP delivery failed for $uuid")
                            }
                        }

                        synchronized(sentDeviceUuids) {
                            sentDeviceUuids.add(uuid)
                        }
                        Log.d(
                            "FirebaseManager",
                            "OTP dispatched to target PC $uuid (domainMatch=${candidate.hasDomainMatch}, recentIntent=${candidate.hasRecentIntent}, recentLogin=${candidate.hasRecentLogin}, focused=${candidate.isFocused})"
                        )

                        // Auto-expire encrypted OTP from Firebase after 30 seconds
                        managerScope.launch {
                            delay(30000)
                            try {
                                otpsRef.child(uuid).removeValue()
                            } catch (_: Exception) {}
                        }
                    } catch (e: Exception) {
                        Log.e("FirebaseManager", "Failed to dispatch OTP to $uuid", e)
                    }
                }
            }.awaitAll()
        }

        return sentDeviceUuids
    }

    private suspend fun fetchDeviceSnapshots(
        activeDeviceKeys: Map<String, String>
    ): List<OtpTargetRouter.DeviceSnapshotData> = coroutineScope {
        activeDeviceKeys.map { (uuid, key) ->
            async {
                if (!UUID_SAFE_REGEX.matches(uuid)) {
                    return@async OtpTargetRouter.DeviceSnapshotData(uuid, key, exists = false)
                }

                // Fast path: Direct HTTPS REST fetch avoids slow WebSocket cold-start delays on background SMS wakeups
                val restData = fetchDeviceViaRest(uuid, key)
                if (restData != null) {
                    return@async restData
                }

                // Fallback: Firebase SDK snapshot
                try {
                    withTimeoutOrNull(3500) {
                        val snapshot = devicesRef.child(uuid).get().await()
                        parseDataSnapshot(uuid, key, snapshot)
                    } ?: OtpTargetRouter.DeviceSnapshotData(uuid, key, exists = false)
                } catch (e: Exception) {
                    Log.w("FirebaseManager", "Device snapshot fetch failed for $uuid: ${e.message}")
                    OtpTargetRouter.DeviceSnapshotData(uuid, key, exists = false)
                }
            }
        }.awaitAll()
    }

    private suspend fun fetchDeviceViaRest(uuid: String, key: String): OtpTargetRouter.DeviceSnapshotData? =
        withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url("$RTDB_BASE_URL/devices/$uuid.json")
                    .header("Cache-Control", "no-cache")
                    .get()
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    updateOffsetFromHttpDate(response.header("Date"))
                    if (!response.isSuccessful) return@withContext null
                    val body = response.body?.string()?.trim() ?: return@withContext null
                    if (body == "null" || body.isEmpty()) {
                        return@withContext OtpTargetRouter.DeviceSnapshotData(uuid, key, exists = false)
                    }
                    val json = JSONObject(body)
                    return@withContext parseJsonSnapshot(uuid, key, json)
                }
            } catch (e: Exception) {
                Log.w("FirebaseManager", "REST fast fetch unavailable for $uuid: ${e.message}")
                null
            }
        }

    private suspend fun pushOtpViaRest(uuid: String, encryptedData: Map<String, String>): Boolean =
        withContext(Dispatchers.IO) {
            if (!UUID_SAFE_REGEX.matches(uuid)) return@withContext false
            try {
                val jsonPayload = JSONObject().apply {
                    put("iv", encryptedData["iv"] ?: "")
                    put("data", encryptedData["data"] ?: "")
                }.toString()

                val request = Request.Builder()
                    .url("$RTDB_BASE_URL/otps/$uuid.json")
                    .put(jsonPayload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    response.isSuccessful
                }
            } catch (e: Exception) {
                Log.e("FirebaseManager", "REST OTP push failed for $uuid", e)
                false
            }
        }

    private fun parseJsonSnapshot(uuid: String, key: String, json: JSONObject): OtpTargetRouter.DeviceSnapshotData {
        val openDomains = mutableListOf<String>()
        val openArr = json.opt("openDomains")
        if (openArr is JSONArray) {
            for (i in 0 until openArr.length()) {
                val item = openArr.optString(i, "")
                if (item.isNotBlank()) openDomains.add(item.lowercase())
            }
        } else if (openArr is JSONObject) {
            val keys = openArr.keys()
            while (keys.hasNext()) {
                val item = openArr.optString(keys.next(), "")
                if (item.isNotBlank()) openDomains.add(item.lowercase())
            }
        }

        val intentObj = json.optJSONObject("otpIntent")
        val loginObj = json.optJSONObject("pcLoginActive")

        return OtpTargetRouter.DeviceSnapshotData(
            uuid = uuid,
            keyBase64 = key,
            exists = true,
            status = json.optString("status", "").ifBlank { null },
            lastSeen = json.optLong("lastSeen", 0L),
            lastActive = json.optLong("lastActive", 0L),
            isIdle = json.optBoolean("isIdle", false),
            systemState = json.optString("systemState", "active").ifBlank { "active" },
            isFocused = json.optBoolean("isFocused", false),
            activeDomain = json.optString("activeDomain", "").lowercase(),
            activeTitle = json.optString("activeTitle", "").lowercase(),
            openDomains = openDomains,
            intentActive = intentObj?.optBoolean("active", false) ?: false,
            intentTs = intentObj?.optLong("ts", 0L) ?: 0L,
            intentHost = intentObj?.optString("host", "")?.lowercase() ?: "",
            intentTabHost = intentObj?.optString("tabHost", "")?.lowercase() ?: "",
            intentTitle = intentObj?.optString("title", "")?.lowercase() ?: "",
            intentTabTitle = intentObj?.optString("tabTitle", "")?.lowercase() ?: "",
            loginActive = loginObj?.optBoolean("active", false) ?: false,
            loginTs = loginObj?.optLong("ts", 0L) ?: 0L,
            loginHost = loginObj?.optString("host", "")?.lowercase() ?: "",
            loginTabHost = loginObj?.optString("tabHost", "")?.lowercase() ?: "",
            loginTitle = loginObj?.optString("title", "")?.lowercase() ?: "",
            loginTabTitle = loginObj?.optString("tabTitle", "")?.lowercase() ?: ""
        )
    }

    private fun parseDataSnapshot(uuid: String, key: String, snapshot: DataSnapshot): OtpTargetRouter.DeviceSnapshotData {
        if (!snapshot.exists()) {
            return OtpTargetRouter.DeviceSnapshotData(uuid, key, exists = false)
        }
        val intentSnap = snapshot.child("otpIntent")
        val loginSnap = snapshot.child("pcLoginActive")

        return OtpTargetRouter.DeviceSnapshotData(
            uuid = uuid,
            keyBase64 = key,
            exists = true,
            status = snapshot.child("status").safeString(),
            lastSeen = snapshot.child("lastSeen").safeLong(),
            lastActive = snapshot.child("lastActive").safeLong(),
            isIdle = snapshot.child("isIdle").safeBoolean(),
            systemState = snapshot.child("systemState").safeString() ?: "active",
            isFocused = snapshot.child("isFocused").safeBoolean(),
            activeDomain = (snapshot.child("activeDomain").safeString() ?: "").lowercase(),
            activeTitle = (snapshot.child("activeTitle").safeString() ?: "").lowercase(),
            openDomains = snapshot.child("openDomains").children.mapNotNull { it.safeString()?.lowercase() },
            intentActive = intentSnap.child("active").safeBoolean(),
            intentTs = intentSnap.child("ts").safeLong(),
            intentHost = (intentSnap.child("host").safeString() ?: "").lowercase(),
            intentTabHost = (intentSnap.child("tabHost").safeString() ?: "").lowercase(),
            intentTitle = (intentSnap.child("title").safeString() ?: "").lowercase(),
            intentTabTitle = (intentSnap.child("tabTitle").safeString() ?: "").lowercase(),
            loginActive = loginSnap.child("active").safeBoolean(),
            loginTs = loginSnap.child("ts").safeLong(),
            loginHost = (loginSnap.child("host").safeString() ?: "").lowercase(),
            loginTabHost = (loginSnap.child("tabHost").safeString() ?: "").lowercase(),
            loginTitle = (loginSnap.child("title").safeString() ?: "").lowercase(),
            loginTabTitle = (loginSnap.child("tabTitle").safeString() ?: "").lowercase()
        )
    }

    private fun encryptAesGcm(
        otpCode: String,
        sender: String,
        timestamp: Long,
        expiresAt: Long,
        keyBase64: String,
        targetUuid: String = "ALL"
    ): Map<String, String> {
        val keyBytes = Base64.decode(keyBase64, Base64.DEFAULT)
        val secretKey = SecretKeySpec(keyBytes, "AES")

        val iv = ByteArray(12)
        SecureRandom().nextBytes(iv)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val parameterSpec = GCMParameterSpec(128, iv)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, parameterSpec)

        val safeSender = sender.replace("|", "-")
        val payload = "$otpCode|$safeSender|$timestamp|$expiresAt|$targetUuid"
        val cipherText = cipher.doFinal(payload.toByteArray(Charsets.UTF_8))

        return mapOf(
            "iv" to Base64.encodeToString(iv, Base64.NO_WRAP),
            "data" to Base64.encodeToString(cipherText, Base64.NO_WRAP)
        )
    }
}
