package com.opensourcebhaiya.otpsync

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.opensourcebhaiya.otpsync.data.OtpRepository
import com.opensourcebhaiya.otpsync.data.SettingsManager
import com.opensourcebhaiya.otpsync.ui.AppNavigation
import com.opensourcebhaiya.otpsync.ui.OtpViewModel
import com.opensourcebhaiya.otpsync.ui.OtpHistoryViewModel
import com.opensourcebhaiya.otpsync.ui.SettingsViewModel
import com.opensourcebhaiya.otpsync.ui.theme.OtpSyncTheme
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat


import android.view.WindowManager
import androidx.fragment.app.FragmentActivity
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.background

import com.opensourcebhaiya.otpsync.ui.BiometricHelper
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.lazy.LazyColumn
import android.content.Context
import android.content.ClipboardManager
import android.content.ClipData
import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.SignalWifiOff
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import kotlinx.coroutines.channels.awaitClose
class MainActivity : FragmentActivity() {

    // Lazy initialization of our dependencies
    private val settingsManager by lazy { SettingsManager(applicationContext) }
    private val firebaseManager by lazy {
        (applicationContext as? com.opensourcebhaiya.otpsync.OtpSyncApplication)?.sharedFirebaseManager
            ?: com.opensourcebhaiya.otpsync.data.FirebaseManager()
    }
    private val otpRepository by lazy { OtpRepository(applicationContext, settingsManager, firebaseManager) }
    private val biometricHelper by lazy { BiometricHelper(this) }

    // Initialize ViewModels using our custom Factories so we can pass in the repository
    private val otpViewModel: OtpViewModel by viewModels {
        OtpViewModel.Factory(applicationContext, otpRepository, settingsManager)
    }
    
    private val settingsViewModel: SettingsViewModel by viewModels {
        SettingsViewModel.Factory(applicationContext, otpRepository, settingsManager, firebaseManager)
    }

    private val historyViewModel: OtpHistoryViewModel by viewModels {
        OtpHistoryViewModel.Factory(otpRepository, settingsManager)
    }


    // Polling service removed since backend handles it

    override fun onResume() {
        super.onResume()
        // Avoid triggering SettingsViewModel/DB before the root crash dialog is dismissed
        try {
            val pendingCrash = getSharedPreferences("crash_logs", android.content.Context.MODE_PRIVATE)
                .getString("last_crash", null)
            if (!pendingCrash.isNullOrBlank()) return
        } catch (_: Throwable) {}
        // Reset adaptive polling to fast interval when app is opened
        com.opensourcebhaiya.otpsync.AppState.lastActiveTimeMs = System.currentTimeMillis()
        try {
            settingsViewModel.refreshDevicePresenceFast()
        } catch (_: Throwable) {}
    }

    private val currentIntent = kotlinx.coroutines.flow.MutableStateFlow<Intent?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        currentIntent.value = intent
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Ensure root crash handler remains outermost even if an SDK replaced it
        OtpSyncApplication.installRootCrashHandler(applicationContext)
        // Install the splash screen before super.onCreate()
        installSplashScreen()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        
        super.onCreate(savedInstanceState)

        // --- CRASH LOG CHECK (Root UncaughtExceptionHandler lives in OtpSyncApplication) ---
        val crashPrefs = getSharedPreferences("crash_logs", android.content.Context.MODE_PRIVATE)
        val lastCrash = crashPrefs.getString("last_crash", null)

