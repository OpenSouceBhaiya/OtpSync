package com.opensourcebhaiya.otpsync.data

import android.util.Base64
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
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
        private var serverTimeOffsetSynced = false

        private val offsetListenerRegistered = java.util.concurrent.atomic.AtomicBoolean(false)
        private val expiryScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        private val activeExpiryJobs = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Job>()

        private val httpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectionPool(okhttp3.ConnectionPool(6, 5, TimeUnit.MINUTES))
                .pingInterval(15, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .connectTimeout(1200, TimeUnit.MILLISECONDS)
                .readTimeout(1500, TimeUnit.MILLISECONDS)
                .writeTimeout(1500, TimeUnit.MILLISECONDS)
                .build()
        }

        fun getServerNow(): Long = System.currentTimeMillis() + serverTimeOffsetMs

        fun updateOffsetFromHttpDate(dateHeader: String?) {
            // Do not overwrite millisecond-accurate .info/serverTimeOffset once synced
            if (serverTimeOffsetSynced || dateHeader.isNullOrBlank()) return
            try {
                val rfcFormat = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)
                val serverDate = rfcFormat.parse(dateHeader)
                if (serverDate != null) {
                    serverTimeOffsetMs = serverDate.time - System.currentTimeMillis()
                }
            } catch (_: Exception) {}
        }

        private fun org.json.JSONObject.optNonNullString(key: String, fallback: String = ""): String {
            if (!has(key) || isNull(key)) return fallback
            val value = optString(key, fallback)
            return if (value == "null") fallback else value
        }
        private fun appendAuthQuery(url: String, idToken: String?): String {
            if (idToken.isNullOrBlank()) return url
            val sep = if ('?' in url) '&' else '?'
            return "$url${sep}auth=${URLEncoder.encode(idToken, "UTF-8")}"
        }
    }

    private val database = FirebaseDatabase.getInstance()
    private val firebaseAuth: FirebaseAuth by lazy { FirebaseAuth.getInstance() }
    private val authMutex = Mutex()

    @Volatile private var cachedUid: String? = null
    @Volatile private var cachedIdToken: String? = null
    @Volatile private var cachedTokenExpiryMs: Long = 0L

    private data class CachedDeviceSnapshot(
        val snapshot: OtpTargetRouter.DeviceSnapshotData,
        val updatedAtMs: Long
    )
    @Volatile private var isRtdbConnected: Boolean = false
    private val liveDeviceSnapshots = java.util.concurrent.ConcurrentHashMap<String, CachedDeviceSnapshot>()
    private val liveDeviceListeners = java.util.concurrent.ConcurrentHashMap<String, ValueEventListener>()
    private val deviceKeyMap = java.util.concurrent.ConcurrentHashMap<String, String>()

    val otpsRef = database.getReference("otps")
    val devicesRef = database.getReference("devices")

    fun setRealtimeConnected(connected: Boolean) {
        isRtdbConnected = connected
    }

    fun syncLiveDeviceListeners(deviceKeys: Map<String, String>) {
        deviceKeyMap.clear()
        deviceKeyMap.putAll(deviceKeys)
        val validUuids = deviceKeys.keys.filter { UUID_SAFE_REGEX.matches(it) }.toSet()
        // Detach listeners for unlinked devices
        for (existingUuid in liveDeviceListeners.keys.toList()) {
            if (existingUuid !in validUuids) {
                liveDeviceListeners.remove(existingUuid)?.let { listener ->
                    try { devicesRef.child(existingUuid).removeEventListener(listener) } catch (_: Exception) {}
                }
                liveDeviceSnapshots.remove(existingUuid)
            }
        }
        // Attach real-time listeners for linked devices so hot OTP broadcasts avoid blocking GET roundtrips
        for (uuid in validUuids) {
            if (liveDeviceListeners.containsKey(uuid)) continue
            val listener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    val key = deviceKeyMap[uuid] ?: ""
                    val parsed = parseDataSnapshot(uuid, key, snapshot)
                    liveDeviceSnapshots[uuid] = CachedDeviceSnapshot(parsed, System.currentTimeMillis())
                }
                override fun onCancelled(error: DatabaseError) {}
            }
            liveDeviceListeners[uuid] = listener
            try {
                devicesRef.child(uuid).addValueEventListener(listener)
            } catch (_: Exception) {
                liveDeviceListeners.remove(uuid)
            }
        }
    }

    init {
        ensureServerTimeSync()
        expiryScope.launch { ensureAuthUid() }
    }

    fun clearAuthAndDeviceCache() {
        cachedUid = null
        cachedIdToken = null
        cachedTokenExpiryMs = 0L
        isRtdbConnected = false
        serverTimeOffsetSynced = false
        serverTimeOffsetMs = 0L
        liveDeviceSnapshots.clear()
        deviceKeyMap.clear()
        for ((uuid, listener) in liveDeviceListeners) {
            try { devicesRef.child(uuid).removeEventListener(listener) } catch (_: Exception) {}
        }
        liveDeviceListeners.clear()
        for ((_, job) in activeExpiryJobs) {
            try { job.cancel() } catch (_: Exception) {}
        }
        activeExpiryJobs.clear()
    }

    suspend fun ensureAuthUid(forceRefreshToken: Boolean = false): Pair<String, String>? {
        val now = System.currentTimeMillis()
        val liveUser = firebaseAuth.currentUser
        // Invalidate cached UID/JWT immediately if FirebaseAuth signed out or switched users (e.g. after Delete All Data)
        if (liveUser == null || (cachedUid != null && liveUser.uid != cachedUid)) {
            cachedUid = null
            cachedIdToken = null
            cachedTokenExpiryMs = 0L
        }
        val u = cachedUid
        val t = cachedIdToken
        if (!forceRefreshToken && u != null && !t.isNullOrBlank() && now < cachedTokenExpiryMs - 300_000L) {
            return (u to t)
        }
        return authMutex.withLock {
            val nowLocked = System.currentTimeMillis()
            val liveUserLocked = firebaseAuth.currentUser
            if (liveUserLocked == null || (cachedUid != null && liveUserLocked.uid != cachedUid)) {
                cachedUid = null
                cachedIdToken = null
                cachedTokenExpiryMs = 0L
            }
            val uLocked = cachedUid
            val tLocked = cachedIdToken
            if (!forceRefreshToken && uLocked != null && !tLocked.isNullOrBlank() && nowLocked < cachedTokenExpiryMs - 300_000L) {
                return@withLock (uLocked to tLocked)
            }
            try {
                if (firebaseAuth.currentUser == null) {
                    withTimeoutOrNull(5000) {
                        firebaseAuth.signInAnonymously().await()
                    }
                }
                val user = firebaseAuth.currentUser ?: return@withLock null
                val tokenResult = withTimeoutOrNull(4000) {
                    user.getIdToken(forceRefreshToken).await()
                }
                val token = tokenResult?.token
                if (token.isNullOrBlank()) null else {
                    cachedUid = user.uid
                    cachedIdToken = token
                    val rawExp = tokenResult.expirationTimestamp
                    val expMs = if (rawExp in 1L..9_999_999_999L) rawExp * 1000L else rawExp
                    cachedTokenExpiryMs = expMs.takeIf { it > nowLocked }
                        ?: (nowLocked + 55 * 60 * 1000L)
                    (user.uid to token)
                }
            } catch (e: Exception) {
                Log.w("FirebaseManager", "Firebase anonymous sign-in unavailable: ${e.message}")
                null
            }
        }
    }

    private fun ensureServerTimeSync() {
        if (!offsetListenerRegistered.compareAndSet(false, true)) return
        try {
            database.getReference(".info/serverTimeOffset")
                .addValueEventListener(object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        val offset = snapshot.safeLong(0L)
                        if (snapshot.exists()) {
                            serverTimeOffsetMs = offset
                            serverTimeOffsetSynced = true
                        }
                    }

                    override fun onCancelled(error: DatabaseError) {
                        offsetListenerRegistered.set(false)
                    }
                })
        } catch (e: Exception) {
            offsetListenerRegistered.set(false)
            Log.w("FirebaseManager", "Server time offset sync failed: ${e.message}")
        }
    }

    private suspend fun executeRestRequestWithAuthRetry(
        path: String,
        method: String,
        jsonBody: String? = null
    ): Boolean = withContext(Dispatchers.IO) {
        val initialToken = ensureAuthUid()?.second ?: return@withContext false
        var currentToken = initialToken
        for (attempt in 0..1) {
            try {
                val builder = Request.Builder()
                    .url(appendAuthQuery("$RTDB_BASE_URL/$path", currentToken))
                when (method) {
                    "PATCH" -> builder.patch((jsonBody ?: "{}").toRequestBody("application/json; charset=utf-8".toMediaType()))
                    "DELETE" -> builder.delete()
                    else -> return@withContext false
                }
                httpClient.newCall(builder.build()).execute().use { resp ->
                    if (resp.code == 401 && attempt == 0) {
                        currentToken = ensureAuthUid(forceRefreshToken = true)?.second ?: return@withContext false
                        return@use
                    }
                    return@withContext resp.isSuccessful
                }
            } catch (e: Exception) {
                if (attempt == 1) {
                    Log.w("FirebaseManager", "REST $method failed for $path: ${e.message}")
                    return@withContext false
                }
            }
        }
        false
    }

    /**
     * Signals immediate termination via fast RTDB REST so Chrome SSE unlinks in <200ms,
     * then deletes device & OTP nodes cleanly with Firebase SDK fallback.
     */
    suspend fun terminateAndDeleteDevice(uuid: String) {
        if (!UUID_SAFE_REGEX.matches(uuid)) return
        activeExpiryJobs.remove(uuid)?.cancel()

        val terminateJson = JSONObject().apply {
            put("status", "terminated")
            put("syncEnabled", false)
        }.toString()

        val patchedRest = executeRestRequestWithAuthRetry("devices/$uuid.json", "PATCH", terminateJson)
        if (!patchedRest) {
            try {
                withTimeoutOrNull(3500) {
                    devicesRef.child(uuid).updateChildren(
                        mapOf<String, Any>("status" to "terminated", "syncEnabled" to false)
                    ).await()
                }
            } catch (e: Exception) {
                Log.w("FirebaseManager", "SDK terminate patch failed for $uuid: ${e.message}")
            }
        }

        kotlinx.coroutines.delay(1500)

        // Delete otps/$uuid BEFORE devices/$uuid because RTDB rules check devices/$uuid/phoneUid on otps/$uuid writes/deletes
        val deletedOtpRest = executeRestRequestWithAuthRetry("otps/$uuid.json", "DELETE")
        if (!deletedOtpRest) {
            try {
                withTimeoutOrNull(3500) { otpsRef.child(uuid).removeValue().await() }
            } catch (e: Exception) {
                Log.w("FirebaseManager", "SDK otps delete failed for $uuid: ${e.message}")
            }
        }

        val deletedDeviceRest = executeRestRequestWithAuthRetry("devices/$uuid.json", "DELETE")
        if (!deletedDeviceRest) {
            try {
                withTimeoutOrNull(3500) { devicesRef.child(uuid).removeValue().await() }
            } catch (e: Exception) {
                Log.w("FirebaseManager", "SDK device delete failed for $uuid: ${e.message}")
            }
        }
    }

    suspend fun linkDeviceMetadata(
        uuid: String,
        name: String,
        browser: String,
        accountName: String? = null,
        language: String? = "en",
        extUid: String
    ) {
        if (!UUID_SAFE_REGEX.matches(uuid)) return
        if (!UUID_SAFE_REGEX.matches(extUid)) throw IllegalArgumentException("Invalid extension UID")
        var (currentUid, currentToken) = ensureAuthUid() ?: throw IllegalStateException("Firebase anonymous sign-in unavailable")

        val dateLinked = SimpleDateFormat("MMM dd 'at' h:mm a", Locale.getDefault()).format(Date())
        val safeAccount = accountName?.trim()?.take(60)?.takeIf { it.isNotEmpty() }
        fun buildPayloadMap(uidToWrite: String): MutableMap<String, Any> = mutableMapOf<String, Any>(
            "name" to name.trim().take(60).ifEmpty { "Linked PC" },
            "browser" to browser.trim().take(40).ifEmpty { "Chrome" },
            "dateLinked" to dateLinked,
            "status" to "active",
            "syncEnabled" to true,
            "lastSeen" to mapOf(".sv" to "timestamp"),
            "language" to (language ?: "en").take(10),
            "extUid" to extUid,
            "phoneUid" to uidToWrite
        ).apply {
            if (safeAccount != null) put("accountName", safeAccount)
        }

        // Fast REST PUT first (~150ms) so RTDB has dateLinked + lastSeen immediately before listeners attach
        val restOk = withContext(Dispatchers.IO) {
            try {
                for (attempt in 0..1) {
                    val restDeviceData = buildPayloadMap(currentUid)
                    val jsonPayload = JSONObject().apply {
                        restDeviceData.forEach { (k, v) ->
                            if (v is Map<*, *>) {
                                put(k, JSONObject(v))
                            } else {
                                put(k, v)
                            }
                        }
                    }.toString()
                    val req = Request.Builder()
                        .url(appendAuthQuery("$RTDB_BASE_URL/devices/$uuid.json", currentToken))
                        .put(jsonPayload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        if ((resp.code == 401 || resp.code == 403) && attempt == 0) {
                            val refreshed = ensureAuthUid(forceRefreshToken = true) ?: return@withContext false
                            currentUid = refreshed.first
                            currentToken = refreshed.second
                            return@use
                        }
                        return@withContext resp.isSuccessful
                    }
                }
                false
            } catch (_: Exception) {
                false
            }
        }

        if (!restOk) {
            val fresh = ensureAuthUid(forceRefreshToken = true) ?: (currentUid to currentToken)
            val sdkData = HashMap<String, Any>(buildPayloadMap(fresh.first)).apply {
                put("lastSeen", com.google.firebase.database.ServerValue.TIMESTAMP)
            }
            withTimeoutOrNull(4000) {
                devicesRef.child(uuid).setValue(sdkData).await()
            } ?: throw IllegalStateException("Device link write timed out")
        }
        liveDeviceSnapshots.remove(uuid)
    }

    suspend fun updateDeviceLanguage(uuid: String, language: String) {
        if (!UUID_SAFE_REGEX.matches(uuid)) return
        ensureAuthUid()
        try {
            devicesRef.child(uuid).child("language").setValue(language.take(10)).await()
        } catch (e: Exception) {
            Log.e("FirebaseManager", "Failed to update device language for $uuid", e)
        }
    }

    data class DeviceUiSnapshot(
        val exists: Boolean,
        val status: String? = null,
        val name: String? = null,
        val lastSeenMs: Long = 0L,
        val lastActiveMs: Long = 0L,
        val isIdle: Boolean = false,
        val syncEnabled: Boolean = true,
        val lastOtpCapturedTime: String? = null
    )

    suspend fun fetchDeviceStatusForUi(uuid: String): DeviceUiSnapshot? = withContext(Dispatchers.IO) {
        if (!UUID_SAFE_REGEX.matches(uuid)) return@withContext null
        try {
            var (_, idToken) = ensureAuthUid() ?: return@withContext null
            for (attempt in 0..1) {
                val req = Request.Builder()
                    .url(appendAuthQuery("$RTDB_BASE_URL/devices/$uuid.json", idToken))
                    .header("Cache-Control", "no-cache")
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    updateOffsetFromHttpDate(resp.header("Date"))
                    if (resp.code == 401 && attempt == 0) {
                        idToken = ensureAuthUid(forceRefreshToken = true)?.second ?: return@withContext null
                        return@use
                    }
                    if (!resp.isSuccessful) return@withContext null
                    val body = resp.body?.string()?.trim() ?: return@withContext null
                    if (body == "null" || body.isEmpty()) {
                        return@withContext DeviceUiSnapshot(exists = false)
                    }
                    val json = JSONObject(body)
                    return@withContext DeviceUiSnapshot(
                        exists = true,
                        status = json.optNonNullString("status", "").ifBlank { null },
                        name = json.optNonNullString("name", "").ifBlank { null },
                        lastSeenMs = json.optLong("lastSeen", 0L),
                        lastActiveMs = json.optLong("lastActive", 0L),
                        isIdle = json.optBoolean("isIdle", false),
                        syncEnabled = if (json.has("syncEnabled") && !json.isNull("syncEnabled")) json.optBoolean("syncEnabled", true) else true,
                        lastOtpCapturedTime = json.optNonNullString("lastOtpCapturedTime", "").ifBlank { null }
                    )
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    suspend fun updateSyncState(uuids: List<String>, isEnabled: Boolean, @Suppress("UNUSED_PARAMETER") status: String = "active") {
        val validUuids = uuids.filter { UUID_SAFE_REGEX.matches(it) }
        if (validUuids.isEmpty()) return
        val auth = ensureAuthUid()
        val payload = JSONObject().put("syncEnabled", isEnabled).toString()

        coroutineScope {
            validUuids.map { uuid ->
                async(Dispatchers.IO) {
                    var restOk = false
                    if (auth != null) {
                        try {
                            var token = auth.second
                            for (attempt in 0..1) {
                                val req = Request.Builder()
                                    .url(appendAuthQuery("$RTDB_BASE_URL/devices/$uuid.json", token))
                                    .patch(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                                    .build()
                                val shouldRetry = httpClient.newCall(req).execute().use { resp ->
                                    if (resp.code == 401 && attempt == 0) {
                                        true
                                    } else {
                                        restOk = resp.isSuccessful
                                        false
                                    }
                                }
                                if (shouldRetry) {
                                    token = ensureAuthUid(forceRefreshToken = true)?.second ?: break
                                } else {
                                    break
                                }
                            }
                        } catch (_: Exception) {}
                    }
                    if (!restOk) {
                        try {
                            withTimeoutOrNull(2500) {
                                // Only update syncEnabled so Android never overwrites extension's online/offline presence 'status'
                                devicesRef.child(uuid).child("syncEnabled").setValue(isEnabled).await()
                            }
                        } catch (e: Exception) {
                            Log.e("FirebaseManager", "Failed to update sync state for $uuid", e)
                        }
                    }
                }
            }.awaitAll()
        }
    }

    suspend fun warmUpConnection(sampleUuid: String? = null) = withContext(Dispatchers.IO) {
        try {
            val auth = ensureAuthUid()
            val targetUrl = if (!sampleUuid.isNullOrBlank() && UUID_SAFE_REGEX.matches(sampleUuid) && auth != null) {
                appendAuthQuery("$RTDB_BASE_URL/devices/$sampleUuid.json?shallow=true", auth.second)
            } else {
                "$RTDB_BASE_URL/"
            }
            val req = Request.Builder()
                .url(targetUrl)
                .head()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                updateOffsetFromHttpDate(resp.header("Date"))
            }
        } catch (_: Exception) {}
    }

    suspend fun pingDeviceLive(uuid: String) = withContext(Dispatchers.IO) {
        if (!UUID_SAFE_REGEX.matches(uuid)) return@withContext
        try {
            val auth = ensureAuthUid() ?: return@withContext
            val payload = JSONObject().put("livePeep", JSONObject().put(".sv", "timestamp")).toString()
            val req = Request.Builder()
                .url(appendAuthQuery("$RTDB_BASE_URL/devices/$uuid.json", auth.second))
                .patch(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                updateOffsetFromHttpDate(resp.header("Date"))
            }
        } catch (_: Exception) {}
    }

    suspend fun updateAccountName(uuids: List<String>, accountName: String?) {
        ensureAuthUid()
        val safeAccount = accountName?.trim()?.take(60)?.takeIf { it.isNotEmpty() }
        for (uuid in uuids) {
            if (!UUID_SAFE_REGEX.matches(uuid)) continue
            try {
                if (safeAccount != null) {
                    devicesRef.child(uuid).child("accountName").setValue(safeAccount).await()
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
        messageBody: String = "",
        burstChannels: String? = null,
        channelLabel: String? = null,
        offlineDelayMs: Long = 0L
    ): List<String> {
        if (activeDeviceKeys.isEmpty()) return emptyList()
        ensureAuthUid()

        val sentDeviceUuids = mutableListOf<String>()
        val brandTokens = OtpTargetRouter.extractBrandTokens(sender, messageBody)

        // Fetch device snapshots in parallel (0ms in-memory hit when RTDB WebSocket is live & fresh!)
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
                        val targetTag = if (targetsToSend.size == 1) uuid else "ALL"
                        val encryptedData = encryptAesGcm(otpCode, sender, dispatchTime, expiresAt, keyBase64, targetTag, burstChannels, channelLabel, offlineDelayMs)

                        // Fast path: Direct HTTPS REST PUT (~120-250ms) avoids 2000ms cold-start WebSocket stall
                        val restSent = pushOtpViaRest(uuid, encryptedData)
                        if (!restSent) {
                            val sdkSent = withTimeoutOrNull(2500) {
                                otpsRef.child(uuid).setValue(encryptedData).await()
                                true
                            } ?: false
                            if (!sdkSent) {
                                throw IllegalStateException("Both REST and SDK OTP delivery failed for $uuid")
                            }
                        }

                        // Non-blocking Live Peep ping after OTP is already written (matches RTDB rule 'livePeep')
                        devicesRef.child(uuid).child("livePeep").setValue(dispatchTime)

                        synchronized(sentDeviceUuids) {
                            sentDeviceUuids.add(uuid)
                        }
                        Log.d(
                            "FirebaseManager",
                            "OTP dispatched to target PC $uuid (domainMatch=${candidate.hasDomainMatch}, recentIntent=${candidate.hasRecentIntent}, recentLogin=${candidate.hasRecentLogin}, focused=${candidate.isFocused})"
                        )

                        // Auto-expire encrypted OTP from Firebase after 30 seconds; atomically cancel any prior timer
                        // for the same UUID so an older OTP cannot delete a freshly re-sent OTP.
                        lateinit var job: kotlinx.coroutines.Job
                        job = expiryScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                            delay(30000)
                            try {
                                if (activeExpiryJobs[uuid] === job) {
                                    otpsRef.child(uuid).removeValue().await()
                                }
                            } catch (_: Exception) {}
                        }
                        activeExpiryJobs.compute(uuid) { _, prev ->
                            prev?.cancel()
                            job
                        }
                        job.start()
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
        val nowMs = System.currentTimeMillis()
        activeDeviceKeys.map { (uuid, key) ->
            async {
                if (!UUID_SAFE_REGEX.matches(uuid)) {
                    return@async OtpTargetRouter.DeviceSnapshotData(uuid, key, exists = false)
                }

                // Hot path: if live RTDB WebSocket is connected and pushed this device snapshot within 6.5s, skip blocking GET!
                if (isRtdbConnected) {
                    val cached = liveDeviceSnapshots[uuid]
                    if (cached != null && cached.snapshot.exists && (nowMs - cached.updatedAtMs) <= 6_500L) {
                        return@async cached.snapshot.copy(keyBase64 = key)
                    }
                }

                // Direct HTTPS REST fetch avoids slow WebSocket cold-start delays on background SMS wakeups
                val restData = fetchDeviceViaRest(uuid, key)
                if (restData != null) {
                    liveDeviceSnapshots[uuid] = CachedDeviceSnapshot(restData, System.currentTimeMillis())
                    return@async restData
                }

                // Fallback: short-timeout Firebase SDK snapshot only when REST failed transiently
                try {
                    withTimeoutOrNull(1200) {
                        val snapshot = devicesRef.child(uuid).get().await()
                        parseDataSnapshot(uuid, key, snapshot).also { parsed ->
                            liveDeviceSnapshots[uuid] = CachedDeviceSnapshot(parsed, System.currentTimeMillis())
                        }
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
                var (_, idToken) = ensureAuthUid() ?: return@withContext null
                var tokenRefreshed = false
                for (attempt in 0..1) {
                    val request = Request.Builder()
                        .url(appendAuthQuery("$RTDB_BASE_URL/devices/$uuid.json", idToken))
                        .header("Cache-Control", "no-cache")
                        .get()
                        .build()

                    try {
                        httpClient.newCall(request).execute().use { response ->
                            updateOffsetFromHttpDate(response.header("Date"))
                            if (response.code == 401 && !tokenRefreshed) {
                                tokenRefreshed = true
                                idToken = ensureAuthUid(forceRefreshToken = true)?.second ?: return@withContext null
                                return@use
                            }
                            if (response.code == 401 || response.code == 403) {
                                // Access revoked / stale device UUID: skip 3.5s SDK fallback immediately
                                return@withContext OtpTargetRouter.DeviceSnapshotData(uuid, key, exists = false)
                            }
                            if (!response.isSuccessful) return@withContext null
                            val body = response.body?.string()?.trim() ?: return@withContext null
                            if (body == "null" || body.isEmpty()) {
                                return@withContext OtpTargetRouter.DeviceSnapshotData(uuid, key, exists = false)
                            }
                            val json = JSONObject(body)
                            return@withContext parseJsonSnapshot(uuid, key, json)
                        }
                    } catch (ioEx: java.io.IOException) {
                        if (attempt == 0) {
                            // Evict stale pooled socket dropped during Doze/carrier NAT and retry immediately
                            httpClient.connectionPool.evictAll()
                        } else {
                            throw ioEx
                        }
                    }
                }
                null
            } catch (e: Exception) {
                Log.w("FirebaseManager", "REST fast fetch unavailable for $uuid: ${e.message}")
                null
            }
        }

    private suspend fun pushOtpViaRest(uuid: String, encryptedData: Map<String, String>): Boolean =
        withContext(Dispatchers.IO) {
            if (!UUID_SAFE_REGEX.matches(uuid)) return@withContext false
            try {
                var (_, idToken) = ensureAuthUid() ?: return@withContext false
                val jsonPayload = JSONObject().apply {
                    put("iv", encryptedData["iv"] ?: "")
                    put("data", encryptedData["data"] ?: "")
                }.toString()
                var tokenRefreshed = false

                for (attempt in 0..1) {
                    val request = Request.Builder()
                        .url(appendAuthQuery("$RTDB_BASE_URL/otps/$uuid.json", idToken))
                        .put(jsonPayload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()

                    try {
                        httpClient.newCall(request).execute().use { response ->
                            if (response.code == 401 && !tokenRefreshed) {
                                tokenRefreshed = true
                                idToken = ensureAuthUid(forceRefreshToken = true)?.second ?: return@withContext false
                                return@use
                            }
                            return@withContext response.isSuccessful
                        }
                    } catch (ioEx: java.io.IOException) {
                        if (attempt == 0) {
                            httpClient.connectionPool.evictAll()
                        } else {
                            throw ioEx
                        }
                    }
                }
                false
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
                if (openArr.isNull(i)) continue
                val item = openArr.optString(i, "")
                if (item.isNotBlank() && item != "null") openDomains.add(item.lowercase())
            }
        } else if (openArr is JSONObject) {
            val keys = openArr.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (openArr.isNull(k)) continue
                val item = openArr.optString(k, "")
                if (item.isNotBlank() && item != "null") openDomains.add(item.lowercase())
            }
        }

        val intentObj = json.optJSONObject("otpIntent")
        val loginObj = json.optJSONObject("pcLoginActive")

        return OtpTargetRouter.DeviceSnapshotData(
            uuid = uuid,
            keyBase64 = key,
            exists = true,
            status = json.optNonNullString("status", "").ifBlank { null },
            syncEnabled = if (json.has("syncEnabled") && !json.isNull("syncEnabled")) json.optBoolean("syncEnabled", true) else true,
            lastSeen = json.optLong("lastSeen", 0L),
            lastActive = json.optLong("lastActive", 0L),
            isIdle = json.optBoolean("isIdle", false),
            systemState = json.optNonNullString("systemState", "active").ifBlank { "active" },
            isFocused = json.optBoolean("isFocused", false),
            activeDomain = json.optNonNullString("activeDomain", "").lowercase(),
            activeTitle = json.optNonNullString("activeTitle", "").lowercase(),
            openDomains = openDomains,
            intentActive = intentObj?.optBoolean("active", false) ?: false,
            intentTs = intentObj?.optLong("ts", 0L) ?: 0L,
            intentHost = intentObj?.optNonNullString("host", "")?.lowercase() ?: "",
            intentTabHost = intentObj?.optNonNullString("tabHost", "")?.lowercase() ?: "",
            intentTitle = intentObj?.optNonNullString("title", "")?.lowercase() ?: "",
            intentTabTitle = intentObj?.optNonNullString("tabTitle", "")?.lowercase() ?: "",
            loginActive = loginObj?.optBoolean("active", false) ?: false,
            loginTs = loginObj?.optLong("ts", 0L) ?: 0L,
            loginHost = loginObj?.optNonNullString("host", "")?.lowercase() ?: "",
            loginTabHost = loginObj?.optNonNullString("tabHost", "")?.lowercase() ?: "",
            loginTitle = loginObj?.optNonNullString("title", "")?.lowercase() ?: "",
            loginTabTitle = loginObj?.optNonNullString("tabTitle", "")?.lowercase() ?: ""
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
            syncEnabled = if (snapshot.child("syncEnabled").exists()) snapshot.child("syncEnabled").safeBoolean(true) else true,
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
        targetUuid: String = "ALL",
        burstChannels: String? = null,
        channelLabel: String? = null,
        offlineDelayMs: Long = 0L
    ): Map<String, String> {
        val keyBytes = try {
            Base64.decode(keyBase64.trim(), Base64.DEFAULT)
        } catch (_: IllegalArgumentException) {
            Base64.decode(keyBase64.trim(), Base64.URL_SAFE or Base64.NO_WRAP)
        }
        require(keyBytes.size == 16 || keyBytes.size == 24 || keyBytes.size == 32) {
            "Invalid AES key byte length: ${keyBytes.size}"
        }
        val secretKey = SecretKeySpec(keyBytes, "AES")

        val iv = ByteArray(12)
        SecureRandom().nextBytes(iv)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val parameterSpec = GCMParameterSpec(128, iv)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, parameterSpec)

        val safeSender = sender.replace("|", "-").trim().take(120)
        val safeBurst = burstChannels?.replace("|", "-")?.trim()?.take(100) ?: ""
        val safeChannel = channelLabel?.replace("|", "-")?.trim()?.take(40) ?: ""
        val payload = when {
            offlineDelayMs >= com.opensourcebhaiya.otpsync.utils.OfflineOtpSyncManager.DELAY_REPORT_THRESHOLD_MS ->
                "$otpCode|$safeSender|$timestamp|$expiresAt|$targetUuid|$safeBurst|$safeChannel|$offlineDelayMs"
            safeChannel.isNotEmpty() -> "$otpCode|$safeSender|$timestamp|$expiresAt|$targetUuid|$safeBurst|$safeChannel"
            safeBurst.isNotEmpty() -> "$otpCode|$safeSender|$timestamp|$expiresAt|$targetUuid|$safeBurst"
            else -> "$otpCode|$safeSender|$timestamp|$expiresAt|$targetUuid"
        }
        val cipherText = cipher.doFinal(payload.toByteArray(Charsets.UTF_8))

        return mapOf(
            "iv" to Base64.encodeToString(iv, Base64.NO_WRAP),
            "data" to Base64.encodeToString(cipherText, Base64.NO_WRAP)
        )
    }
}
