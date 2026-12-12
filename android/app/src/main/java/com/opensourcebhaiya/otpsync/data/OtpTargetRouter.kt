package com.opensourcebhaiya.otpsync.data

import kotlin.math.max

/**
 * Pure, deterministic multi-signal target routing engine for selecting which
 * active PC (if any) should receive an incoming OTP without clock-skew failures
 * or bystander device leakage.
 */
object OtpTargetRouter {
    const val PC_ONLINE_THRESHOLD_MS = 8_000L          // 8s (offscreen heartbeat pulses every 2.5s + livePeep ping)
    const val FUTURE_SKEW_TOLERANCE_MS = 30_000L       // Tolerate up to 30s clock skew if offset not synced
    const val FRESH_INTENT_THRESHOLD_MS = 120_000L     // 2m window after explicit click/submit/OTP-screen/API trigger
    const val ACTIVE_AUTH_THRESHOLD_MS = 180_000L      // 3m window for live-refreshed login/checkout sessions
    const val RECENT_ACTIVITY_THRESHOLD_MS = 180_000L  // 3m recent human interaction window
    const val HOT_ACTIVITY_THRESHOLD_MS = 60_000L      // 60s very active human interaction window
    const val VERY_HOT_ACTIVITY_THRESHOLD_MS = 25_000L // 25s active typing/clicking override when phone unlocked nearby

    data class DeviceSnapshotData(
        val uuid: String,
        val keyBase64: String,
        val exists: Boolean = true,
        val status: String? = null,
        val syncEnabled: Boolean = true,
        val lastSeen: Long = 0L,
        val lastActive: Long = 0L,
        val isIdle: Boolean = false,
        val systemState: String = "active",
        val isFocused: Boolean = false,
        val activeDomain: String = "",
        val activeTitle: String = "",
        val openDomains: List<String> = emptyList(),
        val intentActive: Boolean = false,
        val intentTs: Long = 0L,
        val intentHost: String = "",
        val intentTabHost: String = "",
        val intentTitle: String = "",
        val intentTabTitle: String = "",
        val loginActive: Boolean = false,
        val loginTs: Long = 0L,
        val loginHost: String = "",
        val loginTabHost: String = "",
        val loginTitle: String = "",
        val loginTabTitle: String = ""
    )

    data class DeviceTargetCandidate(
        val uuid: String,
        val keyBase64: String,
        val tier: Int, // 1 = Qualified Active Target, 4 = Disqualified / Offline / Idle
        val score: Long,
        val lastActive: Long = 0L,
        val lastSeen: Long = 0L,
        val hasRequestedOtp: Boolean = false,
        val hasDomainMatch: Boolean = false,
        val hasForegroundMatch: Boolean = false,
        val isSystemActive: Boolean = true,
        val isFocused: Boolean = false,
        val matchedToken: String = "",
        val hasRecentIntent: Boolean = false,
        val hasRecentLogin: Boolean = false
    )

