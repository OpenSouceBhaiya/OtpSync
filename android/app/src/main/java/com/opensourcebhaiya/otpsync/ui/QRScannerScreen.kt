package com.opensourcebhaiya.otpsync.ui

import android.Manifest
import android.content.Context
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import java.util.concurrent.Executors

@android.annotation.SuppressLint("UnsafeOptInUsageError")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QRScannerScreen(
    onNavigateBack: () -> Unit,
    onQrCodeScanned: (String) -> Unit
) {
    val context = LocalContext.current
    val currentLang = remember { com.opensourcebhaiya.otpsync.data.SettingsManager(context).getAppLanguage() }
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasCameraPermission = isGranted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    if (!hasCameraPermission) {
        Box(modifier = Modifier.fillMaxSize().background(Color(0xFF0D0B12)), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("camera_perm_required", currentLang), color = Color.White)
                Spacer(modifier = Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = onNavigateBack) {
                        Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("back_btn", currentLang), color = Color.White)
                    }
                    Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                        Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("grant_permission", currentLang))
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = {
                    try {
                        context.startActivity(
                            android.content.Intent(
                                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.parse("package:${context.packageName}")
                            )
                        )
                    } catch (_: Exception) {}
                }) {
                    Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("open_app_settings", currentLang), color = Color(0xFFE2C4FF))
                }
            }
        }
        return
    }

    var scannedValue by remember { mutableStateOf<String?>(null) }
    var pendingWebUrl by remember { mutableStateOf<String?>(null) }
    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }
    val scanner = remember {
        BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build()
        )
    }

    val isDisposed = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    var hasNavigatedBack by remember { mutableStateOf(false) }
    val safeNavigateBack: () -> Unit = {
        if (!hasNavigatedBack) {
            hasNavigatedBack = true
            onNavigateBack()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            isDisposed.set(true)
            try { scanner.close() } catch (_: Exception) {}
            try { cameraExecutor.shutdown() } catch (_: Exception) {}
        }
    }
    
    // Telegram-style floating target animation
    val infiniteTransition = rememberInfiniteTransition()
    val scanLineOffset by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        )
    )

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        // Camera Preview
        AndroidView(
            factory = { ctx ->
                val previewView = PreviewView(ctx).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    implementationMode = PreviewView.ImplementationMode.PERFORMANCE
                }
                val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)

                cameraProviderFuture.addListener({
                    try {
                        val cameraProvider = cameraProviderFuture.get()
                        val preview = Preview.Builder().build().also {
                            it.setSurfaceProvider(previewView.surfaceProvider)
                        }

                        val resolutionSelector = androidx.camera.core.resolutionselector.ResolutionSelector.Builder()
                            .setResolutionStrategy(
                                androidx.camera.core.resolutionselector.ResolutionStrategy(
                                    Size(1280, 720),
                                    androidx.camera.core.resolutionselector.ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                                )
                            )
                            .build()
                        val imageAnalysis = ImageAnalysis.Builder()
                            .setResolutionSelector(resolutionSelector)
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()

                        imageAnalysis.setAnalyzer(cameraExecutor) { imageProxy ->
                            val mediaImage = imageProxy.image
                            if (mediaImage != null && scannedValue == null && !isDisposed.get()) {
                                try {
                                    val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
                                    scanner.process(image)
                                        .addOnSuccessListener { barcodes ->
                                            for (barcode in barcodes) {
                                                barcode.rawValue?.let { value ->
                                                    if (scannedValue == null) {
                                                        scannedValue = value
                                                    }
                                                }
                                            }
                                        }
                                        .addOnCompleteListener {
                                            imageProxy.close()
                                        }
                                } catch (_: Exception) {
                                    imageProxy.close()
                                }
                            } else {
                                imageProxy.close()
                            }
                        }

                        cameraProvider.unbindAll()
                        cameraProvider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            imageAnalysis
                        )
                    } catch (e: Exception) {
                        android.util.Log.e("QRScanner", "Camera setup failed", e)
                    }
                }, ContextCompat.getMainExecutor(ctx))

                previewView
            },
            modifier = Modifier.fillMaxSize()
        )

        // Overlay with cutout and Telegram-style animated border
        Canvas(modifier = Modifier.fillMaxSize()) {
            val canvasWidth = size.width
            val canvasHeight = size.height
            val boxSize = canvasWidth * 0.7f
            val boxRect = Rect(
                left = (canvasWidth - boxSize) / 2,
                top = (canvasHeight - boxSize) / 2,
                right = (canvasWidth + boxSize) / 2,
                bottom = (canvasHeight + boxSize) / 2
            )

            // Dimmed background
            val path = Path().apply {
                addRect(Rect(0f, 0f, canvasWidth, canvasHeight))
                addRoundRect(
                    androidx.compose.ui.geometry.RoundRect(
                        rect = boxRect,
                        cornerRadius = CornerRadius(32f, 32f)
                    )
                )
                fillType = PathFillType.EvenOdd
            }
            drawPath(path, color = Color.Black.copy(alpha = 0.7f))

            // Animated scanning line
            val lineY = boxRect.top + (boxRect.height * scanLineOffset)
            drawLine(
                color = Color(0xFF10B981).copy(alpha = 0.6f),
                start = Offset(boxRect.left + 20f, lineY),
                end = Offset(boxRect.right - 20f, lineY),
                strokeWidth = 4f
            )
            
            // Telegram-style corner brackets
            val bracketLength = 60f
            val bracketStroke = 12f
            val bracketColor = Color(0xFF10B981)
            
            // Top Left
            drawLine(bracketColor, Offset(boxRect.left, boxRect.top), Offset(boxRect.left + bracketLength, boxRect.top), bracketStroke)
            drawLine(bracketColor, Offset(boxRect.left, boxRect.top), Offset(boxRect.left, boxRect.top + bracketLength), bracketStroke)
            // Top Right
            drawLine(bracketColor, Offset(boxRect.right, boxRect.top), Offset(boxRect.right - bracketLength, boxRect.top), bracketStroke)
            drawLine(bracketColor, Offset(boxRect.right, boxRect.top), Offset(boxRect.right, boxRect.top + bracketLength), bracketStroke)
            // Bottom Left
            drawLine(bracketColor, Offset(boxRect.left, boxRect.bottom), Offset(boxRect.left + bracketLength, boxRect.bottom), bracketStroke)
            drawLine(bracketColor, Offset(boxRect.left, boxRect.bottom), Offset(boxRect.left, boxRect.bottom - bracketLength), bracketStroke)
            // Bottom Right
            drawLine(bracketColor, Offset(boxRect.right, boxRect.bottom), Offset(boxRect.right - bracketLength, boxRect.bottom), bracketStroke)
            drawLine(bracketColor, Offset(boxRect.right, boxRect.bottom), Offset(boxRect.right, boxRect.bottom - bracketLength), bracketStroke)
        }

        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onNavigateBack,
                modifier = Modifier
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(Color.Black.copy(alpha = 0.5f))
            ) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Spacer(modifier = Modifier.width(16.dp))
            Text(
                com.opensourcebhaiya.otpsync.data.AppStrings.get("link_pc_title", currentLang),
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
        
        // Footer Text
        Text(
            com.opensourcebhaiya.otpsync.data.AppStrings.get("scan_pc_screen_hint", currentLang),
            color = Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 64.dp)
                .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                .padding(horizontal = 24.dp, vertical = 12.dp)
        )

        // Success / Validation Overlay
        if (scannedValue != null) {
            val raw = scannedValue!!
            val parsedSyncUri = try { android.net.Uri.parse(raw) } catch (_: Exception) { null }
            val qrHost = parsedSyncUri?.host?.lowercase() ?: ""
            val qrPath = parsedSyncUri?.path ?: ""
            val isMailSyncPayload = parsedSyncUri?.scheme?.lowercase() == "https" &&
                (qrHost == "www.opensourcebhaiya.com" || qrHost == "opensourcebhaiya.com") &&
                qrPath.contains("connect") &&
                raw.contains("uuid=") && raw.contains("&key=")
            val syncUuid = parsedSyncUri?.getQueryParameter("uuid")?.trim() ?: ""
            val syncUid = parsedSyncUri?.getQueryParameter("uid")?.trim() ?: ""
            val syncKey = parsedSyncUri?.getQueryParameter("key")?.trim() ?: ""
            val syncKeyLen = try { android.util.Base64.decode(syncKey, android.util.Base64.DEFAULT).size } catch (_: Exception) { -1 }
            val isValidSyncQr = isMailSyncPayload &&
                Regex("^[a-zA-Z0-9_-]{10,64}$").matches(syncUuid) &&
                Regex("^[a-zA-Z0-9_-]{10,64}$").matches(syncUid) &&
                syncKeyLen in listOf(16, 24, 32)
            val parsedWebUri = try { android.net.Uri.parse(raw) } catch (_: Exception) { null }
            val isWebUrl = !isMailSyncPayload && android.util.Patterns.WEB_URL.matcher(raw).matches() &&
                (parsedWebUri?.scheme?.lowercase() in listOf("http", "https"))
            
            LaunchedEffect(raw) {
                delay(if (isMailSyncPayload && !isValidSyncQr) 650 else 1000)
                if (hasNavigatedBack) return@LaunchedEffect
                if (isMailSyncPayload) {
                    hasNavigatedBack = true
                    onQrCodeScanned(raw)
                } else if (isWebUrl) {
                    pendingWebUrl = raw
                } else {
                    com.opensourcebhaiya.otpsync.utils.ToastManager.copyToClipboard(
                        context = context,
                        label = "QR Code",
                        value = raw,
                        isSensitive = false,
                        legacyToastMessage = com.opensourcebhaiya.otpsync.data.AppStrings.get("text_copied_toast", currentLang)
                    )
                    safeNavigateBack()
                }
            }

            if (pendingWebUrl != null) {
                AlertDialog(
                    onDismissRequest = {
                        pendingWebUrl = null
                        safeNavigateBack()
                    },
                    title = { Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("open_external_link", currentLang)) },
                    text = { Text(pendingWebUrl ?: "") },
                    confirmButton = {
                        Button(onClick = {
                            val urlToOpen = pendingWebUrl
                            pendingWebUrl = null
                            try {
                                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(urlToOpen)))
                            } catch (_: Exception) {
                                com.opensourcebhaiya.otpsync.utils.ToastManager.show(context, com.opensourcebhaiya.otpsync.data.AppStrings.get("unable_open_browser", currentLang), android.widget.Toast.LENGTH_SHORT)
                            }
                            safeNavigateBack()
                        }) { Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("open_btn", currentLang)) }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            pendingWebUrl = null
                            safeNavigateBack()
                        }) { Text(com.opensourcebhaiya.otpsync.data.AppStrings.get("cancel_btn", currentLang)) }
                    }
                )
            }
            
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.85f)),
                contentAlignment = Alignment.Center
            ) {
                var showAnimation by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    showAnimation = true
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val scale by animateFloatAsState(
                        targetValue = if (showAnimation) 1.2f else 0f,
                        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
                        label = "lock_scale"
                    )
                    
                    val badgeColor = if (isMailSyncPayload && !isValidSyncQr) Color(0xFFFF4A4A) else Color(0xFF00FFA3)
                    val icon = when {
                        isValidSyncQr -> Icons.Default.CheckCircle
                        isMailSyncPayload -> Icons.Default.Warning
                        isWebUrl -> Icons.Default.Public
                        else -> Icons.Default.Description
                    }
                    val textStr = when {
                        isValidSyncQr -> com.opensourcebhaiya.otpsync.data.AppStrings.get("conn_successful", currentLang)
                        isMailSyncPayload -> com.opensourcebhaiya.otpsync.data.AppStrings.get("invalid_qr_code", currentLang)
                        isWebUrl -> com.opensourcebhaiya.otpsync.data.AppStrings.get("scanned_web_link", currentLang)
                        else -> com.opensourcebhaiya.otpsync.data.AppStrings.get("text_copied_title", currentLang)
                    }
                    
                    Box(
                        modifier = Modifier
                            .scale(scale)
                            .size(100.dp)
                            .background(badgeColor, CircleShape)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            icon,
                            contentDescription = "Status",
                            tint = Color.White,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Spacer(modifier = Modifier.height(24.dp))
                    Text(
                        textStr,
                        color = badgeColor,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.alpha(if (showAnimation) 1f else 0f)
                    )
                }
            }
        }
    }
}

