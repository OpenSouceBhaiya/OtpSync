package com.opensourcebhaiya.otpsync.utils

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileWriter
import java.io.PrintWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object FileLogger {
    private const val TAG = "OTP-Sync-Logger"
    private const val LOG_DIR_NAME = "logs"
    private const val FILE_NAME = "otp_debug.log"
    private const val MAX_MEMORY_LINES = 400
    private const val MAX_FILE_SIZE_BYTES = 2 * 1024 * 1024 // 2 MB

    private fun resolveLogFile(context: Context): File {
        val dir = File(context.cacheDir, LOG_DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return File(dir, FILE_NAME)
    }

    private val memoryLogs = ConcurrentLinkedDeque<String>()
    private val fileLock = Any()
    @Volatile
    private var logdAvailable: Boolean = true
    private val diskExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "OtpSync-FileLogger").apply { isDaemon = true }
    }

    @Volatile var lastSmsEvent: String? = null
        private set
    @Volatile var lastNotificationEvent: String? = null
        private set
    @Volatile var lastExtractorEvent: String? = null
        private set
    @Volatile var lastErrorEvent: String? = null
        private set

    fun maskSender(sender: String): String {
        val trimmed = sender.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.contains("@")) {
            val atIdx = trimmed.indexOf('@')
            val local = trimmed.substring(0, atIdx)
            val domainAndSuffix = trimmed.substring(atIdx + 1)
            val maskedLocal = if (local.length <= 2) "${local.take(1)}***" else "${local.take(2)}***"
            return "$maskedLocal@$domainAndSuffix"
        }
        return if (trimmed.count { it.isDigit() } >= 6) {
            "***" + trimmed.takeLast(3)
        } else if (trimmed.length > 3) {
            trimmed.take(2) + "***" + trimmed.takeLast(1)
        } else {
            "***"
        }
    }

    fun log(context: Context?, message: String) {
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        val logLine = "[$timestamp] $message"
        
        if (logdAvailable && com.opensourcebhaiya.otpsync.BuildConfig.SHOW_DIAGNOSTICS) {
            try {
                Log.d(TAG, logLine)
            } catch (_: Throwable) {
                logdAvailable = false
                println("$TAG: $logLine")
            }
        }

        memoryLogs.addLast(logLine)
        while (memoryLogs.size > MAX_MEMORY_LINES) {
            memoryLogs.pollFirst()
        }

        val lower = message.lowercase()
        if (lower.contains("sms") || lower.contains("telephony")) {
            lastSmsEvent = logLine
        }
        if (lower.contains("notification")) {
            lastNotificationEvent = logLine
        }
        if (lower.contains("otpextractor") || lower.contains("extracted") || lower.contains("candidate")) {
            lastExtractorEvent = logLine
        }
        if (lower.contains("error") || lower.contains("failed") || lower.contains("exception") || lower.contains("crash")) {
            lastErrorEvent = logLine
        }

        if (context == null) return
        val appContext = context.applicationContext ?: context
        diskExecutor.execute {
            synchronized(fileLock) {
                try {
                    val logFile = resolveLogFile(appContext)
                    if (logFile.exists() && logFile.length() > MAX_FILE_SIZE_BYTES) {
                        val lines = logFile.readLines()
                        val keepLines = lines.takeLast(lines.size / 2)
                        logFile.writeText(keepLines.joinToString("\n") + "\n")
                    }
                    PrintWriter(FileWriter(logFile, true)).use { writer ->
                        writer.println(logLine)
                    }
                } catch (e: Exception) {
                    try {
                        Log.e(TAG, "Failed to write to log file", e)
                    } catch (_: Throwable) {}
                }
            }
        }
    }

    fun logError(context: Context?, tag: String, message: String, throwable: Throwable? = null) {
        val errStr = if (throwable != null) {
            "$message | Exception: ${throwable.javaClass.simpleName} - ${throwable.message}\n${Log.getStackTraceString(throwable)}"
        } else {
            message
        }
        log(context, "[ERROR][$tag] $errStr")
    }

    /**
     * Synchronous error logging for fatal uncaught exception handlers so the log is
     * guaranteed flushed to disk before the OS terminates the crashed process.
     */
    fun logErrorSync(context: Context?, tag: String, message: String, throwable: Throwable? = null) {
        logError(context, tag, message, throwable)
        if (context != null) {
            flushDiskWrites()
        }
    }

    fun logError(context: Context?, message: String, throwable: Throwable? = null) {
        logError(context, "ERROR", message, throwable)
    }

    private fun flushDiskWrites() {
        try {
            diskExecutor.submit { }.get(1500, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {}
    }

    fun getAllLogs(context: Context): String {
        flushDiskWrites()
        return synchronized(fileLock) {
            try {
                val logFile = resolveLogFile(context)
                if (logFile.exists() && logFile.length() > 0) {
                    logFile.readText()
                } else {
                    memoryLogs.joinToString("\n")
                }
            } catch (e: Exception) {
                "Error reading log file: ${e.message}\n" + memoryLogs.joinToString("\n")
            }
        }
    }

    fun getRecentMemoryLogs(): List<String> {
        return memoryLogs.toList()
    }

    fun exportLog(context: Context) {
        flushDiskWrites()
        try {
            val logFile = resolveLogFile(context)
            synchronized(fileLock) {
                if (!logFile.exists() || logFile.length() == 0L) {
                    // If empty or doesn't exist, dump in-memory logs to file
                    logFile.writeText(memoryLogs.joinToString("\n") + "\n")
                }
            }

            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", logFile)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "OTP Sync Diagnostic Log")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Share Debug Log").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (e: Exception) {
            ToastManager.show(context, "Failed to export logs: ${e.message}", android.widget.Toast.LENGTH_LONG)
        }
    }

    fun clearLog(context: Context) {
        flushDiskWrites()
        synchronized(fileLock) {
            try {
                memoryLogs.clear()
                val logFile = resolveLogFile(context)
                if (logFile.exists()) {
                    logFile.delete()
                }
                val legacyFile = File(context.cacheDir, FILE_NAME)
                if (legacyFile.exists()) {
                    legacyFile.delete()
                }
            } catch (e: Exception) {
                // Ignore
            }
        }
        log(context, "Logs cleared by user.")
    }
}