    private val shorthandMap = mapOf(
        "airtl" to "airtel",
        "artltv" to "airtel",
        "artl" to "airtel",
        "atlsms" to "airtel",
        "artel" to "airtel",
        "airtel" to "airtel",
        "xstream" to "airtel",
        "airtelxstream" to "airtel",
        "icicib" to "icici",
        "icici" to "icici",
        "icicibank" to "icici",
        "hdfcbk" to "hdfc",
        "hdfc" to "hdfc",
        "hdfcbank" to "hdfc",
        "sbinb" to "sbi",
        "sbiinb" to "sbi",
        "sbicrd" to "sbi",
        "sbipsg" to "sbi",
        "sbi" to "sbi",
        "onlinesbi" to "sbi",
        "axisbk" to "axis",
        "axis" to "axis",
        "axisbank" to "axis",
        "kotakb" to "kotak",
        "kotak" to "kotak",
        "kotakbank" to "kotak",
        "indusb" to "indusind",
        "indusind" to "indusind",
        "yesbnk" to "yesbank",
        "yesbank" to "yesbank",
        "fedbnk" to "federalbank",
        "federalbank" to "federalbank",
        "rblbnk" to "rblbank",
        "rblbank" to "rblbank",
        "idfcfb" to "idfc",
        "idfc" to "idfc",
        "idfcfirst" to "idfc",
        "canbnk" to "canarabank",
        "canarabank" to "canarabank",
        "unionb" to "unionbank",
        "unionbank" to "unionbank",
        "pnb" to "pnb",
        "pnbindia" to "pnb",
        "bob" to "bob",
        "bankofbaroda" to "bob",
        "idbi" to "idbi",
        "amzn" to "amazon",
        "amznin" to "amazon",
        "amazon" to "amazon",
        "flpkrt" to "flipkart",
        "flipkart" to "flipkart",
        "swgy" to "swiggy",
        "swiggy" to "swiggy",
        "zmto" to "zomato",
        "zomato" to "zomato",
        "pytm" to "paytm",
        "paytm" to "paytm",
        "phnpe" to "phonepe",
        "phonepe" to "phonepe",
        "gpay" to "google",
        "google" to "google",
        "rzrpy" to "razorpay",
        "razorpay" to "razorpay",
        "cashfree" to "cashfree",
        "billdesk" to "billdesk",
        "stripe" to "stripe",
        "myntra" to "myntra",
        "ajio" to "ajio",
        "tatasky" to "tataplay",
        "tmango" to "tataplay",
        "tata" to "tataplay",
        "tataplay" to "tataplay",
        "tataneu" to "tataneu",
        "jio" to "jio",
        "jiofbr" to "jio",
        "jiopay" to "jio",
        "cred" to "cred",
        "credcl" to "cred",
        "zerodh" to "zerodha",
        "zerodha" to "zerodha",
        "groww" to "groww",
        "upstox" to "upstox",
        "uber" to "uber",
        "ola" to "ola",
        "rapido" to "rapido",
        "irctc" to "irctc",
        "uidai" to "uidai",
        "aadhaar" to "uidai",
        "digilocker" to "digilocker",
        "epfo" to "epfo",
        "incometax" to "incometax",
        "zepto" to "zepto",
        "blinkt" to "blinkit",
        "blinkit" to "blinkit",
        "bigbsk" to "bigbasket",
        "bigbasket" to "bigbasket",
        "meesho" to "meesho",
        "nykaa" to "nykaa",
        "github" to "github",
        "msft" to "microsoft",
        "microsoft" to "microsoft"
    )

    fun isWithinWindow(
        now: Long,
        ts: Long,
        windowMs: Long,
        futureSkewToleranceMs: Long = FUTURE_SKEW_TOLERANCE_MS
    ): Boolean {
        if (ts <= 0L) return false
        val elapsed = now - ts
        return elapsed in -futureSkewToleranceMs..windowMs
    }