        // Defer non-critical startup work until no pending crash recovery is shown
        if (lastCrash.isNullOrBlank()) {
            try {
                settingsManager.incrementAppOpenCount()

                // Revive & rebind NotificationListenerService in case Android OS disconnected it after APK update
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                    try {
                        val componentName = android.content.ComponentName(this, com.opensourcebhaiya.otpsync.service.OtpNotificationListenerService::class.java)
                        android.service.notification.NotificationListenerService.requestRebind(componentName)
                        android.util.Log.d("MainActivity", "Requested rebind for OtpNotificationListenerService")
                    } catch (e: Exception) {
                        android.util.Log.w("MainActivity", "NotificationListenerService requestRebind failed: ${e.message}")
                    }
                }

                if (settingsManager.hasSeenOnboarding()) {
                    com.opensourcebhaiya.otpsync.utils.OnboardingNotifier.cancelOnboardingReminders(applicationContext)
                } else {
                    com.opensourcebhaiya.otpsync.utils.OnboardingNotifier.scheduleIdleOnboardingReminder(applicationContext)
                }

                if (settingsManager.isConfigured() && settingsManager.isSyncEnabled()) {
                    com.opensourcebhaiya.otpsync.service.ServiceHelper.startForegroundService(this)
                }
            } catch (t: Throwable) {
                android.util.Log.e("MainActivity", "Non-fatal error in startup tasks: ${t.message}", t)
            }
        }

        currentIntent.value = intent

        try {
            setContent {
                var showCrashDialog by androidx.compose.runtime.saveable.rememberSaveable {
                    mutableStateOf(!lastCrash.isNullOrBlank())
                }

                if (showCrashDialog && !lastCrash.isNullOrBlank()) {
                    val crashLang = remember {
                        try {
                            settingsManager.getAppLanguage()
                        } catch (_: Throwable) {
                            com.opensourcebhaiya.otpsync.data.AppLanguage.EN
                        }
                    }
                    val crashLayoutDir = if (crashLang == com.opensourcebhaiya.otpsync.data.AppLanguage.AR) {
                        androidx.compose.ui.unit.LayoutDirection.Rtl
                    } else {
                        androidx.compose.ui.unit.LayoutDirection.Ltr
                    }
                    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides crashLayoutDir) {
                        OtpSyncTheme {
                            val context = LocalContext.current
                            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                                AlertDialog(
                                    onDismissRequest = { },
                                    title = {
                                        Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("crash_title", crashLang), fontWeight = FontWeight.Bold, color = Color.White)
                                    },
                                    text = {
                                        Column {
                                            Text("\"Every bug is a feature waiting to be born.\" \uD83D\uDE80", fontStyle = androidx.compose.ui.text.font.FontStyle.Italic, color = Color(0xFFA1A1AA))
                                            Spacer(modifier = Modifier.height(12.dp))
                                            Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("crash_body", crashLang), color = Color.White)
                                            Spacer(modifier = Modifier.height(12.dp))
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(min = 96.dp, max = 220.dp)
                                                    .background(Color(0xFF2D2938), RoundedCornerShape(8.dp))
                                                    .padding(10.dp)
                                            ) {
                                                LazyColumn {
                                                    item { Text(lastCrash, style = MaterialTheme.typography.bodySmall, color = Color.LightGray) }
                                                }
                                            }
                                            Spacer(modifier = Modifier.height(12.dp))
                                            OutlinedButton(
                                                onClick = {
                                                    com.opensourcebhaiya.otpsync.utils.ToastManager.copyToClipboard(
                                                        context = context,
                                                        label = "Crash Log",
                                                        value = lastCrash,
                                                        isSensitive = false,
                                                        legacyToastMessage = com.opensourcebhaiya.otpsync.data.AppStrings.get("copied_label", crashLang)
                                                    )
                                                },
                                                modifier = Modifier.fillMaxWidth(),
                                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF00FFA3)),
                                                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF00FFA3))
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.ContentCopy,
                                                    contentDescription = "Copy Log",
                                                    modifier = Modifier.size(16.dp),
                                                    tint = Color(0xFF00FFA3)
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("copy_crash_log", crashLang), fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    },
                                    confirmButton = {
                                        Button(onClick = {
                                            com.opensourcebhaiya.otpsync.utils.ToastManager.copyToClipboard(
                                                context = context,
                                                label = "Crash Log",
                                                value = lastCrash,
                                                isSensitive = false,
                                                legacyToastMessage = ""
                                            )

                                            val deviceId = OtpSyncApplication.getDiagnosticDeviceId(context)
                                            val subject = "Crash Report: OTP Sync Android v${BuildConfig.VERSION_NAME}"
                                            val body = "Device ID: $deviceId\nDevice: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} (Android ${android.os.Build.VERSION.RELEASE})\n\nCrash Log:\n$lastCrash"
                                            val uriText = "mailto:bug-report@opensourcebhaiya.com?" +
                                                "subject=" + android.net.Uri.encode(subject) +
                                                "&body=" + android.net.Uri.encode(body)

                                            val emailIntent = Intent(Intent.ACTION_SENDTO).apply {
                                                data = android.net.Uri.parse(uriText)
                                                putExtra(Intent.EXTRA_EMAIL, arrayOf("bug-report@opensourcebhaiya.com"))
                                                putExtra(Intent.EXTRA_SUBJECT, subject)
                                                putExtra(Intent.EXTRA_TEXT, body)
                                            }
                                            var launched = false
                                            try {
                                                context.startActivity(Intent.createChooser(emailIntent, "Send crash report..."))
                                                launched = true
                                            } catch (_: Exception) {
                                                try {
                                                    val genericIntent = Intent(Intent.ACTION_SEND).apply {
                                                        type = "message/rfc822"
                                                        putExtra(Intent.EXTRA_EMAIL, arrayOf("bug-report@opensourcebhaiya.com"))
                                                        putExtra(Intent.EXTRA_SUBJECT, subject)
                                                        putExtra(Intent.EXTRA_TEXT, body)
                                                    }
                                                    context.startActivity(Intent.createChooser(genericIntent, "Send crash report..."))
                                                    launched = true
                                                } catch (_: Exception) {
                                                    com.opensourcebhaiya.otpsync.utils.ToastManager.show(context, "Log copied! Please email bug-report@opensourcebhaiya.com", android.widget.Toast.LENGTH_LONG)
                                                }
                                            }

                                            if (launched) {
                                                crashPrefs.edit().remove("last_crash").commit()
                                                showCrashDialog = false
                                            }
                                        }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)) {
                                            Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("report_developer", crashLang))
                                        }
                                    },
                                    dismissButton = {
                                        TextButton(onClick = {
                                            crashPrefs.edit().remove("last_crash").commit()
                                            showCrashDialog = false
                                        }) {
                                            Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("dismiss_btn", crashLang), color = Color.Gray)
                                        }
                                    },
                                    containerColor = Color(0xFF1E1926)
                                )
                            }
                        }
                    }
                    return@setContent
                }

                var isUnlocked by androidx.compose.runtime.saveable.rememberSaveable {
                    mutableStateOf(!settingsManager.isBiometricLockEnabled())
                }
                var authError by remember { mutableStateOf<String?>(null) }
                val mainLifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
                var lastBackgroundedAtMs by remember { mutableStateOf(0L) }
                DisposableEffect(mainLifecycleOwner) {
                    val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
                        when (event) {
                            androidx.lifecycle.Lifecycle.Event.ON_STOP -> {
                                lastBackgroundedAtMs = System.currentTimeMillis()
                            }
                            androidx.lifecycle.Lifecycle.Event.ON_START -> {
                                if (settingsManager.isConfigured() &&
                                    settingsManager.isBiometricLockEnabled() &&
                                    lastBackgroundedAtMs > 0L &&
                                    (System.currentTimeMillis() - lastBackgroundedAtMs) >= 15_000L
                                ) {
                                    isUnlocked = false
                                }
                            }
                            else -> {}
                        }
                    }
                    mainLifecycleOwner.lifecycle.addObserver(obs)
                    onDispose { mainLifecycleOwner.lifecycle.removeObserver(obs) }
                }
                val intentState by currentIntent.collectAsState()

                val currentLang by settingsViewModel.appLanguage.collectAsState()
                val layoutDir = if (currentLang == com.opensourcebhaiya.otpsync.data.AppLanguage.AR) {
                    androidx.compose.ui.unit.LayoutDirection.Rtl
                } else {
                    androidx.compose.ui.unit.LayoutDirection.Ltr
                }
                LaunchedEffect(currentLang) {
                    try {
                        java.util.Locale.setDefault(java.util.Locale(currentLang.code))
                    } catch (_: Exception) {}
                }

            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides layoutDir) {
            OtpSyncTheme {
                if (isUnlocked) {
                    val context = LocalContext.current
                    fun android.net.NetworkCapabilities?.hasValidatedInternet(): Boolean {
                        return this != null &&
                            hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                            hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    }
                    fun checkCurrentInternet(): Boolean {
                        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                            ?: return true
                        return cm.getNetworkCapabilities(cm.activeNetwork).hasValidatedInternet()
                    }
                    val networkObserver = remember {
                        kotlinx.coroutines.flow.callbackFlow {
                            val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                            val callback = object : android.net.ConnectivityManager.NetworkCallback() {
                                override fun onAvailable(network: android.net.Network) {
                                    val active = connectivityManager?.activeNetwork
                                    val caps = connectivityManager?.getNetworkCapabilities(network)
                                    if (caps.hasValidatedInternet() && (active == null || active == network)) {
                                        trySend(true)
                                    }
                                }
                                override fun onLost(network: android.net.Network) {
                                    val currentActive = connectivityManager?.activeNetwork
                                    if (currentActive == null || currentActive == network) {
                                        trySend(false)
                                    } else {
                                        val activeCaps = connectivityManager.getNetworkCapabilities(currentActive)
                                        trySend(activeCaps.hasValidatedInternet())
                                    }
                                }
                                override fun onUnavailable() {
                                    trySend(false)
                                }
                                override fun onBlockedStatusChanged(network: android.net.Network, blocked: Boolean) {
                                    if (network == connectivityManager?.activeNetwork) {
                                        if (blocked) trySend(false)
                                        else trySend(connectivityManager.getNetworkCapabilities(network).hasValidatedInternet())
                                    }
                                }
                                override fun onCapabilitiesChanged(network: android.net.Network, networkCapabilities: android.net.NetworkCapabilities) {
                                    if (network == connectivityManager?.activeNetwork) {
                                        trySend(networkCapabilities.hasValidatedInternet())
                                    }
                                }
                            }
                            var registered = false
                            if (connectivityManager != null) {
                                try {
                                    connectivityManager.registerDefaultNetworkCallback(callback)
                                    registered = true
                                } catch (_: Exception) {
                                    try {
                                        val request = android.net.NetworkRequest.Builder().addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
                                        connectivityManager.registerNetworkCallback(request, callback)
                                        registered = true
                                    } catch (_: Exception) {}
                                }
                                trySend(checkCurrentInternet())
                            } else {
                                trySend(true)
                            }
                            awaitClose {
                                if (registered && connectivityManager != null) {
                                    try {
                                        connectivityManager.unregisterNetworkCallback(callback)
                                    } catch (_: Exception) {}
                                }
                            }
                        }
                    }
                    val isOnlineState = remember { mutableStateOf(checkCurrentInternet()) }
                    LaunchedEffect(networkObserver) {
                        networkObserver.collect { online ->
                            isOnlineState.value = online
                        }
                    }
                    // Foreground lightweight safety poll so turning Wi-Fi off inside HomeScreen never waits for OS callback delays
                    LaunchedEffect(isUnlocked) {
                        while (true) {
                            kotlinx.coroutines.delay(1500L)
                            val latest = checkCurrentInternet()
                            if (latest != isOnlineState.value) {
                                isOnlineState.value = latest
                            }
                        }
                    }
                    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
                    DisposableEffect(lifecycleOwner) {
                        val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
                            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                                isOnlineState.value = checkCurrentInternet()
                            }
                        }
                        lifecycleOwner.lifecycle.addObserver(obs)
                        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
                    }
                    val isOnline = isOnlineState.value
                    
                    Box(modifier = Modifier.fillMaxSize()) {
                        AppNavigation(
                            otpViewModel = otpViewModel,
                            historyViewModel = historyViewModel,
                            settingsViewModel = settingsViewModel,
                            currentIntent = intentState,
                            isOnline = isOnline
                        )

                        var showOverlay by remember { mutableStateOf(false) }
                        var dismissedOffline by remember { mutableStateOf(false) }
                        LaunchedEffect(isOnline) {
                            if (!isOnline) {
                                kotlinx.coroutines.delay(350)
                                if (!dismissedOffline) showOverlay = true
                            } else {
                                dismissedOffline = false
                                settingsViewModel.refreshDevicePresenceFast()
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    try {
                                        com.opensourcebhaiya.otpsync.utils.OfflineOtpSyncManager.flushPendingOtps(
                                            context,
                                            settingsManager,
                                            firebaseManager
                                        )
                                    } catch (_: Exception) {}
                                }
                                if (showOverlay) {
                                    kotlinx.coroutines.delay(2000)
                                    showOverlay = false
                                }
                            }
                        }

                        androidx.compose.animation.AnimatedVisibility(
                            visible = showOverlay,
                            enter = androidx.compose.animation.fadeIn(animationSpec = androidx.compose.animation.core.tween(500)),
                            exit = androidx.compose.animation.fadeOut(animationSpec = androidx.compose.animation.core.tween(800))
                        ) {
                            val overlayInteraction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color(0xE60F0C16))
                                    .then(
                                        if (!isOnline) Modifier.clickable(interactionSource = overlayInteraction, indication = null) {}
                                        else Modifier
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                androidx.compose.animation.AnimatedContent(
                                    targetState = isOnline,
                                    transitionSpec = {
                                        androidx.compose.animation.core.tween<Float>(500).let { tween ->
                                            androidx.compose.animation.fadeIn(animationSpec = tween).togetherWith(androidx.compose.animation.fadeOut(animationSpec = tween))
                                        }
                                    },
                                    label = "offline_transition"
                                ) { currentlyOnline ->
                                    if (currentlyOnline) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Icon(Icons.Default.CheckCircle, contentDescription = "Online", tint = Color(0xFF10B981), modifier = Modifier.size(80.dp))
                                            Spacer(modifier = Modifier.height(16.dp))
                                            Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("internet_restored", currentLang), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 24.sp)
                                        }
                                    } else {
                                        val infiniteTransition = androidx.compose.animation.core.rememberInfiniteTransition(label = "pulse")
                                        val scale by infiniteTransition.animateFloat(
                                            initialValue = 0.9f,
                                            targetValue = 1.1f,
                                            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                                                animation = androidx.compose.animation.core.tween(1000, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                                                repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
                                            ),
                                            label = "scale"
                                        )
                                        val alpha by infiniteTransition.animateFloat(
                                            initialValue = 0.5f,
                                            targetValue = 1f,
                                            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                                                animation = androidx.compose.animation.core.tween(1000, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                                                repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
                                            ),
                                            label = "alpha"
                                        )
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Box(modifier = Modifier
                                                    .size(100.dp)
                                                    .graphicsLayer { scaleX = scale; scaleY = scale; this.alpha = alpha }
                                                    .background(Color(0x33EF4444), shape = androidx.compose.foundation.shape.CircleShape)
                                                )
                                                Icon(Icons.Default.SignalWifiOff, contentDescription = "Offline", tint = Color(0xFFEF4444), modifier = Modifier.size(64.dp))
                                            }
                                            Spacer(modifier = Modifier.height(16.dp))
                                            Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("no_internet_conn", currentLang), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 24.sp)
                                            Spacer(modifier = Modifier.height(8.dp))
                                            Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("no_internet_desc", currentLang), color = Color.Gray, fontSize = 14.sp)
                                            Spacer(modifier = Modifier.height(20.dp))
                                            TextButton(onClick = {
                                                dismissedOffline = true
                                                showOverlay = false
                                            }) {
                                                Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("continue_offline", currentLang), color = Color(0xFFE2C4FF))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // Lock Screen
                    Surface(modifier = Modifier.fillMaxSize().systemBarsPadding(), color = MaterialTheme.colorScheme.background) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("app_locked", currentLang), style = MaterialTheme.typography.headlineMedium)
                            Spacer(modifier = Modifier.height(16.dp))
                            if (authError != null) {
                                Text(authError!!, color = MaterialTheme.colorScheme.error)
                                Spacer(modifier = Modifier.height(16.dp))
                            }
                            Button(onClick = {
                                biometricHelper.authenticate(
                                    onSuccess = { isUnlocked = true },
                                    onError = { msg ->
                                        // Prevent permanent lockout if OS biometrics/screen lock were later disabled
                                        val bm = androidx.biometric.BiometricManager.from(this@MainActivity)
                                        val authenticators = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                                            androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG or androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
                                        } else {
                                            androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK or androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
                                        }
                                        val status = bm.canAuthenticate(authenticators)
                                        if (status == androidx.biometric.BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ||
                                            status == androidx.biometric.BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE) {
                                            settingsViewModel.setBiometricEnabled(false)
                                            isUnlocked = true
                                        } else {
                                            authError = msg
                                        }
                                    }
                                )
                            }) {
                                Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("unlock_btn", currentLang))
                            }
                        }
                    }
                    
                    // Trigger auth on launch
                    LaunchedEffect(Unit) {
                        biometricHelper.authenticate(
                            onSuccess = { isUnlocked = true },
                            onError = { msg ->
                                val bm = androidx.biometric.BiometricManager.from(this@MainActivity)
                                val authenticators = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                                    androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG or androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
                                } else {
                                    androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK or androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
                                }
                                val status = bm.canAuthenticate(authenticators)
                                if (status == androidx.biometric.BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ||
                                    status == androidx.biometric.BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE) {
                                    settingsViewModel.setBiometricEnabled(false)
                                    isUnlocked = true
                                } else {
                                    authError = msg
                                }
                            }
                        )
                    }
                }
            }
            } // end CompositionLocalProvider(LocalLayoutDirection)
        }
    } catch (t: Throwable) {
            android.util.Log.e("MainActivity", "Compose setContent failed to render", t)
            val activeCrash = lastCrash ?: android.util.Log.getStackTraceString(t)
            showNativeCrashDialog(activeCrash, crashPrefs)
        }
    }

    private fun showNativeCrashDialog(crashLog: String, crashPrefs: android.content.SharedPreferences) {
        try {
            val boundedCrash = if (crashLog.length > 12_000) crashLog.take(12_000) + "\n...[truncated]" else crashLog
            val scrollView = android.widget.ScrollView(this).apply {
                setPadding(40, 20, 40, 20)
            }
            val textView = android.widget.TextView(this).apply {
                text = boundedCrash
                setTextIsSelectable(true)
                textSize = 12f
                setTextColor(android.graphics.Color.LTGRAY)
                setBackgroundColor(android.graphics.Color.parseColor("#1E1926"))
                setPadding(24, 24, 24, 24)
            }
            scrollView.addView(textView)

            android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Oops! OTP Sync hit a bump \uD83D\uDE1E")
                .setMessage("The app encountered an error. Please report it so we can fix it immediately!\n\n\"Every bug is a feature waiting to be born.\" \uD83D\uDE80")
                .setView(scrollView)
                .setCancelable(false)
                .setPositiveButton("Report to Developer") { _, _ ->
                    try {
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText("Crash Log", boundedCrash))
                    } catch (_: Throwable) {}

                    val deviceId = OtpSyncApplication.getDiagnosticDeviceId(this)
                    val subject = "Crash Report: OTP Sync Android v${BuildConfig.VERSION_NAME}"
                    val body = "Device ID: $deviceId\nDevice: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} (Android ${android.os.Build.VERSION.RELEASE})\n\nCrash Log:\n$boundedCrash"
                    val uriText = "mailto:bug-report@opensourcebhaiya.com?" +
                        "subject=" + android.net.Uri.encode(subject) +
                        "&body=" + android.net.Uri.encode(body)
                    val emailIntent = Intent(Intent.ACTION_SENDTO).apply {
                        data = android.net.Uri.parse(uriText)
                        putExtra(Intent.EXTRA_EMAIL, arrayOf("bug-report@opensourcebhaiya.com"))
                        putExtra(Intent.EXTRA_SUBJECT, subject)
                        putExtra(Intent.EXTRA_TEXT, body)
                    }
                    try {
                        startActivity(Intent.createChooser(emailIntent, "Send crash report..."))
                    } catch (_: Throwable) {
                        try {
                            val genericIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "message/rfc822"
                                putExtra(Intent.EXTRA_EMAIL, arrayOf("bug-report@opensourcebhaiya.com"))
                                putExtra(Intent.EXTRA_SUBJECT, subject)
                                putExtra(Intent.EXTRA_TEXT, body)
                            }
                            startActivity(Intent.createChooser(genericIntent, "Send crash report..."))
                        } catch (_: Throwable) {}
                    }
                    crashPrefs.edit().remove("last_crash").commit()
                    finish()
                }
                .setNeutralButton("Copy & Restart") { _, _ ->
                    try {
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText("Crash Log", boundedCrash))
                        Toast.makeText(this, "Crash log copied to clipboard!", Toast.LENGTH_SHORT).show()
                    } catch (_: Throwable) {}
                    crashPrefs.edit().remove("last_crash").commit()
                    startActivity(Intent(this, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    })
                    finish()
                }
                .setNegativeButton("Dismiss") { _, _ ->
                    crashPrefs.edit().remove("last_crash").commit()
                    finish()
                }
                .show()
        } catch (e: Throwable) {
            android.util.Log.e("MainActivity", "Failed to show native crash dialog: ${e.message}")
        }
    }
}

