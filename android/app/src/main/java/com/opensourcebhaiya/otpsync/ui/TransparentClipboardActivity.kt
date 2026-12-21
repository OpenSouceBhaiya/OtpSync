package com.opensourcebhaiya.otpsync.ui

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import com.opensourcebhaiya.otpsync.utils.ToastManager

class TransparentClipboardActivity : Activity() {

    private var otpCode: String? = null
    private var isDuplicate = false
    private var hasCopied = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val finishRunnable = Runnable { safeFinish() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)

        // Ensure activity can wake up and copy even when locked/screen off
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }

        otpCode = intent.getStringExtra("EXTRA_OTP_CODE")
        isDuplicate = intent.getBooleanExtra("EXTRA_IS_DUPLICATE", false)

        if (savedInstanceState != null) {
            hasCopied = savedInstanceState.getBoolean("hasCopied", false)
            isDuplicate = savedInstanceState.getBoolean("isDuplicate", false)
        }

        if (otpCode.isNullOrBlank() || hasCopied) {
            safeFinish()
            return
        }

        // Bottom-centered native-style copied pill with smooth fade transition
        val density = resources.displayMetrics.density
        val root = FrameLayout(this).apply {
            setOnClickListener { safeFinish() }
        }
        val lang = com.opensourcebhaiya.otpsync.data.SettingsManager(this).getAppLanguage()
        val pill = TextView(this).apply {
            text = if (isDuplicate) {
                com.opensourcebhaiya.otpsync.data.AppStrings.get("same_otp_recopied_banner", lang)
            } else {
                com.opensourcebhaiya.otpsync.data.AppStrings.get("otp_copied_banner", lang)
            }
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            val hPad = (18 * density).toInt()
            val vPad = (11 * density).toInt()
            setPadding(hPad, vPad, hPad, vPad)
            alpha = 0f
            background = GradientDrawable().apply {
                setColor(0xF01C1826.toInt())
                cornerRadius = 24f * density
                setStroke((1 * density).toInt(), 0x66A78BFA)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                elevation = 8f * density
            }
        }
        val params = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            bottomMargin = (76 * density).toInt()
        }
        root.addView(pill, params)
        setContentView(root)
        pill.animate().alpha(1f).setDuration(150).start()
        // Fallback safety timeout so this transparent overlay never stays alive if OS blocks window focus
        mainHandler.postDelayed(finishRunnable, 2000L)
    }

    override fun onResume() {
        super.onResume()
        executeCopy(fromFocusChange = false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("hasCopied", hasCopied)
        outState.putBoolean("isDuplicate", isDuplicate)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            executeCopy(fromFocusChange = true)
        }
    }

    private fun executeCopy(fromFocusChange: Boolean) {
        if (hasCopied) return
        val code = otpCode?.takeIf { it.isNotBlank() } ?: run {
            safeFinish()
            return
        }
        // On Android 10+ (API 29+), wait for window focus if not focused yet so OS does not silently ignore clipboard write
        if (!fromFocusChange && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !hasWindowFocus()) {
            return
        }
        hasCopied = true

        try {
            val lang = com.opensourcebhaiya.otpsync.data.SettingsManager(this).getAppLanguage()
            val toastMsg = if (isDuplicate) {
                "${com.opensourcebhaiya.otpsync.data.AppStrings.get("same_otp_recopied_banner", lang)}: $code"
            } else {
                String.format(com.opensourcebhaiya.otpsync.data.AppStrings.get("otp_copied_toast", lang), code)
            }
            ToastManager.copyToClipboard(
                context = this,
                label = "OTP",
                value = code,
                isSensitive = true,
                legacyToastMessage = toastMsg
            )
            Log.d("TransparentClipboard", "Copied OTP to clipboard: [hidden] (isDuplicate: $isDuplicate)")

            val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(android.os.VibrationEffect.createOneShot(45, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(45)
            }
        } catch (e: Exception) {
            Log.e("TransparentClipboard", "Failed to copy to clipboard", e)
        }

        mainHandler.removeCallbacks(finishRunnable)
        mainHandler.postDelayed(finishRunnable, 750)
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(finishRunnable)
        super.onDestroy()
    }

    private fun safeFinish() {
        if (!isFinishing) {
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