    fun extractBrandTokens(sender: String, body: String): Set<String> {
        val tokens = mutableSetOf<String>()

        // 1. Clean sender: "AD-AIRTEL-S" -> "airtel", "VK-ICICIB" -> "icici"
        val cleanSender = sender.lowercase().replace(Regex("[^a-z0-9]"), " ")
        for (part in cleanSender.split(" ")) {
            if (part.length >= 3 && part !in setOf("sms", "otp", "code", "app", "txt", "msg", "verif", "alert", "notice", "info")) {
                tokens.add(part)
                shorthandMap[part]?.let { tokens.add(it) }
                if (part.startsWith("t") && part.length >= 5) {
                    val stripped = part.substring(1)
                    tokens.add(stripped)
                    shorthandMap[stripped]?.let { tokens.add(it) }
                }
            }
        }

        // 2. Extract words and domains from body
        val cleanBody = body.lowercase()
        val urlMatches = Regex("([a-z0-9-]+\\.[a-z]{2,})").findAll(cleanBody)
        for (m in urlMatches) {
            val fullHost = m.value
            val root = fullHost.split(".").firstOrNull() ?: fullHost
            tokens.add(fullHost)
            if (root.length >= 3) {
                tokens.add(root)
                shorthandMap[root]?.let { tokens.add(it) }
            }
        }

        val words = cleanBody.split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }
        val ignore = setOf(
            "the", "and", "are", "for", "not", "but", "all", "you", "can", "had",
            "has", "was", "one", "out", "day", "get", "set", "new", "now", "use",
            "way", "may", "pay", "log", "app", "web", "via", "top", "key", "url",
            "com", "net", "org", "gov", "www", "edu", "pin", "otp", "sms", "msg",
            "your", "this", "that", "have", "from", "with", "will", "they", "been",
            "code", "verification", "time", "password", "valid", "minute", "minutes",
            "second", "seconds", "please", "enter", "share", "anyone", "never",
            "call", "bank", "dear", "customer", "user", "member", "account",
            "login", "signin", "sign", "portal", "device", "confidential", "expire",
            "expires", "requested", "request", "authorize", "confirm", "trans",
            "transfer", "order", "payment", "transaction", "amount", "ref", "number",
            "sent", "email", "phone", "mobile", "team", "support", "help", "click",
            "link", "below", "here", "only", "security", "alert", "notice", "info",
            "accounts", "secure", "auth", "verify", "online", "netbanking", "myaccount"
        )
        for (w in words) {
            val mapped = shorthandMap[w]
            if (mapped != null) {
                tokens.add(w)
                tokens.add(mapped)
            } else if (w !in ignore && w.length >= 4) {
                tokens.add(w)
            }
        }
        return tokens
    }

    private fun tokenMatchesHostOrTitle(token: String, hosts: Set<String>, titles: Set<String>): Boolean {
        if (token.isBlank()) return false
        val genericSubdomains = setOf("www", "m", "app", "login", "signin", "auth", "accounts", "netbanking", "secure")
        val hostHit = hosts.any { host ->
            if (host.contains(token)) return@any true
            val labels = host.split(".")
            val meaningfulLabel = labels.firstOrNull { it !in genericSubdomains } ?: labels.firstOrNull() ?: ""
            meaningfulLabel.length >= 3 && (token.contains(meaningfulLabel) || shorthandMap[meaningfulLabel] == token)
        }
        if (hostHit) return true
        return titles.any { title -> title.contains(token) }
    }

    fun evaluateCandidate(
        data: DeviceSnapshotData,
        now: Long,
        brandTokens: Set<String> = emptySet()
    ): DeviceTargetCandidate {
        if (!data.exists) {
            return DeviceTargetCandidate(data.uuid, data.keyBase64, 4, 0L, 0L, 0L, isSystemActive = false)
        }

        if (!data.syncEnabled || data.status == "terminated" || data.status == "paused" || data.status == "inactive" || data.status != "active") {
            return DeviceTargetCandidate(data.uuid, data.keyBase64, 4, 0L, data.lastActive, data.lastSeen, isSystemActive = false)
        }

        // 1. Online check (heartbeat synced via Firebase server timestamps)
        if (!isWithinWindow(now, data.lastSeen, PC_ONLINE_THRESHOLD_MS)) {
            return DeviceTargetCandidate(data.uuid, data.keyBase64, 4, 0L, data.lastActive, data.lastSeen, isSystemActive = false)
        }

        // 2. Hard Lock check: screen locked / sleep
        if (data.systemState == "locked") {
            return DeviceTargetCandidate(data.uuid, data.keyBase64, 4, 0L, data.lastActive, data.lastSeen, isSystemActive = false)
        }

        // Compute intent & login timing first
        val hasRecentIntent = data.intentActive && isWithinWindow(now, data.intentTs, FRESH_INTENT_THRESHOLD_MS)
        val hasRecentLogin = data.loginActive && isWithinWindow(now, data.loginTs, ACTIVE_AUTH_THRESHOLD_MS)

        // 3. Long Idle check (idle >= 120s AND no fresh explicit OTP trigger)
        val isDeviceLongIdle = data.isIdle || data.systemState == "idle"
        if (isDeviceLongIdle && !hasRecentIntent) {
            return DeviceTargetCandidate(data.uuid, data.keyBase64, 4, 0L, data.lastActive, data.lastSeen, isSystemActive = false)
        }

        val hasRecentHumanActivity = isWithinWindow(now, data.lastActive, RECENT_ACTIVITY_THRESHOLD_MS)
        val hasHotHumanActivity = isWithinWindow(now, data.lastActive, HOT_ACTIVITY_THRESHOLD_MS)

        val foregroundHosts = mutableSetOf<String>()
        if (data.activeDomain.isNotBlank()) foregroundHosts.add(data.activeDomain.lowercase())
        val foregroundTitles = mutableSetOf<String>()
        if (data.activeTitle.isNotBlank()) foregroundTitles.add(data.activeTitle.lowercase())

        val allPcHosts = mutableSetOf<String>().apply {
            addAll(foregroundHosts)
            if (data.intentHost.isNotBlank()) add(data.intentHost.lowercase())
            if (data.intentTabHost.isNotBlank()) add(data.intentTabHost.lowercase())
            if (data.loginHost.isNotBlank()) add(data.loginHost.lowercase())
            if (data.loginTabHost.isNotBlank()) add(data.loginTabHost.lowercase())
            data.openDomains.forEach { if (it.isNotBlank()) add(it.lowercase()) }
        }

        val allPcTitles = mutableSetOf<String>().apply {
            addAll(foregroundTitles)
            if (data.intentTitle.isNotBlank()) add(data.intentTitle.lowercase())
            if (data.intentTabTitle.isNotBlank()) add(data.intentTabTitle.lowercase())
            if (data.loginTitle.isNotBlank()) add(data.loginTitle.lowercase())
            if (data.loginTabTitle.isNotBlank()) add(data.loginTabTitle.lowercase())
        }

        var matchedToken = ""
        var hasDomainMatch = false
        var hasForegroundMatch = false
        if (brandTokens.isNotEmpty()) {
            for (token in brandTokens) {
                if (tokenMatchesHostOrTitle(token, foregroundHosts, foregroundTitles)) {
                    hasForegroundMatch = true
                    hasDomainMatch = true
                    matchedToken = token
                    break
                }
            }
            if (!hasDomainMatch) {
                for (token in brandTokens) {
                    if (tokenMatchesHostOrTitle(token, allPcHosts, allPcTitles)) {
                        hasDomainMatch = true
                        matchedToken = token
                        break
                    }
                }
            }
        }

        // MULTI-PATH QUALIFICATION MATRIX:
        // Path A: Explicit OTP trigger (click/submit/Enter/OTP-focus/OTP-screen-visible/Chrome webRequest API)
        // Path B: Active Auth/Login/Checkout session on PC + recent human interaction (never stale overnight focus)
        // Path C: User is actively typing/clicking in focused Chrome right now on a foreground tab matching OTP brand
        val hasWarmFocusInteraction = data.isFocused && isWithinWindow(now, data.lastActive, 180_000L)
        val hasRequestedOtp = hasRecentIntent ||
            (hasRecentLogin && (hasRecentHumanActivity || hasWarmFocusInteraction)) ||
            (hasForegroundMatch && hasHotHumanActivity && data.isFocused)

        if (hasRequestedOtp) {
            val brandBonus = if (hasDomainMatch) 100_000_000_000L else 0L
            val fgBonus = if (hasForegroundMatch) 40_000_000_000L else 0L
            val intentBonus = if (hasRecentIntent) 20_000_000_000L else 0L
            val focusBonus = if (data.isFocused) 5_000_000_000L else 0L
            val recencyTs = max(max(data.intentTs, data.loginTs), data.lastActive)
            val score = recencyTs + brandBonus + fgBonus + intentBonus + focusBonus

            return DeviceTargetCandidate(
                uuid = data.uuid,
                keyBase64 = data.keyBase64,
                tier = 1,
                score = score,
                lastActive = data.lastActive,
                lastSeen = data.lastSeen,
                hasRequestedOtp = true,
                hasDomainMatch = hasDomainMatch,
                hasForegroundMatch = hasForegroundMatch,
                isSystemActive = true,
                isFocused = data.isFocused,
                matchedToken = matchedToken,
                hasRecentIntent = hasRecentIntent,
                hasRecentLogin = hasRecentLogin
            )
        }

        return DeviceTargetCandidate(
            uuid = data.uuid,
            keyBase64 = data.keyBase64,
            tier = 4,
            score = 0L,
            lastActive = data.lastActive,
            lastSeen = data.lastSeen,
            hasRequestedOtp = false,
            hasDomainMatch = false,
            hasForegroundMatch = false,
            isSystemActive = false,
            isFocused = data.isFocused
        )
    }

    /**
     * Selects the single highest-priority active target PC, enforcing zero-leakage
     * when idle/locked/closed or when user is actively using the phone without
     * having triggered an OTP/auth action on PC.
     */
    fun selectTargets(
        candidates: List<DeviceTargetCandidate>,
        now: Long,
        isPhoneInteractive: Boolean
    ): List<DeviceTargetCandidate> {
        val requestingDevices = candidates.filter { it.hasRequestedOtp && it.isSystemActive }
        if (requestingDevices.isEmpty()) {
            return emptyList()
        }

        // Filter by phone-interactive override rules BEFORE selecting top priority so a stale
        // domain match on one PC does not suppress an explicit intent on a second PC.
        val eligibleTargets = if (isPhoneInteractive) {
            requestingDevices.filter { candidate ->
                val isVeryHotPcInteraction = isWithinWindow(now, candidate.lastActive, VERY_HOT_ACTIVITY_THRESHOLD_MS)
                val isHotBrandMatch = candidate.hasDomainMatch && isWithinWindow(now, candidate.lastActive, HOT_ACTIVITY_THRESHOLD_MS)
                candidate.hasRecentIntent || isHotBrandMatch || (candidate.isFocused && candidate.hasRecentLogin && isVeryHotPcInteraction)
            }
        } else {
            requestingDevices
        }

        if (eligibleTargets.isEmpty()) {
            return emptyList()
        }

        val primaryTarget = eligibleTargets.sortedWith(
            compareByDescending<DeviceTargetCandidate> { it.hasDomainMatch }
                .thenByDescending { it.hasRecentIntent }
                .thenByDescending { it.hasForegroundMatch }
                .thenByDescending { it.isFocused }
                .thenByDescending { it.score }
                .thenByDescending { it.lastActive }
        ).first()

        return listOf(primaryTarget)
    }
}
