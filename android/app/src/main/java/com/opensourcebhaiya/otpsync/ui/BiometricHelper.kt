package com.opensourcebhaiya.otpsync.ui

import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

class BiometricHelper(private val activity: FragmentActivity) {

    private fun allowedAuthenticators(): Int {
        // BIOMETRIC_STRONG | DEVICE_CREDENTIAL is unsupported below Android 11 (API 30) and throws on API 28-29
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        }
    }

    fun authenticate(onSuccess: () -> Unit, onError: (String) -> Unit) {
        val authenticators = allowedAuthenticators()
        val biometricManager = BiometricManager.from(activity)
        when (biometricManager.canAuthenticate(authenticators)) {
            BiometricManager.BIOMETRIC_SUCCESS -> {
                showBiometricPrompt(authenticators, onSuccess, onError)
            }
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> {
                onError("No biometric features available on this device.")
            }
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> {
                onError("Biometric features are currently unavailable.")
            }
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> {
                onError("No biometrics enrolled. Please setup screen lock/fingerprint in Android Settings.")
            }
            else -> {
                onError("Biometric authentication unavailable on this device.")
            }
        }
    }

    private fun showBiometricPrompt(authenticators: Int, onSuccess: () -> Unit, onError: (String) -> Unit) {
        val executor = ContextCompat.getMainExecutor(activity)
        val biometricPrompt = BiometricPrompt(activity, executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    onError(errString.toString())
                }

                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    onSuccess()
                }
            })

        try {
            val lang = com.opensourcebhaiya.otpsync.data.SettingsManager(activity).getAppLanguage()
            val promptInfo = BiometricPrompt.PromptInfo.Builder()
                .setTitle(com.opensourcebhaiya.otpsync.data.AppStrings.get("unlock_otp_sync_title", lang))
                .setSubtitle(com.opensourcebhaiya.otpsync.data.AppStrings.get("confirm_screen_lock", lang))
                .setAllowedAuthenticators(authenticators)
                .build()

            biometricPrompt.authenticate(promptInfo)
        } catch (e: Exception) {
            onError(e.message ?: "Biometric prompt could not start.")
        }
    }
}
