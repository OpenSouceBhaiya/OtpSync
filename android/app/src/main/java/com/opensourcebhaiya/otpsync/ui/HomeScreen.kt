package com.opensourcebhaiya.otpsync.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.SpanStyle
import android.content.Intent
import com.opensourcebhaiya.otpsync.ui.components.CustomToggle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.rotate
import com.opensourcebhaiya.otpsync.data.OtpEntity
import java.text.SimpleDateFormat
import java.util.*
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.platform.LocalContext
import android.widget.Toast
import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: OtpViewModel,
    historyViewModel: OtpHistoryViewModel,
    settingsViewModel: SettingsViewModel,
    isOnline: Boolean = true,
    onNavigateToSettings: (String?) -> Unit,
    onNavigateToScanner: () -> Unit,
    onNavigateToDevices: () -> Unit
) {
    val isSyncEnabled by settingsViewModel.isSyncEnabled.collectAsState()
    val context = LocalContext.current
    val isNotificationAccessGranted = androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    val isTrulyActive = isSyncEnabled && isNotificationAccessGranted && isOnline
    val historyState by historyViewModel.uiState.collectAsState()
    val allOtps = if (historyState is HistoryUiState.Success) {
        (historyState as HistoryUiState.Success).otps
    } else {
        emptyList()
    }
    val isSyncing by viewModel.isSyncing.collectAsState()
    
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var lifecycleTrigger by remember { mutableStateOf(0) }
    var snoozeTrigger by remember { mutableStateOf(0) }
    
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                lifecycleTrigger++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    
    val _trigger = lifecycleTrigger // ensure recomposition on resume
    
    val uiState by viewModel.uiState.collectAsState()
    val currentLang by settingsViewModel.appLanguage.collectAsState()
    val isInstantSyncEnabled by settingsViewModel.isInstantSyncEnabled.collectAsState()
    val isClipboardCopyEnabled by settingsViewModel.isClipboardCopyEnabled.collectAsState()
    val needsNotificationPermission = !isInstantSyncEnabled || !isNotificationAccessGranted
    // Display Over Other Apps is strictly optional; tap-to-copy notifications work without it (Play policy compliant)
    val needsClipboardPermission = !isClipboardCopyEnabled
    val isSmsDeclaredInManifest = remember {
        if (!com.opensourcebhaiya.otpsync.BuildConfig.SUPPORTS_DIRECT_SMS) false
        else {
            try {
                val info = context.packageManager.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_PERMISSIONS)
                info.requestedPermissions?.contains(android.Manifest.permission.RECEIVE_SMS) == true
            } catch (_: Exception) { false }
        }
    }
    val isSmsGranted = if (isSmsDeclaredInManifest) {
        androidx.core.content.ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.RECEIVE_SMS
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    } else true
    val anyPermissionMissing = needsNotificationPermission || needsClipboardPermission || (isSmsDeclaredInManifest && !isSmsGranted)
    
    var showPermissionPrompt by remember { mutableStateOf(false) }

    var showAddMenu by remember { mutableStateOf(false) }
    @OptIn(ExperimentalMaterial3Api::class)
    val sheetState = rememberModalBottomSheetState()
    
    LaunchedEffect(lifecycleTrigger, anyPermissionMissing) {
        if (anyPermissionMissing) {
            if (System.currentTimeMillis() >= com.opensourcebhaiya.otpsync.AppState.permissionPromptSnoozeUntilMs) {
                showPermissionPrompt = true
            }
        } else {
            showPermissionPrompt = false
        }
    }

    // 15-minute snooze reminder: if user tapped 'Remind Me Later', prompt again after 15 minutes while app is running
    LaunchedEffect(snoozeTrigger, anyPermissionMissing) {
        val snoozeUntil = com.opensourcebhaiya.otpsync.AppState.permissionPromptSnoozeUntilMs
        val remaining = snoozeUntil - System.currentTimeMillis()
        if (remaining > 0L && anyPermissionMissing) {
            kotlinx.coroutines.delay(remaining)
            if (anyPermissionMissing) {
                showPermissionPrompt = true
            }
        }
    }
    
    // ─── In-App Update Check (Semantic Version + Play Store vs Direct APK Routing) ───
    var activeUpdatePrompt by remember { mutableStateOf<com.opensourcebhaiya.otpsync.utils.UpdatePromptInfo?>(null) }

    LaunchedEffect(Unit) {
        // Delay slightly so Home UI renders cleanly first
        kotlinx.coroutines.delay(2500)
        try {
            val json = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val url = "https://raw.githubusercontent.com/OpenSouceBhaiya/OtpSync/main/version.json?ts=${System.currentTimeMillis() / 60_000L}"
                val conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 4500
                    readTimeout = 4500
                    useCaches = false
                    setRequestProperty("Cache-Control", "no-cache")
                    requestMethod = "GET"
                }
                try {
                    if (conn.responseCode in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else ""
                } finally {
                    conn.disconnect()
                }
            }
            activeUpdatePrompt = com.opensourcebhaiya.otpsync.utils.UpdateChecker.checkForUpdate(context, json)
        } catch (_: Exception) {
            // Silent — network unavailable or endpoint unreachable
        }
    }

    activeUpdatePrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = {
                if (!prompt.isMandatory) {
                    com.opensourcebhaiya.otpsync.utils.UpdateChecker.markUpdateDismissed(context, prompt.versionName)
                    activeUpdatePrompt = null
                }
            },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.SystemUpdate, contentDescription = null, tint = Color(0xFFE2C4FF), modifier = Modifier.size(28.dp))
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("update_available", currentLang), fontWeight = FontWeight.Bold, color = Color.White)
                }
            },
            text = {
                Column {
                    Text(
                        String.format(com.opensourcebhaiya.otpsync.data.AppStrings.get("update_out_fmt", currentLang), prompt.versionName),
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFE2C4FF)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    val bodyText = if (prompt.releaseNotes.isNotBlank()) {
                        prompt.releaseNotes
                    } else {
                        com.opensourcebhaiya.otpsync.data.AppStrings.get("update_desc", currentLang)
                    }
                    Text(
                        bodyText,
                        color = Color.LightGray,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        com.opensourcebhaiya.otpsync.utils.UpdateChecker.launchUpdateTarget(context, prompt)
                        if (!prompt.isMandatory) {
                            activeUpdatePrompt = null
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE2C4FF))
                ) {
                    Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("update_now", currentLang), color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = if (!prompt.isMandatory) {
                {
                    TextButton(onClick = {
                        com.opensourcebhaiya.otpsync.utils.UpdateChecker.markUpdateDismissed(context, prompt.versionName)
                        activeUpdatePrompt = null
                    }) {
                        Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("later_btn", currentLang), color = Color.LightGray)
                    }
                }
            } else null,
            containerColor = Color(0xFF1E1926)
        )
    }

    
    if (showPermissionPrompt) {
        val isSmsPermissionValid = if (isSmsDeclaredInManifest) {
            androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.RECEIVE_SMS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        } else true

        // Build list of missing permissions
        data class PermInfo(val icon: ImageVector, val title: String, val desc: String, val highlightTarget: String)
        val missingPerms = buildList {
            if (!isNotificationAccessGranted) add(PermInfo(
                icon = Icons.Default.Notifications,
                title = com.opensourcebhaiya.otpsync.data.AppStrings.get("notification_access_title", currentLang),
                desc = com.opensourcebhaiya.otpsync.data.AppStrings.get("perm_notif_desc", currentLang),
                highlightTarget = "notifications"
            ))
            if (isSmsDeclaredInManifest && !isSmsPermissionValid) add(PermInfo(
                icon = Icons.Default.Sms,
                title = com.opensourcebhaiya.otpsync.data.AppStrings.get("perm_sms_title", currentLang),
                desc = com.opensourcebhaiya.otpsync.data.AppStrings.get("perm_sms_desc", currentLang),
                highlightTarget = "sms"
            ))
        }

        if (missingPerms.isNotEmpty()) {
            AlertDialog(
                onDismissRequest = { 
                    showPermissionPrompt = false 
                    com.opensourcebhaiya.otpsync.AppState.permissionPromptSnoozeUntilMs = System.currentTimeMillis() + (15 * 60 * 1000L)
                    snoozeTrigger++
                },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFFF6B35).copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Warning, contentDescription = null,
                                tint = Color(0xFFFF6B35), modifier = Modifier.size(22.dp))
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("action_required", currentLang),
                                color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text(String.format(com.opensourcebhaiya.otpsync.data.AppStrings.get("permissions_missing_fmt", currentLang), missingPerms.size),
                                color = Color(0xFFFF6B35), fontSize = 12.sp)
                        }
                    }
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            com.opensourcebhaiya.otpsync.data.AppStrings.get("perm_required_intro", currentLang),
                            color = Color(0xFF9E9E9E), fontSize = 13.sp, lineHeight = 18.sp
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        missingPerms.forEach { perm ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0xFF2A2438))
                                    .clickable {
                                        showPermissionPrompt = false
                                        onNavigateToSettings(perm.highlightTarget)
                                    }
                                    .padding(14.dp)
                            ) {
                                Row(verticalAlignment = Alignment.Top) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Color(0xFFE2C4FF).copy(alpha = 0.15f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(perm.icon, contentDescription = null,
                                            tint = Color(0xFFE2C4FF), modifier = Modifier.size(18.dp))
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(perm.title, color = Color.White,
                                            fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(perm.desc, color = Color(0xFF9E9E9E),
                                            fontSize = 12.sp, lineHeight = 16.sp)
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(Color(0xFFE2C4FF))
                                                .clickable {
                                                    showPermissionPrompt = false
                                                    onNavigateToSettings(perm.highlightTarget)
                                                }
                                                .padding(horizontal = 12.dp, vertical = 5.dp)
                                        ) {
                                            Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("fix_now_arrow", currentLang), color = Color.Black,
                                                fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    if (missingPerms.size >= 2) {
                        Button(
                            onClick = {
                                showPermissionPrompt = false
                                onNavigateToSettings("both")
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE2C4FF)),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("fix_all_settings", currentLang), color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = { 
                        showPermissionPrompt = false 
                        com.opensourcebhaiya.otpsync.AppState.permissionPromptSnoozeUntilMs = System.currentTimeMillis() + (15 * 60 * 1000L)
                        snoozeTrigger++
                    }) {
                        Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("remind_later", currentLang), color = Color(0xFF9E9E9E), fontSize = 13.sp)
                    }
                },
                containerColor = Color(0xFF1E1828),
                shape = RoundedCornerShape(24.dp)
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF120F17)),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(max = 680.dp)
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Greeting
            item {
                val fullName = settingsViewModel.getManualUserName() ?: "User"
                
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    WavingHandGreeting(fullName = fullName, currentLang = currentLang)
                    
                    IconButton(
                        onClick = { showAddMenu = true },
                        modifier = Modifier
                            .size(48.dp)
                            .background(Color(0xFFE2C4FF).copy(alpha = 0.15f), RoundedCornerShape(12.dp))
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Link PC",
                            tint = Color(0xFFE2C4FF)
                        )
                    }
                }
            }

            // Removed state collections from here


            // Removed old revoked accounts banner (no accounts mode)





            // Show a compact notification engine status if sync is disabled
            if (!isSyncEnabled) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFFFFB020).copy(alpha = 0.15f))
                            .padding(16.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Warning, contentDescription = "Sync Disabled", tint = Color(0xFFFFB020))
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("notification_engine_paused_title", currentLang), color = Color(0xFFFFB020), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("notification_engine_paused_sub", currentLang), color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp)
                            }
                            Button(
                                onClick = { settingsViewModel.setSyncEnabled(true) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFB020))
                            ) {
                                Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("fix_btn", currentLang), color = Color.Black, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            item {
                val infinitePulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "system_dot_pulse")
                val dotAlpha by infinitePulse.animateFloat(
                    initialValue = 0.5f,
                    targetValue = 1.0f,
                    animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                        animation = androidx.compose.animation.core.tween(1200, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                        repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
                    ),
                    label = "dot_alpha"
                )
                val heroBorderColor by animateColorAsState(
                    targetValue = if (isTrulyActive) Color(0xFF7B61FF).copy(alpha = 0.35f)
                    else if (!isOnline) Color(0xFFEF4444).copy(alpha = 0.4f)
                    else Color.White.copy(alpha = 0.08f),
                    animationSpec = androidx.compose.animation.core.tween(500),
                    label = "hero_border"
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(
                            brush = Brush.verticalGradient(
                                colors = if (isTrulyActive) listOf(Color(0xFF26194E), Color(0xFF140D2B)) else listOf(Color(0xFF232326), Color(0xFF151517))
                            )
                        )
                        .border(
                            width = 1.dp,
                            color = heroBorderColor,
                            shape = RoundedCornerShape(24.dp)
                        )
                        .padding(24.dp)
                ) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            AnimatedContent(
                                targetState = Triple(isOnline, isSyncEnabled, isTrulyActive),
                                transitionSpec = {
                                    (fadeIn(androidx.compose.animation.core.tween(350)) + scaleIn(initialScale = 0.94f))
                                        .togetherWith(fadeOut(androidx.compose.animation.core.tween(220)))
                                },
                                label = "home_status_pill"
                            ) { (netOnline, syncOn, active) ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (!netOnline) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(12.dp),
                                            color = Color(0xFFEF4444),
                                            strokeWidth = 2.dp
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = com.opensourcebhaiya.otpsync.data.AppStrings.get("system_inactive", currentLang).uppercase(),
                                            color = Color(0xFFEF4444),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 0.5.sp
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier.size(10.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (active) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(10.dp)
                                                        .clip(CircleShape)
                                                        .background(Color(0xFF10B981).copy(alpha = dotAlpha * 0.4f))
                                                )
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(if (active) Color(0xFF10B981) else if (syncOn) Color(0xFFFFB020) else Color.Gray)
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        val statusText = if (!syncOn) com.opensourcebhaiya.otpsync.data.AppStrings.get("system_paused", currentLang).uppercase() else if (active) com.opensourcebhaiya.otpsync.data.AppStrings.get("system_active", currentLang).uppercase() else com.opensourcebhaiya.otpsync.data.AppStrings.get("setup_required", currentLang).uppercase()
                                        val statusColor = if (!syncOn) Color.Gray else if (active) Color(0xFF10B981) else Color(0xFFFFB020)
                                        Text(statusText, color = statusColor, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
                                    }
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (isSyncing) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color(0xFF10B981), strokeWidth = 2.dp)
                                    Spacer(modifier = Modifier.width(8.dp))
                                } else {
                                    IconButton(
                                        onClick = { 
                                            if (isSyncEnabled) {
                                                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                                                val capabilities = cm?.getNetworkCapabilities(cm.activeNetwork)
                                                val hasInternet = capabilities != null &&
                                                    capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                                                    capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                                                if (hasInternet) {
                                                    viewModel.fetchOtps()
                                                } else {
                                                    com.opensourcebhaiya.otpsync.utils.ToastManager.show(context, com.opensourcebhaiya.otpsync.data.AppStrings.get("no_internet_toast", currentLang), android.widget.Toast.LENGTH_LONG)
                                                }
                                            }
                                        },
                                        modifier = Modifier.size(32.dp),
                                        enabled = isSyncEnabled
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = "Manual Refresh", tint = if (isSyncEnabled) Color.White else Color.Gray, modifier = Modifier.size(20.dp))
                                    }
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                                CustomToggle(
                                    checked = isSyncEnabled,
                                    onCheckedChange = { isChecked ->
                                        settingsViewModel.setSyncEnabled(isChecked)
                                        if (isChecked && anyPermissionMissing) {
                                            showPermissionPrompt = true
                                        }
                                    }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(18.dp))
                        
                        // 24-Hour Timer Rule: If last OTP is older than 24h, reset to clean ready state
                        var homeNowMs by remember { mutableStateOf(System.currentTimeMillis()) }
                        LaunchedEffect(Unit) {
                            while (true) {
                                delay(15_000L)
                                homeNowMs = System.currentTimeMillis()
                            }
                        }
                        val (titleText, subText) = if (!isOnline) {
                            Pair(
                                com.opensourcebhaiya.otpsync.data.AppStrings.get("waiting_for_connection", currentLang),
                                com.opensourcebhaiya.otpsync.data.AppStrings.get("waiting_connection_sub", currentLang)
                            )
                        } else if (allOtps.isNotEmpty()) {
                            val diff = (homeNowMs - allOtps.first().receivedAt).coerceAtLeast(0L)
                            val seconds = diff / 1000
                            val minutes = seconds / 60
                            val hours = minutes / 60
                            if (hours >= 24) {
                                Pair(
                                    com.opensourcebhaiya.otpsync.data.AppStrings.get("system_ready", currentLang),
                                    com.opensourcebhaiya.otpsync.data.AppStrings.get("listening_otps", currentLang)
                                )
                            } else {
                                val hrUnit = com.opensourcebhaiya.otpsync.data.AppStrings.get("ago_hr", currentLang)
                                val minUnit = com.opensourcebhaiya.otpsync.data.AppStrings.get("ago_min", currentLang)
                                val agoText = if (hours > 0) {
                                    "$hours $hrUnit"
                                } else if (minutes > 0) {
                                    "$minutes $minUnit"
                                } else {
                                    com.opensourcebhaiya.otpsync.data.AppStrings.get("just_now", currentLang)
                                }
                                val lastPrefix = com.opensourcebhaiya.otpsync.data.AppStrings.get("last_otp_prefix", currentLang)
                                val formattedTitle = try {
                                    if (lastPrefix.contains("%s")) String.format(lastPrefix, agoText) else "$lastPrefix $agoText"
                                } catch (_: Exception) { "$lastPrefix $agoText" }
                                Pair(
                                    formattedTitle,
                                    com.opensourcebhaiya.otpsync.data.AppStrings.get("notification_engine_active", currentLang)
                                )
                            }
                        } else {
                            Pair(
                                com.opensourcebhaiya.otpsync.data.AppStrings.get("system_ready", currentLang),
                                com.opensourcebhaiya.otpsync.data.AppStrings.get("waiting_otps", currentLang)
                            )
                        }
                        
                        Text(titleText, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(subText, color = Color(0xFFA1A1AA), fontSize = 13.sp)
                    }
                }
            }

            // Stats Row 1
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    StatCard(
                        modifier = Modifier.weight(1f),
                        title = com.opensourcebhaiya.otpsync.data.AppStrings.get("stat_total_otps", currentLang),
                        value = allOtps.size.toString(),
                        subtext = com.opensourcebhaiya.otpsync.data.AppStrings.get("stat_extracted", currentLang),
                        icon = Icons.Default.Lock
                    )
                    StatCard(
                        modifier = Modifier.weight(1f),
                        title = com.opensourcebhaiya.otpsync.data.AppStrings.get("stat_success_rate", currentLang),
                        value = settingsViewModel.getRealSuccessRate(allOtps.size),
                        subtext = com.opensourcebhaiya.otpsync.data.AppStrings.get("stat_extraction", currentLang),
                        icon = Icons.Default.CheckCircle
                    )
                }
            }

            // Live OTP Feed
            item {
                Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("recent_otps", currentLang), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
                
                if (uiState is OtpUiState.Loading && allOtps.isEmpty()) {
                    LoadingWithTips(modifier = Modifier.fillMaxWidth().height(300.dp))
                } else if (uiState is OtpUiState.Error && allOtps.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.Warning, contentDescription = "Error", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(48.dp))
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("oops_error", currentLang), color = Color.White, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text((uiState as OtpUiState.Error).message, color = MaterialTheme.colorScheme.error, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            Spacer(modifier = Modifier.height(16.dp))
                            Button(onClick = { viewModel.fetchOtps() }) {
                                Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("retry_btn", currentLang))
                            }
                        }
                    }
                } else if (allOtps.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("no_otps_yet", currentLang), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            
            // Render up to 4 recent OTPs
            items(allOtps.take(4), key = { it.id }) { otp ->
                OtpListItemFeed(otp = otp, context = context, currentLang = currentLang)
            }
            
            item { Spacer(modifier = Modifier.height(16.dp)) } // Bottom padding for navbar
        }
    }

    if (showAddMenu) {
        ModalBottomSheet(
            onDismissRequest = { showAddMenu = false },
            sheetState = sheetState,
            containerColor = Color(0xFF1E1926),
            dragHandle = { BottomSheetDefaults.DragHandle(color = Color.Gray) }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp)
                    .padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("select_action_title", currentLang), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Spacer(modifier = Modifier.height(8.dp))

                
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable {
                        showAddMenu = false
                        onNavigateToScanner()
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF2D2938)
                ) {
                    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Computer, contentDescription = "Link PC", tint = Color(0xFF00FFA3), modifier = Modifier.size(32.dp))
                        Spacer(modifier = Modifier.width(16.dp))
                        Column {
                            Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("link_new_pc", currentLang), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("scan_qr_to_link", currentLang), color = Color.Gray, fontSize = 14.sp)
                        }
                    }
                }
                
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable {
                        showAddMenu = false
                        onNavigateToDevices()
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF2D2938)
                ) {
                    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Settings, contentDescription = "Manage Linked PCs", tint = Color(0xFF00FFA3), modifier = Modifier.size(32.dp))
                        Spacer(modifier = Modifier.width(16.dp))
                        Column {
                            Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("manage_linked_pcs_title", currentLang), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("manage_linked_pcs_sub", currentLang), color = Color.Gray, fontSize = 14.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun StatCard(modifier: Modifier = Modifier, title: String, value: String, subtext: String, icon: ImageVector) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(6.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(title, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(modifier = Modifier.height(4.dp))
            Text(value, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(modifier = Modifier.height(4.dp))
            Text(subtext, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun OtpListItemFeed(otp: OtpEntity, context: Context, currentLang: com.opensourcebhaiya.otpsync.data.AppLanguage) {
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    
    // Use actual expiresAt from DB (parsed from message), fallback to 10 min default if missing or invalid
    val expiresAtMs = otp.expiresAt?.takeIf { it > otp.receivedAt + 30_000L } ?: (otp.receivedAt + 10 * 60 * 1000L)
    var remainingMs by remember(otp.id, expiresAtMs) { mutableStateOf(expiresAtMs - System.currentTimeMillis()) }
    val isExpired = remainingMs <= 0
    
    LaunchedEffect(otp.id, expiresAtMs) {
        while (remainingMs > 0) {
            delay(1000L)
            remainingMs = expiresAtMs - System.currentTimeMillis()
        }
    }
    
    val timerText = if (isExpired) {
        com.opensourcebhaiya.otpsync.data.AppStrings.get("expired_tag", currentLang)
    } else {
        val totalSecs = (remainingMs / 1000).coerceAtLeast(0)
        val mins = totalSecs / 60
        val secs = totalSecs % 60
        if (mins > 0) "${mins}m ${secs}s" else "${secs}s"
    }
    val timerColor = when {
        isExpired -> androidx.compose.ui.graphics.Color(0xFFEF4444)  // red
        remainingMs < 60_000 -> androidx.compose.ui.graphics.Color(0xFFEF4444) // red under 1 min
        remainingMs < 3 * 60_000 -> androidx.compose.ui.graphics.Color(0xFFFFAA00) // orange under 3 min
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    }
    
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Row 1: Header (Avatar + Sender Name + Time on Left, Expiry Tag on Right)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                ) {
                    val firstLetter = otp.sender.take(1).uppercase()
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF3B2A6E)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(firstLetter, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    Column {
                        val tagRegex = Regex("(?i)(\\[|\\()\\s*(backend|instant)\\s*(\\]|\\))")
                        val cleanSender = otp.sender.replace(tagRegex, "").trim()
                        Text(
                            text = cleanSender,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val timeString = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(otp.receivedAt))
                        Text(
                            text = timeString,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                            fontSize = 11.sp
                        )
                    }
                }

                // Expiry timer pill
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(timerColor.copy(alpha = 0.12f))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = "⏱ $timerText",
                        color = timerColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Row 2: Code (Prominent) + Copy Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = otp.code,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.primary,
                    letterSpacing = 2.sp
                )

                TextButton(
                    onClick = {
                        com.opensourcebhaiya.otpsync.utils.ToastManager.copyToClipboard(context, "OTP", otp.code)
                        haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surface)
                ) {
                    Text(
                        text = com.opensourcebhaiya.otpsync.data.AppStrings.get("copy_action", currentLang),
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
            }

            // Row 3: Account / Email Details (Shows full Gmail ID)
            val tagRegex = Regex("(?i)(\\[|\\()\\s*(backend|instant)\\s*(\\]|\\))")
            val cleanAccount = otp.account.replace(tagRegex, "").trim()
            if (cleanAccount.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = cleanAccount,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    softWrap = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Row 4: Sent To Device Pill (Dedicated row with full width to prevent truncation)
            if (!otp.sentToDevices.isNullOrBlank()) {
                val rawSent = otp.sentToDevices
                val isOfflinePending = rawSent == com.opensourcebhaiya.otpsync.utils.OfflineOtpSyncManager.STATUS_OFFLINE_PENDING
                val isOfflineSkipped = rawSent == com.opensourcebhaiya.otpsync.utils.OfflineOtpSyncManager.STATUS_OFFLINE_SKIPPED
                val prefix = com.opensourcebhaiya.otpsync.data.AppStrings.get("sent_to_prefix", currentLang).ifEmpty { "Sent to" }
                val badgeBg = when {
                    isOfflinePending -> Color(0xFF3B2A06)
                    isOfflineSkipped -> Color(0xFF232530)
                    else -> Color(0xFF00382B)
                }
                val badgeBorder = when {
                    isOfflinePending -> Color(0xFFF59E0B).copy(alpha = 0.45f)
                    isOfflineSkipped -> Color(0xFF9CA3AF).copy(alpha = 0.35f)
                    else -> Color(0xFF00FFA3).copy(alpha = 0.35f)
                }
                val badgeTint = when {
                    isOfflinePending -> Color(0xFFFBBF24)
                    isOfflineSkipped -> Color(0xFF9CA3AF)
                    else -> Color(0xFF00FFA3)
                }
                val badgeText = when {
                    isOfflinePending -> com.opensourcebhaiya.otpsync.data.AppStrings.get("pending_pc_sync_offline", currentLang).ifEmpty { "Pending PC Sync (No Internet)" }
                    isOfflineSkipped -> com.opensourcebhaiya.otpsync.data.AppStrings.get("skipped_offline", currentLang).ifEmpty { "Skipped (Expired Offline)" }
                    else -> "$prefix $rawSent"
                }
                Spacer(modifier = Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(badgeBg)
                        .border(1.dp, badgeBorder, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Computer,
                            contentDescription = null,
                            tint = badgeTint,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = badgeText,
                            color = badgeTint,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            softWrap = true
                        )
                    }
                }
            }
        }
    }
}

var globalHasPlayedStartup = false

@Composable
fun WavingHandGreeting(fullName: String?, currentLang: com.opensourcebhaiya.otpsync.data.AppLanguage) {
    var isWaving by remember { mutableStateOf(!globalHasPlayedStartup) } // Auto-wave only once per session
    val rotation = remember { androidx.compose.animation.core.Animatable(0f) }

    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current

    LaunchedEffect(isWaving) {
        if (isWaving) {
            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
            rotation.animateTo(20f, animationSpec = androidx.compose.animation.core.tween(150))
            rotation.animateTo(-20f, animationSpec = androidx.compose.animation.core.tween(150))
            rotation.animateTo(20f, animationSpec = androidx.compose.animation.core.tween(150))
            rotation.animateTo(-20f, animationSpec = androidx.compose.animation.core.tween(150))
            rotation.animateTo(0f, animationSpec = androidx.compose.animation.core.tween(150))
            isWaving = false
            globalHasPlayedStartup = true
        }
    }

    // Fade + slide entrance
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        visible = true
    }

    androidx.compose.animation.AnimatedVisibility(
        visible = visible,
        enter = androidx.compose.animation.fadeIn(animationSpec = androidx.compose.animation.core.tween(400)) + 
                androidx.compose.animation.slideInVertically(initialOffsetY = { it / 2 }, animationSpec = androidx.compose.animation.core.tween(400))
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "👋",
                fontSize = 28.sp,
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null
                    ) {
                        if (!isWaving) isWaving = true
                    }
                    .graphicsLayer { 
                        rotationZ = rotation.value
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.7f, 0.7f)
                    }
            )
            Spacer(modifier = Modifier.width(8.dp))
            
            // Build the text with annotated string or just two texts
            val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            val greetingTime = when {
                hour < 12 -> com.opensourcebhaiya.otpsync.data.AppStrings.get("good_morning", currentLang)
                hour < 17 -> com.opensourcebhaiya.otpsync.data.AppStrings.get("good_afternoon", currentLang)
                else -> com.opensourcebhaiya.otpsync.data.AppStrings.get("good_evening", currentLang)
            }
            val displayFullName = fullName?.split(" ")?.joinToString(" ") { it.replaceFirstChar { char -> if (char.isLowerCase()) char.titlecase(java.util.Locale.getDefault()) else char.toString() } }
            
            val nameTransition = androidx.compose.animation.core.rememberInfiniteTransition(label = "name")
            val nameOffset by nameTransition.animateFloat(
                initialValue = 0f,
                targetValue = 2000f,
                animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                    animation = androidx.compose.animation.core.tween(3000, easing = androidx.compose.animation.core.LinearEasing),
                    repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
                ),
                label = "nameOffset"
            )

            Text(
                modifier = Modifier.weight(1f, fill = false).animateContentSize(),
                text = buildAnnotatedString {
                    append(if (displayFullName.isNullOrBlank()) greetingTime else "$greetingTime,\n")
                    if (!displayFullName.isNullOrBlank()) {
                        withStyle(
                            style = SpanStyle(
                                brush = Brush.linearGradient(
                                    colors = listOf(
                                        Color(0xFF40FFAA), 
                                        Color(0xFF4079FF), 
                                        Color(0xFF40FFAA), 
                                        Color(0xFF4079FF), 
                                        Color(0xFF40FFAA)
                                    ),
                                    start = androidx.compose.ui.geometry.Offset(nameOffset, 0f),
                                    end = androidx.compose.ui.geometry.Offset(nameOffset + 500f, 500f)
                                )
                            )
                        ) {
                            append(displayFullName)
                        }
                    }
                },
                fontWeight = FontWeight.Bold,
                fontSize = 24.sp,
                color = Color.White,
                lineHeight = 32.sp,
                maxLines = 3,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
    }
}

