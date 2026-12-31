package com.opensourcebhaiya.otpsync.ui

import android.app.Activity
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import com.opensourcebhaiya.otpsync.ui.theme.*

import androidx.compose.material.icons.filled.Computer

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    highlight: String? = null,
    onNavigateToDevices: () -> Unit,
    onNavigateToDiagnostics: () -> Unit = {},
    onResetToOnboarding: () -> Unit = {}
) {
    val currentLang by viewModel.appLanguage.collectAsState()
    var expandedLanguageDropdown by remember { mutableStateOf(false) }
    val languageMenuScrollState = rememberScrollState()

    LaunchedEffect(expandedLanguageDropdown) {
        if (expandedLanguageDropdown) {
            languageMenuScrollState.scrollTo(0)
        }
    }

    val context = LocalContext.current
    val scrollState = rememberScrollState()
    var scrollColumnCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var rcsCardCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var languageRowCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var contactUsCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var bugReportCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val rcsBringIntoView = remember { BringIntoViewRequester() }
    val languageBringIntoView = remember { BringIntoViewRequester() }
    val contactUsBringIntoView = remember { BringIntoViewRequester() }
    val bugReportBringIntoView = remember { BringIntoViewRequester() }

    suspend fun scrollTargetCleanly(targetCoords: LayoutCoordinates?, fallbackRequester: BringIntoViewRequester) {
        // Yield briefly so post-navigation layout measurements are finalized
        kotlinx.coroutines.delay(90)
        val parent = scrollColumnCoords
        if (parent != null && parent.isAttached && targetCoords != null && targetCoords.isAttached) {
            val localY = parent.localPositionOf(targetCoords, Offset.Zero).y
            val targetScroll = (localY - 140f).toInt().coerceIn(0, scrollState.maxValue)
            scrollState.animateScrollTo(targetScroll)
        } else {
            fallbackRequester.bringIntoView()
        }
    }

    val isSmsDeclaredInManifest = remember {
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
    var isNotificationAccessGranted = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    var canDrawOverlays = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) android.provider.Settings.canDrawOverlays(context) else true
    var isSmsPermissionGranted = if (isSmsDeclaredInManifest) androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECEIVE_SMS) == android.content.pm.PackageManager.PERMISSION_GRANTED else true

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var lifecycleTrigger by remember { mutableStateOf(0) }
    
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                lifecycleTrigger++
                val notifGranted = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

                // Sync notification listener permission state only; keep clipboardCopyEnabled decoupled
                // so 1-tap Copy notification works reliably even when Display Over Other Apps is skipped.
                if (viewModel.isInstantSyncEnabled.value != notifGranted) {
                    viewModel.setInstantSyncEnabled(notifGranted)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val notificationPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
        onResult = { _ ->
            // Launch the notification listener settings unconditionally after the prompt
            try {
                context.startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (e: Exception) {
                android.util.Log.e("Settings", "Failed to open notification settings", e)
            }
        }
    )

    var showNotificationDisclosure by remember { mutableStateOf(false) }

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
                                context.startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
                            }
                        } catch (e: Exception) {
                            android.util.Log.e("Settings", "Failed to open notification settings", e)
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
    
    val _trigger = lifecycleTrigger
    isNotificationAccessGranted = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    canDrawOverlays = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) android.provider.Settings.canDrawOverlays(context) else true
    isSmsPermissionGranted = if (isSmsDeclaredInManifest) androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECEIVE_SMS) == android.content.pm.PackageManager.PERMISSION_GRANTED else true

    val smsPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions(),
        onResult = { _ ->
            isSmsPermissionGranted = if (isSmsDeclaredInManifest) androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECEIVE_SMS) == android.content.pm.PackageManager.PERMISSION_GRANTED else true
        }
    )

    var showOverlayDisclosure by remember { mutableStateOf(false) }
    var showDeleteAllDialog by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var isDeletingData by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }

    if (showOverlayDisclosure) {
        AlertDialog(
            onDismissRequest = { showOverlayDisclosure = false },
            title = { Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("overlay_disclosure_title", currentLang), fontWeight = FontWeight.Bold, color = TextPrimary) },
            text = { Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("overlay_disclosure_body", currentLang), color = TextSecondary, style = MaterialTheme.typography.bodySmall) },
            confirmButton = {
                Button(onClick = {
                    showOverlayDisclosure = false
                    try {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            android.net.Uri.parse("package:${context.packageName}")
                        )
                        context.startActivity(intent)
                    } catch (e: Exception) {
                        try {
                            context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                        } catch (_: Exception) {}
                    }
                }) {
                    Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("overlay_grant_btn", currentLang))
                }
            },
            dismissButton = {
                TextButton(onClick = { showOverlayDisclosure = false }) {
                    Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("overlay_use_notif_btn", currentLang), color = TextSecondary)
                }
            },
            containerColor = MaterialTheme.colorScheme.surface
        )
    }

    if (showDeleteAllDialog) {
        AlertDialog(
            onDismissRequest = { if (!isDeletingData) showDeleteAllDialog = false },
            title = { Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("delete_all_data_title", currentLang), fontWeight = FontWeight.Bold, color = Color(0xFFFF5252)) },
            text = {
                if (isDeletingData) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(36.dp),
                            color = Color(0xFFFF5252),
                            strokeWidth = 3.dp
                        )
                        Text(
                            text = com.opensourcebhaiya.otpsync.data.AppStrings.get("deleting_data_status", currentLang),
                            color = TextPrimary,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = com.opensourcebhaiya.otpsync.data.AppStrings.get("deleting_data_sub", currentLang),
                            color = TextSecondary,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                } else {
                    Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("delete_all_data_confirm", currentLang), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(
                    enabled = !isDeletingData,
                    onClick = {
                        isDeletingData = true
                        viewModel.deleteAllUserData {
                            isDeletingData = false
                            showDeleteAllDialog = false
                            com.opensourcebhaiya.otpsync.utils.ToastManager.show(
                                context,
                                com.opensourcebhaiya.otpsync.data.AppStrings.get("data_deleted_toast", currentLang),
                                android.widget.Toast.LENGTH_LONG
                            )
                            onResetToOnboarding()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFE53935),
                        disabledContainerColor = Color(0xFFE53935).copy(alpha = 0.55f)
                    )
                ) {
                    if (isDeletingData) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("deleting_btn", currentLang), color = Color.White, fontWeight = FontWeight.Bold)
                    } else {
                        Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("delete_confirm_btn", currentLang), color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            },
            dismissButton = if (!isDeletingData) {
                {
                    TextButton(onClick = { showDeleteAllDialog = false }) {
                        Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("cancel_btn", currentLang), color = TextSecondary)
                    }
                }
            } else null,
            containerColor = MaterialTheme.colorScheme.surface
        )
    }

    Box(modifier = Modifier.fillMaxSize().background(DarkBackground), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = 600.dp)
                .fillMaxWidth()
                .fillMaxHeight()
                .verticalScroll(scrollState)
                .onGloballyPositioned { scrollColumnCoords = it }
                .padding(24.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Spacer(modifier = Modifier.height(24.dp))
            
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = com.opensourcebhaiya.otpsync.data.AppStrings.get("app_name", currentLang),
                    style = MaterialTheme.typography.headlineMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = com.opensourcebhaiya.otpsync.data.AppStrings.get("settings_title", currentLang),
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold
                )
            }
            
            Spacer(modifier = Modifier.height(48.dp))

            // General Settings
            Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("general_section", currentLang), style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(16.dp))

            SettingsItem(
                title = com.opensourcebhaiya.otpsync.data.AppStrings.get("linked_pcs_title", currentLang),
                subtitle = com.opensourcebhaiya.otpsync.data.AppStrings.get("linked_pcs_sub", currentLang),
                icon = Icons.Default.Computer,
                onClick = onNavigateToDevices
            )

            Spacer(modifier = Modifier.height(32.dp))

            // Sync Settings
            Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("sync_permissions_section", currentLang), style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(16.dp))
            
            var activeHighlight by remember { mutableStateOf(highlight) }
            val isFixAll = activeHighlight == "both"
            val allPermissionsGranted = isNotificationAccessGranted && canDrawOverlays && isSmsPermissionGranted

            LaunchedEffect(highlight, isNotificationAccessGranted, canDrawOverlays, isSmsPermissionGranted) {
                val targetIsAlreadyGranted = when (highlight) {
                    "notifications", "notification", "instant_sync" -> isNotificationAccessGranted
                    "overlay", "clipboard" -> canDrawOverlays
                    "sms" -> isSmsPermissionGranted
                    "both" -> allPermissionsGranted
                    else -> false
                }
                if (targetIsAlreadyGranted) {
                    activeHighlight = null
                } else if (highlight != null) {
                    activeHighlight = highlight
                    scrollState.animateScrollTo(0)
                    kotlinx.coroutines.delay(3500)
                    activeHighlight = null
                }
            }
            
            val infiniteTransition = androidx.compose.animation.core.rememberInfiniteTransition()
            val highlightAlpha by infiniteTransition.animateFloat(
                initialValue = 0f,
                targetValue = 0.4f,
                animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                    animation = androidx.compose.animation.core.tween(800, easing = androidx.compose.animation.core.FastOutLinearInEasing),
                    repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
                )
            )
            
            val isInstantSyncEnabled by viewModel.isInstantSyncEnabled.collectAsState()
            val isClipboardCopyEnabled by viewModel.isClipboardCopyEnabled.collectAsState()
            
            val permissionsHighlight = if (isFixAll && !allPermissionsGranted) highlightAlpha else 0f

            // When Fix All is clicked, animate the whole card only. When an individual permission is clicked, highlight only that row with red/coral accent (no green).
            // Do NOT highlight any permission that is already granted!
            val isHighlightNotif = !isFixAll && !isNotificationAccessGranted && activeHighlight in listOf("notifications", "notification", "instant_sync")
            val isHighlightOverlay = !isFixAll && !canDrawOverlays && activeHighlight in listOf("overlay", "clipboard")
            val isHighlightSms = !isFixAll && !isSmsPermissionGranted && activeHighlight == "sms"
            
            // Permissions Card (Merged Instant Sync & Clipboard)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (allPermissionsGranted) MaterialTheme.colorScheme.primary.copy(alpha = 0.1f) else Color(0xFFE53935).copy(alpha = (0.15f + permissionsHighlight).coerceIn(0f, 1f)))
                    .padding(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (allPermissionsGranted) Icons.Default.CheckCircle else Icons.Default.Warning,
                        contentDescription = null,
                        tint = if (allPermissionsGranted) MaterialTheme.colorScheme.primary else Color(0xFFE53935),
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = com.opensourcebhaiya.otpsync.data.AppStrings.get("background_engine_title", currentLang),
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = if (allPermissionsGranted) com.opensourcebhaiya.otpsync.data.AppStrings.get("background_engine_active_sub", currentLang) else com.opensourcebhaiya.otpsync.data.AppStrings.get("background_engine_setup_sub", currentLang),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
                
                Spacer(modifier = Modifier.height(16.dp))
                
                // Notification Permission
                val notifBg = if (isHighlightNotif) Color(0xFFE53935).copy(alpha = (0.35f + (highlightAlpha * 0.4f)).coerceIn(0f, 1f)) else Color.Transparent
                val notifBorder = if (isHighlightNotif) BorderStroke(1.5.dp, Color(0xFFFF5252).copy(alpha = (0.5f + highlightAlpha).coerceIn(0f, 1f))) else null
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(notifBg)
                        .then(if (notifBorder != null) Modifier.border(notifBorder, RoundedCornerShape(8.dp)) else Modifier)
                        .clickable {
                            if (!isNotificationAccessGranted) {
                                showNotificationDisclosure = true
                            } else {
                                try {
                                    val intent = Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                                    context.startActivity(intent)
                                } catch (e: Exception) {
                                    android.util.Log.e("Settings", "Failed to open notification settings", e)
                                }
                            }
                        }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("notification_access_title", currentLang), color = TextPrimary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(
                        checked = isNotificationAccessGranted,
                        onCheckedChange = null,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = MaterialTheme.colorScheme.primary,
                            uncheckedThumbColor = Color.Gray,
                            uncheckedTrackColor = Color.DarkGray
                        ),
                        modifier = Modifier.scale(0.8f)
                    )
                }
                
                if (!isNotificationAccessGranted && android.os.Build.VERSION.SDK_INT >= 33) {
                    Text(
                        com.opensourcebhaiya.otpsync.data.AppStrings.get("notification_access_hint", currentLang),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFFB020),
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
                
                // SMS Permission (only visible in distributions that declare SMS permissions like GitHub)
                if (isSmsDeclaredInManifest) {
                    val smsBg = if (isHighlightSms) Color(0xFFE53935).copy(alpha = (0.35f + (highlightAlpha * 0.4f)).coerceIn(0f, 1f)) else Color.Transparent
                    val smsBorder = if (isHighlightSms) BorderStroke(1.5.dp, Color(0xFFFF5252).copy(alpha = (0.5f + highlightAlpha).coerceIn(0f, 1f))) else null
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(smsBg)
                            .then(if (smsBorder != null) Modifier.border(smsBorder, RoundedCornerShape(8.dp)) else Modifier)
                            .clickable {
                                if (!isSmsPermissionGranted) {
                                    smsPermissionLauncher.launch(arrayOf(android.Manifest.permission.RECEIVE_SMS, android.Manifest.permission.READ_SMS))
                                } else {
                                    try {
                                        val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}"))
                                        context.startActivity(intent)
                                    } catch (e: Exception) {
                                        android.util.Log.e("Settings", "Failed to open app details", e)
                                    }
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("sms_extraction_title", currentLang), color = TextPrimary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Switch(
                            checked = isSmsPermissionGranted,
                            onCheckedChange = null,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = MaterialTheme.colorScheme.primary,
                                uncheckedThumbColor = Color.Gray,
                                uncheckedTrackColor = Color.DarkGray
                            ),
                            modifier = Modifier.scale(0.8f)
                        )
                    }
                }
                
                // Overlay Permission
                val overlayBg = if (isHighlightOverlay) Color(0xFFE53935).copy(alpha = (0.35f + (highlightAlpha * 0.4f)).coerceIn(0f, 1f)) else Color.Transparent
                val overlayBorder = if (isHighlightOverlay) BorderStroke(1.5.dp, Color(0xFFFF5252).copy(alpha = (0.5f + highlightAlpha).coerceIn(0f, 1f))) else null
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(overlayBg)
                        .then(if (overlayBorder != null) Modifier.border(overlayBorder, RoundedCornerShape(8.dp)) else Modifier)
                        .clickable {
                            if (canDrawOverlays) {
                                try {
                                    context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${context.packageName}")))
                                } catch (_: Exception) {}
                            } else {
                                showOverlayDisclosure = true
                            }
                        }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("appear_on_top_title", currentLang), color = TextPrimary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(
                        checked = canDrawOverlays,
                        onCheckedChange = null,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = MaterialTheme.colorScheme.primary,
                            uncheckedThumbColor = Color.Gray,
                            uncheckedTrackColor = Color.DarkGray
                        ),
                        modifier = Modifier.scale(0.8f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Notification Engine Info Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f))
                    .padding(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Notifications,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = com.opensourcebhaiya.otpsync.data.AppStrings.get("notification_engine_active", currentLang),
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = com.opensourcebhaiya.otpsync.data.AppStrings.get("notification_engine_desc", currentLang),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = com.opensourcebhaiya.otpsync.data.AppStrings.get("notification_engine_bullets", currentLang),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Compatibility & RCS Privacy Tip Card
            val highlightRcsState by viewModel.highlightRcsLimitation.collectAsState()
            val isRcsHighlighted = highlightRcsState || (highlight == "rcs_limitation")
            val rcsHighlightBg by animateColorAsState(
                targetValue = if (isRcsHighlighted) Color(0xFF2B2246) else Color(0xFF171422),
                animationSpec = tween(durationMillis = 700),
                label = "rcs_highlight_bg"
            )
            var rcsPulseTriggered by remember { mutableStateOf(false) }
            LaunchedEffect(highlightRcsState, highlight) {
                if (highlightRcsState || highlight == "rcs_limitation") {
                    scrollTargetCleanly(rcsCardCoords, rcsBringIntoView)
                    rcsPulseTriggered = true
                    kotlinx.coroutines.delay(450)
                    rcsPulseTriggered = false
                    kotlinx.coroutines.delay(1800)
                    viewModel.clearHighlightRcsLimitation()
                }
            }
            val rcsPulseScale by androidx.compose.animation.core.animateFloatAsState(
                targetValue = if (rcsPulseTriggered) 1.03f else 1f,
                animationSpec = tween(380, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                label = "rcs_pulse_scale"
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { rcsCardCoords = it }
                    .bringIntoViewRequester(rcsBringIntoView)
                    .graphicsLayer(scaleX = rcsPulseScale, scaleY = rcsPulseScale)
                    .clip(RoundedCornerShape(14.dp))
                    .background(rcsHighlightBg)
                    .border(
                        width = if (isRcsHighlighted) 1.5.dp else 1.dp,
                        color = if (isRcsHighlighted) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.08f),
                        shape = RoundedCornerShape(14.dp)
                    )
                    .padding(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = Color(0xFFFBBF24),
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = com.opensourcebhaiya.otpsync.data.AppStrings.get("os_limitation_title", currentLang),
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = com.opensourcebhaiya.otpsync.data.AppStrings.get("os_limitation_subtitle", currentLang),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.9f)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = com.opensourcebhaiya.otpsync.data.AppStrings.get("os_limitation_desc", currentLang),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    lineHeight = 19.sp
                )

                Spacer(modifier = Modifier.height(12.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF1E1B2E))
                        .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val steps = listOf(
                        com.opensourcebhaiya.otpsync.data.AppStrings.get("os_limitation_step1_label", currentLang) to com.opensourcebhaiya.otpsync.data.AppStrings.get("os_limitation_step1_text", currentLang),
                        com.opensourcebhaiya.otpsync.data.AppStrings.get("os_limitation_step2_label", currentLang) to com.opensourcebhaiya.otpsync.data.AppStrings.get("os_limitation_step2_text", currentLang),
                        com.opensourcebhaiya.otpsync.data.AppStrings.get("os_limitation_step3_label", currentLang) to com.opensourcebhaiya.otpsync.data.AppStrings.get("os_limitation_step3_text", currentLang)
                    )
                    steps.forEach { (num, stepText) ->
                        Row(verticalAlignment = Alignment.Top) {
                            Text(
                                text = num,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFE2C4FF),
                                modifier = Modifier.width(20.dp)
                            )
                            Text(
                                text = stepText,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextPrimary,
                                lineHeight = 17.sp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            try {
                                val launch = context.packageManager.getLaunchIntentForPackage("com.google.android.apps.messaging")
                                    ?: Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_APP_MESSAGING) }
                                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(launch)
                            } catch (_: Exception) {
                                com.opensourcebhaiya.otpsync.utils.ToastManager.show(context, "Open Google Messages > Settings > RCS chats", android.widget.Toast.LENGTH_SHORT)
                            }
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = com.opensourcebhaiya.otpsync.data.AppStrings.get("os_limitation_open_messages_btn", currentLang),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }

                    if (!com.opensourcebhaiya.otpsync.BuildConfig.SUPPORTS_DIRECT_SMS || android.os.Build.VERSION.SDK_INT >= 35) {
                        OutlinedButton(
                            onClick = {
                                try {
                                    val notifIntent = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                                        Intent(Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS)
                                    } else {
                                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra("android.provider.extra.APP_PACKAGE", context.packageName)
                                    }.apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    context.startActivity(notifIntent)
                                } catch (_: Exception) {
                                    try {
                                        val fallbackIntent = Intent(Settings.ACTION_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                                        context.startActivity(fallbackIntent)
                                    } catch (_: Exception) {}
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = com.opensourcebhaiya.otpsync.data.AppStrings.get("os_limitation_notif_settings_btn", currentLang),
                                style = MaterialTheme.typography.labelMedium,
                                color = TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = Color(0xFF34D399),
                        modifier = Modifier.size(16.dp).padding(top = 1.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (com.opensourcebhaiya.otpsync.BuildConfig.SUPPORTS_DIRECT_SMS) {
                            com.opensourcebhaiya.otpsync.data.AppStrings.get("os_limitation_footer_sms", currentLang)
                        } else {
                            com.opensourcebhaiya.otpsync.data.AppStrings.get("os_limitation_footer_play", currentLang)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFA7F3D0).copy(alpha = 0.85f),
                        lineHeight = 16.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(32.dp))


            // App Preferences Section
            Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("app_preferences_title", currentLang), style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(16.dp))

            val highlightLanguage by viewModel.highlightLanguage.collectAsState()
            val highlightLanguageColor: Color by animateColorAsState(
                targetValue = if (highlightLanguage) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                animationSpec = tween(durationMillis = 1000)
            )
            var highlightLanguageTriggered by remember { mutableStateOf(false) }

            LaunchedEffect(highlightLanguage) {
                if (highlightLanguage) {
                    scrollTargetCleanly(languageRowCoords, languageBringIntoView)
                    highlightLanguageTriggered = true
                    kotlinx.coroutines.delay(400)
                    highlightLanguageTriggered = false
                    kotlinx.coroutines.delay(1600)
                    viewModel.clearHighlightLanguage()
                }
            }

            val pulseLanguageScale by androidx.compose.animation.core.animateFloatAsState(
                targetValue = if (highlightLanguageTriggered) 1.05f else 1f,
                animationSpec = tween(400, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                label = "pulse_language_scale"
            )

            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = DarkSurface,
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    // Row 1: Language
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onGloballyPositioned { languageRowCoords = it }
                            .bringIntoViewRequester(languageBringIntoView)
                            .graphicsLayer(scaleX = pulseLanguageScale, scaleY = pulseLanguageScale)
                            .background(highlightLanguageColor, shape = RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = com.opensourcebhaiya.otpsync.data.AppStrings.get("change_app_language_title", currentLang),
                                color = TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = com.opensourcebhaiya.otpsync.data.AppStrings.get("change_app_language_sub", currentLang),
                                color = TextSecondary,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }

                        Box {
                            Surface(
                                onClick = { expandedLanguageDropdown = true },
                                shape = RoundedCornerShape(8.dp),
                                color = Color(0xFF1E2333)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = currentLang.displayName,
                                        color = TextPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Icon(
                                        imageVector = Icons.Default.ArrowDropDown,
                                        contentDescription = "Select Language",
                                        tint = TextSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            MaterialTheme(
                                shapes = MaterialTheme.shapes.copy(
                                    extraSmall = RoundedCornerShape(16.dp)
                                ),
                                colorScheme = MaterialTheme.colorScheme.copy(
                                    surface = Color(0xFF1E1829),
                                    surfaceContainer = Color(0xFF1E1829),
                                    surfaceContainerHighest = Color(0xFF1E1829)
                                )
                            ) {
                                DropdownMenu(
                                    expanded = expandedLanguageDropdown,
                                    onDismissRequest = { expandedLanguageDropdown = false },
                                    scrollState = languageMenuScrollState,
                                    modifier = Modifier
                                        .widthIn(min = 200.dp, max = 260.dp)
                                        .heightIn(max = 300.dp)
                                        .border(1.dp, Color(0xFF433959), RoundedCornerShape(16.dp))
                                ) {
                                    com.opensourcebhaiya.otpsync.data.AppLanguage.entries.forEach { lang ->
                                    val isSelected = lang == currentLang
                                    DropdownMenuItem(
                                        modifier = Modifier
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (isSelected) Color(0xFFE2C4FF).copy(alpha = 0.12f) else Color.Transparent),
                                        text = {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = lang.displayName,
                                                        color = if (isSelected) Color(0xFFE2C4FF) else TextPrimary,
                                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                        fontSize = 13.sp
                                                    )
                                                    Text(
                                                        text = lang.nativeName,
                                                        color = if (isSelected) Color(0xFFE2C4FF).copy(alpha = 0.7f) else TextSecondary,
                                                        fontSize = 11.sp
                                                    )
                                                }
                                                if (isSelected) {
                                                    Icon(
                                                        imageVector = Icons.Default.Check,
                                                        contentDescription = null,
                                                        tint = Color(0xFFE2C4FF),
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            }
                                        },
                                        onClick = {
                                            viewModel.setAppLanguage(lang)
                                            expandedLanguageDropdown = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    HorizontalDivider(color = Color.White.copy(alpha = 0.07f), thickness = 1.dp)
                    Spacer(modifier = Modifier.height(6.dp))

                    // Row 2: App Lock
                    val isBiometricEnabled by viewModel.isBiometricEnabled.collectAsState()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = com.opensourcebhaiya.otpsync.data.AppStrings.get("app_lock_title", currentLang),
                                color = TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = com.opensourcebhaiya.otpsync.data.AppStrings.get("app_lock_sub", currentLang),
                                color = TextSecondary,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }

                        Switch(
                            checked = isBiometricEnabled,
                            onCheckedChange = { enable ->
                                val activity = context as? androidx.fragment.app.FragmentActivity
                                if (enable) {
                                    if (activity != null) {
                                        val helper = BiometricHelper(activity)
                                        helper.authenticate(
                                            onSuccess = { viewModel.setBiometricEnabled(true) },
                                            onError = { 
                                                com.opensourcebhaiya.otpsync.utils.ToastManager.show(context, "${com.opensourcebhaiya.otpsync.data.AppStrings.get("verification_failed", currentLang)}: $it", android.widget.Toast.LENGTH_SHORT)
                                            }
                                        )
                                    } else {
                                        viewModel.setBiometricEnabled(true)
                                    }
                                } else {
                                    if (activity != null) {
                                        val helper = BiometricHelper(activity)
                                        helper.authenticate(
                                            onSuccess = { viewModel.setBiometricEnabled(false) },
                                            onError = { 
                                                com.opensourcebhaiya.otpsync.utils.ToastManager.show(context, "${com.opensourcebhaiya.otpsync.data.AppStrings.get("verification_failed", currentLang)}: $it", android.widget.Toast.LENGTH_SHORT)
                                            }
                                        )
                                    } else {
                                        com.opensourcebhaiya.otpsync.utils.ToastManager.show(context, com.opensourcebhaiya.otpsync.data.AppStrings.get("verification_failed", currentLang), android.widget.Toast.LENGTH_SHORT)
                                    }
                                }
                            }
                        )
                    }
                }
            }
            
            Spacer(modifier = Modifier.height(24.dp))
            
            // Help & Support Section
            Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("help_support_section", currentLang), style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            
            val highlightContactUs by viewModel.highlightContactUs.collectAsState()
            val highlightContactUsColor: Color by animateColorAsState(
                targetValue = if (highlightContactUs) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                animationSpec = tween(durationMillis = 1000)
            )
            var highlightContactUsTriggered by remember { mutableStateOf(false) }
            LaunchedEffect(highlightContactUs) {
                if (highlightContactUs) {
                    scrollTargetCleanly(contactUsCoords, contactUsBringIntoView)
                    highlightContactUsTriggered = true
                    kotlinx.coroutines.delay(400)
                    highlightContactUsTriggered = false
                    kotlinx.coroutines.delay(1600)
                    viewModel.clearHighlightContactUs()
                }
            }
            val contactUsPulseScale by androidx.compose.animation.core.animateFloatAsState(
                targetValue = if (highlightContactUsTriggered) 1.05f else 1f,
                animationSpec = tween(400, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                label = "contact_pulse_scale"
            )

            SettingsItem(
                title = com.opensourcebhaiya.otpsync.data.AppStrings.get("contact_us_title", currentLang),
                subtitle = com.opensourcebhaiya.otpsync.data.AppStrings.get("contact_us_sub", currentLang),
                icon = Icons.Default.Email,
                modifier = Modifier
                    .onGloballyPositioned { contactUsCoords = it }
                    .bringIntoViewRequester(contactUsBringIntoView)
                    .graphicsLayer(scaleX = contactUsPulseScale, scaleY = contactUsPulseScale)
                    .background(highlightContactUsColor, shape = RoundedCornerShape(8.dp)),
                onClick = {
                    try {
                        val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.opensourcebhaiya.com/contact"))
                        context.startActivity(intent)
                    } catch (e: Exception) {
                        android.util.Log.e("Settings", "Failed to open contact URL", e)
                    }
                }
            )
            
            val highlightBugReport by viewModel.highlightBugReport.collectAsState()
            val highlightColor: Color by animateColorAsState(
                targetValue = if (highlightBugReport) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                animationSpec = tween(durationMillis = 1000)
            )

            var highlightTriggered by remember { mutableStateOf(false) }
            LaunchedEffect(highlightBugReport) {
                if (highlightBugReport) {
                    scrollTargetCleanly(bugReportCoords, bugReportBringIntoView)
                    highlightTriggered = true
                    kotlinx.coroutines.delay(400)
                    highlightTriggered = false
                    kotlinx.coroutines.delay(1600)
                    viewModel.clearHighlightBugReport()
                }
            }
            
            val pulseScale by androidx.compose.animation.core.animateFloatAsState(
                targetValue = if (highlightTriggered) 1.05f else 1f,
                animationSpec = tween(400, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                label = "pulse_scale"
            )
            
            SettingsItem(
                title = com.opensourcebhaiya.otpsync.data.AppStrings.get("report_bug_title", currentLang),
                subtitle = com.opensourcebhaiya.otpsync.data.AppStrings.get("report_bug_sub", currentLang),
                icon = Icons.Default.BugReport,
                modifier = Modifier
                    .onGloballyPositioned { bugReportCoords = it }
                    .bringIntoViewRequester(bugReportBringIntoView)
                    .graphicsLayer(scaleX = pulseScale, scaleY = pulseScale)
                    .background(highlightColor, shape = RoundedCornerShape(8.dp)),
                onClick = {
                    try {
                        val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.opensourcebhaiya.com/bug-report"))
                        context.startActivity(intent)
                    } catch (e: Exception) {
                        android.util.Log.e("Settings", "Failed to open bug report URL", e)
                    }
                }
            )

            SettingsItem(
                title = com.opensourcebhaiya.otpsync.data.AppStrings.get("privacy_policy_title", currentLang),
                subtitle = com.opensourcebhaiya.otpsync.data.AppStrings.get("privacy_policy_sub", currentLang),
                icon = Icons.Default.Lock,
                onClick = {
                    try {
                        val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.opensourcebhaiya.com/legal/terms-of-service#s9"))
                        context.startActivity(intent)
                    } catch (e: Exception) {
                        android.util.Log.e("Settings", "Failed to open privacy policy URL", e)
                    }
                }
            )

            if (com.opensourcebhaiya.otpsync.BuildConfig.SHOW_DIAGNOSTICS) {
                SettingsItem(
                    title = com.opensourcebhaiya.otpsync.data.AppStrings.get("diagnostics_title", currentLang),
                    subtitle = com.opensourcebhaiya.otpsync.data.AppStrings.get("diagnostics_sub", currentLang),
                    icon = Icons.Default.Build,
                    onClick = onNavigateToDiagnostics
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            SettingsItem(
                title = com.opensourcebhaiya.otpsync.data.AppStrings.get("delete_all_data_title", currentLang),
                subtitle = com.opensourcebhaiya.otpsync.data.AppStrings.get("delete_all_data_sub", currentLang),
                icon = Icons.Default.DeleteForever,
                onClick = { showDeleteAllDialog = true }
            )

            // App Info
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable {
                        try {
                            val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.opensourcebhaiya.com"))
                            context.startActivity(intent)
                        } catch (e: Exception) {
                            android.util.Log.e("Settings", "Failed to open website URL", e)
                        }
                    }.padding(8.dp)
                ) {
                    Icon(
                        Icons.Default.Language,
                        contentDescription = "Website",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "www.opensourcebhaiya.com",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = "OTP Sync v${com.opensourcebhaiya.otpsync.BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
            
              Spacer(modifier = Modifier.height(20.dp))
          }
    }
}

@Composable
fun SettingsItem(title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(24.dp))
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, fontWeight = FontWeight.Bold, color = TextPrimary, fontSize = 15.sp)
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                lineHeight = 16.sp,
                softWrap = true
            )
        }
        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(24.dp))
    }
}

