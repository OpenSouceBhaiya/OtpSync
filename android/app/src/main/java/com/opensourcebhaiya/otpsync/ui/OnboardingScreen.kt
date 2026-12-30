package com.opensourcebhaiya.otpsync.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.opensourcebhaiya.otpsync.ui.components.CustomToggle
import com.opensourcebhaiya.otpsync.ui.theme.DarkBackground
import com.opensourcebhaiya.otpsync.ui.theme.TextPrimary
import com.opensourcebhaiya.otpsync.ui.theme.TextSecondary

data class OnboardingPage(
    val title: String,
    val description: String,
    val icon: ImageVector,
    val isSetupPage: Boolean = false,
    val isSyncMethodPage: Boolean = false
)

val onboardingPages = listOf(
    OnboardingPage(
        title = "OTPs from anywhere, to your PC",
        description = "OTP Sync captures one-time codes from Gmail, SMS, WhatsApp, and any app notification — then instantly beams them to your PC clipboard.",
        icon = Icons.Default.Sync
    ),
    OnboardingPage(
        title = "100% Private & Encrypted",
        description = "All OTPs are encrypted end-to-end on your device before being sent. Your codes never reach any third-party server — only your linked PC can decrypt them.",
        icon = Icons.Default.Lock
    ),
    OnboardingPage(
        title = "OTP Sync PC Companion",
        description = "Link your PC via our Chrome Extension. The moment an OTP arrives on your phone, it's decrypted and pasted to your PC clipboard automatically.",
        icon = Icons.Default.Computer
    ),
    OnboardingPage(
        title = "Setup Background Engines",
        description = "Enable these features so OTP Sync can capture your codes instantly and auto-copy them while you use other apps.",
        icon = Icons.Default.Sync, 
        isSetupPage = true
    )
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OnboardingScreen(
    onFinishOnboarding: () -> Unit,
    settingsViewModel: com.opensourcebhaiya.otpsync.ui.SettingsViewModel
) {
    val currentLang by settingsViewModel.appLanguage.collectAsState()

    val localizedPages = listOf(
        OnboardingPage(
            title = com.opensourcebhaiya.otpsync.data.AppStrings.get("onboarding_1_title", currentLang),
            description = com.opensourcebhaiya.otpsync.data.AppStrings.get("onboarding_1_desc", currentLang),
            icon = Icons.Default.Sync
        ),
        OnboardingPage(
            title = com.opensourcebhaiya.otpsync.data.AppStrings.get("onboarding_2_title", currentLang),
            description = com.opensourcebhaiya.otpsync.data.AppStrings.get("onboarding_2_desc", currentLang),
            icon = Icons.Default.Lock
        ),
        OnboardingPage(
            title = com.opensourcebhaiya.otpsync.data.AppStrings.get("onboarding_3_title", currentLang),
            description = com.opensourcebhaiya.otpsync.data.AppStrings.get("onboarding_3_desc", currentLang),
            icon = Icons.Default.Computer
        ),
        OnboardingPage(
            title = com.opensourcebhaiya.otpsync.data.AppStrings.get("onboarding_4_title", currentLang),
            description = com.opensourcebhaiya.otpsync.data.AppStrings.get("onboarding_4_desc", currentLang),
            icon = Icons.Default.Sync, 
            isSetupPage = true
        )
    )

    val pagerState = androidx.compose.foundation.pager.rememberPagerState(pageCount = { localizedPages.size })
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var showError by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var showNotificationDisclosure by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }

    androidx.compose.runtime.LaunchedEffect(showError) {
        if (showError) {
            kotlinx.coroutines.delay(4000)
            showError = false
        }
    }
    
    val notificationAccessLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
        onResult = { _ ->
            val isGranted = androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
            if (!isGranted) {
                settingsViewModel.setSyncEnabled(false)
                showError = true
            } else {
                showError = false
            }
        }
    )

    val notificationPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
        onResult = { _ ->
            try {
                notificationAccessLauncher.launch(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (e: Exception) {
                android.util.Log.e("Onboarding", "Failed to open notification settings", e)
            }
        }
    )
    
    
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top spacer
            Spacer(modifier = Modifier.height(48.dp))

            val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
            androidx.compose.runtime.LaunchedEffect(pagerState.currentPage) {
                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
            }

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.weight(1f)
            ) { position ->
                val page = localizedPages[position]
                
                // Remove outer calculation to avoid recomposition lag
                
                var isUnlocked by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                var rotationClicks by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(0) }
                val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
                
                // Animation states
                val rotationAngle by androidx.compose.animation.core.animateFloatAsState(
                    targetValue = rotationClicks * 360f,
                    animationSpec = androidx.compose.animation.core.tween(700, easing = androidx.compose.animation.core.FastOutSlowInEasing)
                )
                
                val bellRotation = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
                var isRinging by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                androidx.compose.runtime.LaunchedEffect(isRinging) {
                    if (isRinging) {
                        bellRotation.animateTo(20f, animationSpec = androidx.compose.animation.core.tween(100))
                        bellRotation.animateTo(-20f, animationSpec = androidx.compose.animation.core.tween(100))
                        bellRotation.animateTo(20f, animationSpec = androidx.compose.animation.core.tween(100))
                        bellRotation.animateTo(-20f, animationSpec = androidx.compose.animation.core.tween(100))
                        bellRotation.animateTo(0f, animationSpec = androidx.compose.animation.core.tween(100))
                        isRinging = false
                    }
                }
                
                var hasAnimated by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                androidx.compose.runtime.LaunchedEffect(pagerState.currentPage) {
                    if (pagerState.currentPage == position && !hasAnimated) {
                        hasAnimated = true
                        if (page.icon == Icons.Default.Sync) {
                            rotationClicks++
                        } else if (page.icon == Icons.Default.Notifications) {
                            if (!isRinging) isRinging = true
                        } else if (page.icon == Icons.Default.Lock) {
                            isUnlocked = true
                            kotlinx.coroutines.delay(500)
                            isUnlocked = false
                        }
                    }
                }

                val displayIcon = if (page.icon == Icons.Default.Lock && isUnlocked) {
                    androidx.compose.material.icons.Icons.Default.LockOpen
                } else {
                    page.icon
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(androidx.compose.foundation.rememberScrollState())
                        .animateContentSize()
                        .padding(32.dp)
                        .graphicsLayer {
                            val currentOffset = (pagerState.currentPage - position) + pagerState.currentPageOffsetFraction
                            val currentScale = 1f - 0.2f * kotlin.math.abs(currentOffset)
                            val currentAlpha = 1f - 0.5f * kotlin.math.abs(currentOffset)
                            
                            scaleX = currentScale
                            scaleY = currentScale
                            this.alpha = currentAlpha
                            translationX = currentOffset * 100f
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(120.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f))
                            .clickable(
                                interactionSource = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                indication = null
                            ) {
                                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                if (page.icon == Icons.Default.Lock) {
                                    isUnlocked = !isUnlocked
                                } else if (page.icon == Icons.Default.Sync) {
                                    rotationClicks++
                                } else if (page.icon == Icons.Default.Notifications) {
                                    if (!isRinging) isRinging = true
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = displayIcon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .size(64.dp)
                                .graphicsLayer { 
                                    rotationZ = when (page.icon) {
                                        Icons.Default.Sync -> rotationAngle
                                        Icons.Default.Notifications -> bellRotation.value
                                        else -> 0f
                                    }
                                }
                        )
                    }
                    Spacer(modifier = Modifier.height(48.dp))
                    Text(
                        text = page.title,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = page.description,
                        fontSize = 16.sp,
                        color = TextSecondary,
                        textAlign = TextAlign.Center,
                        lineHeight = 24.sp
                    )

                    if (page.isSetupPage) {
                        Spacer(modifier = Modifier.height(32.dp))
                        
                        // Background Clipboard State
                        var canDrawOverlays by androidx.compose.runtime.remember { 
                            androidx.compose.runtime.mutableStateOf(android.provider.Settings.canDrawOverlays(context))
                        }
                        var isNotificationAccessGranted by androidx.compose.runtime.remember {
                            androidx.compose.runtime.mutableStateOf(androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName))
                        }
                        var triedOverlay by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                        var showOverlayDisclosure by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                        
                        val overlayLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                            contract = androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
                            onResult = { _ ->
                                canDrawOverlays = android.provider.Settings.canDrawOverlays(context)
                                showError = false
                            }
                        )
                        var isSmsPermissionGranted by androidx.compose.runtime.remember {
                            androidx.compose.runtime.mutableStateOf(false)
                        }
                        val smsPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                            contract = androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions(),
                            onResult = { _ ->
                                val granted = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECEIVE_SMS) == android.content.pm.PackageManager.PERMISSION_GRANTED
                                isSmsPermissionGranted = granted
                                showError = false
                            }
                        )
                        val isSmsDeclaredInManifest = androidx.compose.runtime.remember {
                            if (!com.opensourcebhaiya.otpsync.BuildConfig.SUPPORTS_DIRECT_SMS) false
                            else {
                                try {
                                    val info = context.packageManager.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_PERMISSIONS)
                                    info.requestedPermissions?.contains(android.Manifest.permission.RECEIVE_SMS) == true
                                } catch (_: Exception) {
                                    false
                                }
                            }
                        }
                        androidx.compose.runtime.LaunchedEffect(isSmsDeclaredInManifest) {
                            isSmsPermissionGranted = if (isSmsDeclaredInManifest) {
                                androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECEIVE_SMS) == android.content.pm.PackageManager.PERMISSION_GRANTED
                            } else true
                        }

                        // Recheck permissions when returning to app
                        val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
                        androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
                            val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                                if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                                    canDrawOverlays = android.provider.Settings.canDrawOverlays(context)
                                    isNotificationAccessGranted = androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
                                    isSmsPermissionGranted = if (isSmsDeclaredInManifest) androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECEIVE_SMS) == android.content.pm.PackageManager.PERMISSION_GRANTED else true
                                    // Update permission state
                                    if (isNotificationAccessGranted) {
                                        settingsViewModel.setSyncEnabled(true)
                                    }
                                    if (!canDrawOverlays && triedOverlay) {
                                        // they tried overlay but didn't grant it, we can ignore this here since launcher handles error
                                    }
                                }
                            }
                            lifecycleOwner.lifecycle.addObserver(observer)
                            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                        }
                        
                        Row(
                            modifier = Modifier
                                .fillMaxWidth(0.9f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("instant_sync", currentLang), fontWeight = FontWeight.Bold, color = TextPrimary, fontSize = 16.sp)
                                Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("engine_running_sub", currentLang), color = TextSecondary, fontSize = 12.sp)
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            CustomToggle(
                                checked = isNotificationAccessGranted,
                                onCheckedChange = { isChecked ->
                                    if (isChecked) {
                                        if (!isNotificationAccessGranted) {
                                            showNotificationDisclosure = true
                                        } else {
                                            settingsViewModel.setSyncEnabled(true)
                                        }
                                    } else {
                                        try {
                                            val intent = Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                                            context.startActivity(intent)
                                        } catch (e: Exception) {
                                            android.util.Log.e("Onboarding", "Failed to open notification settings", e)
                                        }
                                    }
                                }
                            )
                        }
                        
                        Spacer(modifier = Modifier.height(16.dp))
                        
                        Row(
                            modifier = Modifier
                                .fillMaxWidth(0.9f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("clipboard_auto_copy", currentLang), fontWeight = FontWeight.Bold, color = TextPrimary, fontSize = 16.sp)
                                Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("appear_on_top_title", currentLang), color = TextSecondary, fontSize = 12.sp)
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            CustomToggle(
                                checked = canDrawOverlays,
                                onCheckedChange = { isChecked ->
                                    if (isChecked) {
                                        showOverlayDisclosure = true
                                    } else {
                                        try {
                                            val intent = Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${context.packageName}"))
                                            context.startActivity(intent)
                                        } catch (e: Exception) {
                                            android.util.Log.e("Onboarding", "Failed to open overlay settings", e)
                                        }
                                    }
                                }
                            )
                        }

                        if (showOverlayDisclosure) {
                            AlertDialog(
                                onDismissRequest = { showOverlayDisclosure = false },
                                title = { Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("overlay_disclosure_title", currentLang), fontWeight = FontWeight.Bold, color = TextPrimary) },
                                text = { Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("overlay_disclosure_body", currentLang), color = TextSecondary, style = MaterialTheme.typography.bodySmall) },
                                confirmButton = {
                                    Button(onClick = {
                                        showOverlayDisclosure = false
                                        triedOverlay = true
                                        try {
                                            val intent = Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${context.packageName}"))
                                            overlayLauncher.launch(intent)
                                        } catch (e: Exception) {
                                            try {
                                                overlayLauncher.launch(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                                            } catch (e2: Exception) {
                                                android.util.Log.e("Onboarding", "Failed to open overlay settings", e2)
                                            }
                                        }
                                    }) {
                                        Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("overlay_grant_btn", currentLang))
                                    }
                                },
                                dismissButton = {
                                    TextButton(onClick = {
                                        showOverlayDisclosure = false
                                        triedOverlay = true
                                    }) {
                                        Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("overlay_use_notif_btn", currentLang), color = TextSecondary)
                                    }
                                },
                                containerColor = MaterialTheme.colorScheme.surface
                            )
                        }

                        if (isSmsDeclaredInManifest) {
                            Spacer(modifier = Modifier.height(16.dp))

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth(0.9f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("sms_extraction_title", currentLang), fontWeight = FontWeight.Bold, color = TextPrimary, fontSize = 16.sp)
                                    Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("engine_running_sub", currentLang), color = TextSecondary, fontSize = 12.sp)
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                CustomToggle(
                                    checked = isSmsPermissionGranted,
                                    onCheckedChange = { isChecked ->
                                        if (isChecked) {
                                            smsPermissionLauncher.launch(arrayOf(android.Manifest.permission.RECEIVE_SMS, android.Manifest.permission.READ_SMS))
                                        } else {
                                            try {
                                                val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}"))
                                                context.startActivity(intent)
                                            } catch (e: Exception) {
                                                android.util.Log.e("Onboarding", "Failed to open app details", e)
                                            }
                                        }
                                    }
                                )
                            }
                        }
                        
                        val isAllPermissionsGranted = isNotificationAccessGranted && (!isSmsDeclaredInManifest || isSmsPermissionGranted)

                        val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
                        androidx.compose.runtime.LaunchedEffect(isAllPermissionsGranted) {
                            if (isAllPermissionsGranted) {
                                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                            }
                        }

                        androidx.compose.animation.AnimatedVisibility(visible = isAllPermissionsGranted) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
                                Icon(Icons.Default.CheckCircle, contentDescription = "Ready", tint = Color(0xFF10B981), modifier = Modifier.size(48.dp))
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("all_set_ready", currentLang), color = Color(0xFF10B981), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Bottom section
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    repeat(localizedPages.size) { index ->
                        val isSelected = pagerState.currentPage == index
                        val width by animateDpAsState(targetValue = if (isSelected) 24.dp else 8.dp)
                        Box(
                            modifier = Modifier
                                .height(8.dp)
                                .width(width)
                                .clip(CircleShape)
                                .background(if (isSelected) MaterialTheme.colorScheme.primary else Color.DarkGray)
                        )
                    }
                }
                
                Spacer(modifier = Modifier.height(32.dp))

                if (pagerState.currentPage == localizedPages.size - 1) {
                    Button(
                        onClick = {
                            settingsViewModel.setBackendSyncEnabled(false)
                            settingsViewModel.setNotificationOnlyMode(true)
                            settingsViewModel.setSyncEnabled(true)
                            onFinishOnboarding()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 32.dp, vertical = 16.dp),
                        modifier = Modifier.fillMaxWidth(0.9f)
                    ) {
                        Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("finish_setup", currentLang), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                } else {
                    Button(
                        onClick = {
                            scope.launch {
                                pagerState.animateScrollToPage(pagerState.currentPage + 1)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
                    ) {
                        Icon(Icons.Default.ArrowForward, contentDescription = "Next", tint = Color.White)
                    }
                }
            }
        }
        
        androidx.compose.animation.AnimatedVisibility(
            visible = showError,
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFFE53935))
                    .clickable { showError = false }
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    com.opensourcebhaiya.otpsync.data.AppStrings.get("permission_warning", currentLang),
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    fontSize = 14.sp
                )
            }
        }

        if (showNotificationDisclosure) {
            AlertDialog(
                onDismissRequest = { showNotificationDisclosure = false },
                title = { Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("disclosure_notif_title", currentLang), fontWeight = FontWeight.Bold, color = TextPrimary) },
                text = {
                    Column {
                        Text(
                            com.opensourcebhaiya.otpsync.data.AppStrings.get("disclosure_notif_body", currentLang),
                            color = TextSecondary,
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        TextButton(
                            onClick = {
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.opensourcebhaiya.com/legal/terms-of-service#s9")))
                                } catch (_: Exception) {}
                            },
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("disclosure_read_policy", currentLang), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            showNotificationDisclosure = false
                            try {
                                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                                    androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                                ) {
                                    notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    notificationAccessLauncher.launch(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
                                }
                            } catch (e: Exception) {
                                android.util.Log.e("Onboarding", "Failed to open notification settings", e)
                            }
                        }
                    ) {
                        Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("continue_btn", currentLang))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showNotificationDisclosure = false }) {
                        Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("cancel_btn", currentLang), color = TextSecondary)
                    }
                },
                containerColor = MaterialTheme.colorScheme.surface
            )
        }
    }
}
