package com.opensourcebhaiya.otpsync.utils

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.NotificationCompat

object ToastManager {
    private var currentToast: Toast? = null
    @Volatile
    private var lastMessage: String = ""
    @Volatile
    private var lastToastTime: Long = 0L
    private val mainHandler = Handler(Looper.getMainLooper())

    fun show(context: Context, message: String, duration: Int = Toast.LENGTH_SHORT) {
        synchronized(this) {
            val now = System.currentTimeMillis()
            if (message == lastMessage && (now - lastToastTime) < 2000L) {
                return // Debounce exact duplicate messages within 2 seconds
            }
            lastMessage = message
            lastToastTime = now
        }

        mainHandler.post {
            try {
                // Cancel current toast to avoid delayed stacking/queueing
                currentToast?.cancel()
                val newToast = Toast.makeText(context.applicationContext, message, duration)
                newToast.show()
                currentToast = newToast
            } catch (_: Exception) {}
        }
    }

    /**
     * Copies sensitive OTP or general text to system ClipboardManager, marking
     * EXTRA_IS_SENSITIVE on Android 13+ (and N+ compat extra) so secrets are hidden
     * from OS clipboard previews and keyboard suggestion history.
     */
    fun copyToClipboard(
        context: Context,
        label: String,
        value: String,
        isSensitive: Boolean = true,
        legacyToastMessage: String = "OTP Copied"
    ): Boolean {
        return try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
            val clip = ClipData.newPlainText(label, value)
            if (isSensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val extras = PersistableBundle().apply {
                    val key = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        ClipDescription.EXTRA_IS_SENSITIVE
                    } else {
                        "android.content.extra.IS_SENSITIVE"
                    }
                    putBoolean(key, true)
                }
                clip.description.extras = extras
            }
            clipboard.setPrimaryClip(clip)
            if (legacyToastMessage.isNotEmpty()) {
                showCopyToast(context, legacyToastMessage)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Delivers captured OTP to clipboard cleanly across all Android versions:
     * - When Draw Over Other Apps is permitted (or Android < 10), launches TransparentClipboardActivity
     *   immediately (which writes sensitive clipboard and shows brief visual copy pill).
     * - If Draw Over Other Apps is not granted on Android 10+, attempts direct copy if foreground
     *   and posts a tap-to-copy local notification so the user can always copy with 1 tap without
     *   violating Background Activity Launch restrictions.
     */
    fun deliverOtpToClipboard(context: Context, otpCode: String, isDuplicate: Boolean, senderName: String) {
        val appContext = context.applicationContext ?: context
        val clipIntent = Intent(appContext, com.opensourcebhaiya.otpsync.ui.TransparentClipboardActivity::class.java).apply {
            putExtra("EXTRA_OTP_CODE", otpCode)
            putExtra("EXTRA_IS_DUPLICATE", isDuplicate)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }

        val canLaunchTransparent = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || Settings.canDrawOverlays(appContext)
        if (canLaunchTransparent) {
            try {
                appContext.startActivity(clipIntent)
                return
            } catch (_: Exception) {
                // Fall through to notification action if OEM blocked background launch
            }
        }

        try {
            val channelId = "otp_copy_actions"
            val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    channelId,
                    "Instant OTP Copy Alerts",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "One-tap copy alert when Display Over Other Apps is off"
                    setShowBadge(false)
                }
                manager.createNotificationChannel(channel)
            }
            val pendingIntent = PendingIntent.getActivity(
                appContext,
                (System.currentTimeMillis() and 0x7FFFFFFF).toInt(),
                clipIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val safeTitle = if (senderName.isNotBlank()) "OTP from $senderName" else "New OTP Captured"
            val notif = NotificationCompat.Builder(appContext, channelId)
                .setSmallIcon(com.opensourcebhaiya.otpsync.R.drawable.ic_launcher_foreground)
                .setContentTitle(safeTitle)
                .setContentText("Tap Copy to place code on your clipboard")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setTimeoutAfter(120_000L)
                .setContentIntent(pendingIntent)
                .addAction(0, "Copy OTP", pendingIntent)
                .build()
            manager.notify(2049, notif)
        } catch (_: Exception) {}
    }

    /**
     * Call when copying content to clipboard. On Android 13+ (API 33+), the OS
     * automatically displays a native clipboard popup, so showing a toast creates
     * duplicate notifications. On older versions (< API 33), a clean toast is shown.
     */
    fun showCopyToast(context: Context, message: String = "Copied") {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            show(context, message, Toast.LENGTH_SHORT)
        }
    }
}
