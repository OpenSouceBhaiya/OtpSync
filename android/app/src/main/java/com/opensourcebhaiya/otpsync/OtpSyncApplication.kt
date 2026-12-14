package com.opensourcebhaiya.otpsync

import android.app.Application
import android.content.Context
import android.util.Log
import com.opensourcebhaiya.otpsync.utils.FileLogger
import kotlinx.coroutines.launch

/**
 * Root Application class ensuring unhandled exceptions are captured even if
 * the process cold-starts from a BroadcastReceiver or NotificationListenerService
 * before MainActivity has ever been created.
 */
class OtpSyncApplication : Application() {

    val sharedFirebaseManager: com.opensourcebhaiya.otpsync.data.FirebaseManager by lazy {
        com.opensourcebhaiya.otpsync.data.FirebaseManager()
    }

    override fun onCreate() {
        super.onCreate()
        installRootCrashHandler()
        // Pre-warm EncryptedSharedPreferences, Firebase Auth, and HTTP/2 pool asynchronously on app start
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO + kotlinx.coroutines.SupervisorJob()).launch {
            var sampleUuid: String? = null
            try {
                val sm = com.opensourcebhaiya.otpsync.data.SettingsManager(applicationContext)
                sampleUuid = sm.getLinkedDeviceUuids().firstOrNull()
            } catch (_: Throwable) {}
            try {
                sharedFirebaseManager.ensureAuthUid()
                sharedFirebaseManager.warmUpConnection(sampleUuid)
            } catch (_: Throwable) {}
        }
    }

    private fun installRootCrashHandler() {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        // Guard against double-wrapping if already installed
        if (defaultHandler is RootCrashHandler) return
        Thread.setDefaultUncaughtExceptionHandler(RootCrashHandler(applicationContext, defaultHandler))
    }

    private class RootCrashHandler(
        private val appContext: Context,
        private val previousHandler: Thread.UncaughtExceptionHandler?
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(thread: Thread, throwable: Throwable) {
            try {
                val sw = java.io.StringWriter()
                throwable.printStackTrace(java.io.PrintWriter(sw))
                val stackTrace = sw.toString()

                val crashPrefs = appContext.getSharedPreferences("crash_logs", Context.MODE_PRIVATE)
                crashPrefs.edit()
                    .putString("last_crash", stackTrace)
                    .putLong("last_crash_time", System.currentTimeMillis())
                    .commit()

                FileLogger.logErrorSync(
                    appContext,
                    "FATAL_CRASH",
                    "Uncaught exception on thread ${thread.name}",
                    throwable
                )
            } catch (e: Throwable) {
                try {
                    Log.e("OtpSyncCrash", "Failed while persisting crash log", e)
                } catch (_: Throwable) {}
            } finally {
                if (previousHandler != null) {
                    previousHandler.uncaughtException(thread, throwable)
                } else {
                    android.os.Process.killProcess(android.os.Process.myPid())
                    kotlin.system.exitProcess(10)
                }
            }
        }
    }
}
