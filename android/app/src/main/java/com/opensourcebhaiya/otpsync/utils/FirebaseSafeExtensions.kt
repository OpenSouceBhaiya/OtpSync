package com.opensourcebhaiya.otpsync.utils

import com.google.firebase.database.DataSnapshot

/**
 * Safe extensions for Firebase DataSnapshot to completely eliminate DatabaseException
 * (e.g., "Failed to convert value of type java.util.HashMap to String")
 * when nodes contain unexpected Maps, booleans, numbers, or corrupt payloads.
 */
fun DataSnapshot?.safeString(): String? {
    if (this == null || !this.exists()) return null
    return try {
        when (val v = this.value) {
            is String -> v
            is Number, is Boolean -> v.toString()
            is Map<*, *> -> {
                // If a node was saved as a JSON object, safely extract primary fields without crashing
                (v["status"] ?: v["name"] ?: v["value"] ?: v["text"] ?: v["lastOtpCapturedTime"] ?: v["data"])?.toString()
            }
            else -> null
        }
    } catch (_: Throwable) {
        null
    }
}

fun DataSnapshot?.safeBoolean(default: Boolean = false): Boolean {
    if (this == null || !this.exists()) return default
    return try {
        when (val v = this.value) {
            is Boolean -> v
            is String -> v.equals("true", ignoreCase = true) || v == "1"
            is Number -> v.toLong() != 0L || v.toDouble() != 0.0
            is Map<*, *> -> {
                val sub = v["active"] ?: v["enabled"] ?: v["value"] ?: v["status"]
                when (sub) {
                    is Boolean -> sub
                    is Number -> sub.toLong() != 0L
                    else -> sub?.toString()?.let { it.equals("true", ignoreCase = true) || it == "1" } == true
                }
            }
            else -> default
        }
    } catch (_: Throwable) {
        default
    }
}

fun DataSnapshot?.safeLong(default: Long = 0L): Long {
    if (this == null || !this.exists()) return default
    return try {
        when (val v = this.value) {
            is Number -> v.toLong()
            is String -> v.toLongOrNull() ?: default
            is Map<*, *> -> {
                val sub = v["ts"] ?: v["time"] ?: v["timestamp"] ?: v["lastSeen"] ?: v["value"]
                (sub as? Number)?.toLong() ?: sub?.toString()?.toLongOrNull() ?: default
            }
            else -> default
        }
    } catch (_: Throwable) {
        default
    }
}
