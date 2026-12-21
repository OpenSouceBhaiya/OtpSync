package com.opensourcebhaiya.otpsync.utils

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

enum class OtpTraceStage {
    EXTRACTED,
    DELIVERED,
    BURST_MERGED,
    LOCAL_ONLY,
    REJECTED,
    SUPPRESSED,
    FAILED_PUSH
}

data class OtpTraceEvent(
    val id: String = UUID.randomUUID().toString(),
    val timestampMs: Long = System.currentTimeMillis(),
    val channel: String,
    val sourcePackage: String,
    val sender: String,
    val messagePreview: String,
    val stage: OtpTraceStage,
    val maskedCode: String? = null,
    val codeLength: Int? = null,
    val expirySummary: String = "Default (10m)",
    val dedupStatus: String = "NEW",
    val routeOutcome: String = "Pending",
    val reasonDetail: String = "",
    val latencyMs: Long = 0L
)

/**
 * In-memory step-by-step OTP pipeline tracer consumed by the Developer Diagnostics screen.
 * Keeps no plaintext OTPs on disk and bounds memory to the most recent 40 events.
 */
object OtpPipelineTracker {
    private const val MAX_EVENTS = 40
    private val eventsList = ArrayDeque<OtpTraceEvent>(MAX_EVENTS + 4)
    private val _eventsFlow = MutableStateFlow<List<OtpTraceEvent>>(emptyList())
    val eventsFlow: StateFlow<List<OtpTraceEvent>> = _eventsFlow.asStateFlow()

    fun maskCodeForDisplay(code: String?): String? {
        val c = code?.trim() ?: return null
        if (c.isEmpty()) return null
        return when {
            c.length <= 4 -> "${c.take(1)}${"•".repeat(c.length - 1)}"
            else -> "${c.take(2)}${"•".repeat(c.length - 3)}${c.takeLast(1)}"
        }
    }

    fun formatExpirySummary(expiresAtMs: Long?, baseMs: Long = System.currentTimeMillis()): String {
        if (expiresAtMs == null) return "Default (10m)"
        val diffSec = ((expiresAtMs - baseMs) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec >= 3600L -> "${diffSec / 3600L}h ${(diffSec % 3600L) / 60L}m"
            diffSec >= 60L -> "${diffSec / 60L}m"
            else -> "${diffSec}s"
        }
    }

    fun sanitizePreview(rawText: String, secretCode: String? = null): String {
        var cleaned = rawText.replace(Regex("\\s+"), " ").trim()
        if (!secretCode.isNullOrBlank()) {
            cleaned = cleaned.replace(secretCode, "[CODE]")
        }
        return if (cleaned.length > 110) cleaned.take(107) + "..." else cleaned
    }

    @Synchronized
    fun record(event: OtpTraceEvent) {
        if (eventsList.size >= MAX_EVENTS) {
            eventsList.removeLast()
        }
        eventsList.addFirst(event)
        _eventsFlow.value = eventsList.toList()
    }

    @Synchronized
    fun updateById(id: String, transform: (OtpTraceEvent) -> OtpTraceEvent) {
        val idx = eventsList.indexOfFirst { it.id == id }
        if (idx >= 0) {
            val existing = eventsList.elementAt(idx)
            val updated = transform(existing)
            val snapshot = eventsList.toMutableList()
            snapshot[idx] = updated
            eventsList.clear()
            eventsList.addAll(snapshot)
            _eventsFlow.value = snapshot
        }
    }

    @Synchronized
    fun clear() {
        eventsList.clear()
        _eventsFlow.value = emptyList()
    }
}
