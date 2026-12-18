package dev.sr.lumo.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.sr.lumo.admin.AdminDashboardScreen
import dev.sr.lumo.domain.GreetingEvent
import dev.sr.lumo.ui.theme.LumoTheme
import kotlinx.coroutines.delay
import java.util.Locale

private val LumoBackground = Color(0xFF060910)
private val EyeCyan = Color(0xFF5CE1E6)
private val EyeCyanActive = Color(0xFF8FF5F8)
private val EyeTeacherGreen = Color(0xFF4ADE80)
private val HudSurface = Color(0xCC0E1420)
private val HudBorder = Color(0x405CE1E6)

@Composable
fun BotScreen(
    modifier: Modifier = Modifier,
    viewModel: BotViewModel = viewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var hasRequestedPermission by remember { mutableStateOf(false) }
    var showPinDialog by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasRequestedPermission = true
        hasCameraPermission = granted
    }

    DisposableEffect(context) {
        val activity = context.findActivity()
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasCameraPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    LaunchedEffect(hasCameraPermission, lifecycleOwner) {
        if (hasCameraPermission) {
            viewModel.startCamera(lifecycleOwner)
        } else {
            viewModel.stopCamera()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        BotContent(
            uiState = uiState,
            hasCameraPermission = hasCameraPermission,
            onRequestPermission = {
                val activity = context.findActivity()
                val canShowRationale = activity != null &&
                    ActivityCompat.shouldShowRequestPermissionRationale(
                        activity,
                        Manifest.permission.CAMERA
                    )
                if (hasRequestedPermission && !canShowRationale) {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", context.packageName, null)
                    }
                    context.startActivity(intent)
                } else {
                    permissionLauncher.launch(Manifest.permission.CAMERA)
                }
            },
            onOpenAdminPin = { showPinDialog = true }
        )

        if (uiState.isAdminOpen) {
            AdminDashboardScreen(
                settings = uiState.settings,
                teachers = uiState.teachers,
                isBusy = uiState.isAdminBusy,
                statusMessage = uiState.adminStatusMessage,
                onDismissStatus = viewModel::clearAdminStatus,
                onTeacherCooldownChange = viewModel::updateTeacherCooldownSec,
                onGuestCooldownChange = viewModel::updateGuestCooldownSec,
                onMatchThresholdChange = viewModel::updateMatchThreshold,
                onMinFaceWidthRatioChange = viewModel::updateMinFaceWidthRatio,
                onShowDebugHudChange = viewModel::updateShowDebugHud,
                onExportZip = viewModel::exportBackup,
                onImportZip = viewModel::importBackup,
                onTestVoice = viewModel::speakVoicePreview,
                onProcessPhotos = viewModel::processSelectedPhotos,
                onSnapLiveFrame = viewModel::captureAndProcessLiveFrame,
                onSaveTeacher = viewModel::saveTeacher,
                onBoostTeacher = viewModel::boostTeacherWithLiveFrame,
                onDeleteTeacher = viewModel::deleteTeacher,
                onClose = { viewModel.setAdminPanelOpen(false) }
            )
        }

        if (showPinDialog && !uiState.isAdminOpen) {
            AdminPinDialog(
                expectedPin = uiState.settings.adminPin,
                onDismiss = { showPinDialog = false },
                onSuccess = {
                    showPinDialog = false
                    viewModel.setAdminPanelOpen(true)
                }
            )
        }
    }
}

@Composable
fun BotContent(
    uiState: BotUiState,
    hasCameraPermission: Boolean,
    onRequestPermission: () -> Unit,
    onOpenAdminPin: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(LumoBackground)
    ) {
        BotEyes(
            isFaceDetected = uiState.isFaceDetected,
            faceOffsetX = uiState.faceOffsetX,
            faceOffsetY = uiState.faceOffsetY,
            greetingEvent = uiState.greetingEvent,
            modifier = Modifier
                .align(Alignment.Center)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        val releasedEarly = withTimeoutOrNull(3_000L) {
                            waitForUpOrCancellation()
                            true
                        } ?: false
                        if (!releasedEarly) {
                            onOpenAdminPin()
                        }
                    }
                }
        )

        val greetEvent = uiState.greetingEvent as? GreetingEvent.Greet
        AnimatedVisibility(
            visible = greetEvent != null,
            enter = fadeIn(tween(240)) + slideInVertically(tween(260, easing = FastOutSlowInEasing)) { it / 3 },
            exit = fadeOut(tween(240)),
            modifier = Modifier
                .align(Alignment.Center)
                .padding(top = 224.dp, start = 24.dp, end = 24.dp)
        ) {
            greetEvent?.let { greet ->
                Text(
                    text = greet.displayText,
                    color = if (greet.isTeacher) EyeTeacherGreen else EyeCyanActive,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
            }
        }

        if (hasCameraPermission && uiState.settings.showDebugHud) {
            DebugHud(
                uiState = uiState,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .safeDrawingPadding()
                    .padding(16.dp)
            )
        } else if (hasCameraPermission) {
            Text(
                text = "LUMO",
                color = EyeCyan.copy(alpha = 0.24f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 6.sp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .safeDrawingPadding()
                    .padding(bottom = 24.dp)
            )
        } else {
            CameraPermissionOverlay(
                onRequestPermission = onRequestPermission,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .safeDrawingPadding()
                    .padding(24.dp)
            )
        }
    }
}

@Composable
private fun AdminPinDialog(
    expectedPin: String,
    onDismiss: () -> Unit,
    onSuccess: () -> Unit
) {
    var pinInput by remember { mutableStateOf("") }
    var isError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0E1420),
        titleContentColor = EyeCyan,
        textContentColor = Color(0xFFE2E8F0),
        title = {
            Text(text = "Admin Access", fontWeight = FontWeight.Bold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Enter 4-digit admin PIN:",
                    fontSize = 13.sp,
                    color = Color(0xFF94A3B8)
                )
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { value ->
                        if (value.length <= 4 && value.all { it.isDigit() }) {
                            pinInput = value
                            isError = false
                            if (value.length == 4 && value == expectedPin) {
                                onSuccess()
                            }
                        }
                    },
                    singleLine = true,
                    isError = isError,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = EyeCyan,
                        unfocusedBorderColor = HudBorder,
                        focusedTextColor = Color(0xFFE2E8F0),
                        unfocusedTextColor = Color(0xFFE2E8F0),
                        cursorColor = EyeCyan
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (isError) {
                    Text(
                        text = "Incorrect PIN",
                        color = Color(0xFFFF6B6B),
                        fontSize = 12.sp
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (pinInput == expectedPin) {
                        onSuccess()
                    } else {
                        isError = true
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = EyeCyan,
                    contentColor = LumoBackground
                )
            ) {
                Text("Unlock", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = Color(0xFF94A3B8))
            }
        }
    )
}

@Composable
private fun BotEyes(
    isFaceDetected: Boolean,
    faceOffsetX: Float,
    faceOffsetY: Float,
    greetingEvent: GreetingEvent,
    modifier: Modifier = Modifier
) {
    val isGreeting = greetingEvent is GreetingEvent.Greet
    val isTeacherGreet = (greetingEvent as? GreetingEvent.Greet)?.isTeacher == true
    val isVerifying = greetingEvent is GreetingEvent.Verifying

    val blinkScaleY = remember { Animatable(1f) }
    val infiniteTransition = rememberInfiniteTransition(label = "BotEyeIdle")

    val idleBreathScale by infiniteTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.035f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "IdleBreathScale"
    )

    val idleGlowAlpha by infiniteTransition.animateFloat(
        initialValue = 0.22f,
        targetValue = 0.38f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "IdleGlowAlpha"
    )

    val eyeColor by animateColorAsState(
        targetValue = when {
            isTeacherGreet -> EyeTeacherGreen
            isGreeting || isVerifying || isFaceDetected -> EyeCyanActive
            else -> EyeCyan
        },
        animationSpec = tween(durationMillis = 250),
        label = "EyeColor"
    )

    val targetScale = when {
        isGreeting -> 1.12f
        isFaceDetected -> 1.07f
        else -> idleBreathScale
    }
    val focusScale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = tween(durationMillis = 250),
        label = "FocusScale"
    )

    val squintProgress by animateFloatAsState(
        targetValue = if (isGreeting) 1f else 0f,
        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
        label = "GreetSquint"
    )

    val gazeOffsetX by animateFloatAsState(
        targetValue = if (isFaceDetected) faceOffsetX.coerceIn(-1f, 1f) * 28f else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "GazeOffsetX"
    )

    val gazeOffsetY by animateFloatAsState(
        targetValue = if (isFaceDetected) faceOffsetY.coerceIn(-1f, 1f) * 18f else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "GazeOffsetY"
    )

    LaunchedEffect(isGreeting) {
        if (isGreeting) {
            blinkScaleY.snapTo(1f)
            return@LaunchedEffect
        }
        var blinkCount = 0
        while (true) {
            delay(3200L)
            blinkCount++
            blinkScaleY.animateTo(0.08f, animationSpec = tween(durationMillis = 80))
            delay(35L)
            blinkScaleY.animateTo(1f, animationSpec = tween(durationMillis = 120))

            if (blinkCount % 3 == 0) {
                delay(140L)
                blinkScaleY.animateTo(0.08f, animationSpec = tween(durationMillis = 75))
                delay(30L)
                blinkScaleY.animateTo(1f, animationSpec = tween(durationMillis = 110))
            }
        }
    }

    Canvas(
        modifier = modifier
            .width(300.dp)
            .height(150.dp)
    ) {
        val eyeWidth = size.width * 0.28f * focusScale
        val baseEyeHeight = size.height * 0.68f * focusScale
        val eyeHeight = (baseEyeHeight * blinkScaleY.value).coerceAtLeast(8f)
        val corner = CornerRadius(eyeWidth / 2f, eyeWidth / 2f)

        val centerY = size.height / 2f + gazeOffsetY
        val leftCenterX = size.width * 0.28f + gazeOffsetX
        val rightCenterX = size.width * 0.72f + gazeOffsetX

        val glowAlpha = when {
            isGreeting -> 0.62f
            isFaceDetected -> 0.45f
            else -> idleGlowAlpha
        }

        listOf(leftCenterX, rightCenterX).forEach { cx ->
            val glowRadius = eyeWidth * if (isGreeting) 1.28f else 1.1f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        eyeColor.copy(alpha = glowAlpha),
                        Color.Transparent
                    ),
                    center = Offset(cx, centerY),
                    radius = glowRadius
                ),
                radius = glowRadius,
                center = Offset(cx, centerY)
            )

            drawRoundRect(
                color = eyeColor,
                topLeft = Offset(cx - eyeWidth / 2f, centerY - eyeHeight / 2f),
                size = Size(eyeWidth, eyeHeight),
                cornerRadius = corner
            )

            if (squintProgress > 0.01f) {
                val cutoutRadius = eyeWidth * 0.72f
                val cutoutOffsetY = centerY + eyeHeight * 0.56f + cutoutRadius * (1f - squintProgress)
                drawCircle(
                    color = LumoBackground,
                    radius = cutoutRadius,
                    center = Offset(cx, cutoutOffsetY)
                )
            }
        }
    }
}

@Composable
private fun DebugHud(
    uiState: BotUiState,
    modifier: Modifier = Modifier
) {
    val statusColor = when {
        uiState.cameraError != null -> Color(0xFFFF6B6B)
        uiState.isFaceDetected -> Color(0xFF4ADE80)
        uiState.statusLabel.startsWith("Dropped") -> Color(0xFFFBBF24)
        else -> Color(0xFF94A3B8)
    }

    Surface(
        modifier = modifier.width(232.dp),
        color = HudSurface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, HudBorder)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(statusColor)
                )
                Text(
                    text = uiState.statusLabel,
                    color = statusColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1
                )
            }

            Box(
                modifier = Modifier
                    .size(112.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF0A0E17))
                    .border(
                        width = 1.dp,
                        color = if (uiState.isFaceDetected) EyeCyan else Color(0x33FFFFFF),
                        shape = RoundedCornerShape(8.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                val alignedBitmap: Bitmap? = uiState.alignedFace
                if (alignedBitmap != null) {
                    Image(
                        bitmap = alignedBitmap.asImageBitmap(),
                        contentDescription = "Aligned 112x112 face preview",
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        text = "112×112\nWAITING",
                        color = Color(0xFF64748B),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        textAlign = TextAlign.Center
                    )
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                HudMetricRow(
                    label = "ML Kit",
                    value = "${uiState.mlKitMs} ms"
                )
                HudMetricRow(
                    label = "FaceNet",
                    value = "${uiState.faceNetMs} ms"
                )
                HudMetricRow(
                    label = "Gender",
                    value = "${uiState.genderMs} ms"
                )
                HudMetricRow(
                    label = "Total",
                    value = "${uiState.totalMs} ms"
                )
                HudMetricRow(
                    label = "Top Match",
                    value = uiState.topMatchName ?: "—"
                )
                HudMetricRow(
                    label = "Score",
                    value = if (uiState.topMatchName != null) {
                        String.format(Locale.US, "%.3f", uiState.matchScore)
                    } else {
                        "—"
                    }
                )
                HudMetricRow(
                    label = "Margin",
                    value = if (uiState.topMatchName != null) {
                        String.format(Locale.US, "%.3f", uiState.matchMargin)
                    } else {
                        "—"
                    }
                )
                HudMetricRow(
                    label = "Gender",
                    value = if (uiState.gender != null) {
                        String.format(
                            Locale.US,
                            "%s (%.0f%%)",
                            uiState.gender,
                            uiState.genderConfidence * 100f
                        )
                    } else {
                        "—"
                    }
                )
            }

            uiState.cameraError?.let { errorMsg ->
                Text(
                    text = errorMsg,
                    color = Color(0xFFFF6B6B),
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

@Composable
private fun HudMetricRow(
    label: String,
    value: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = Color(0xFF94A3B8),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace
        )
        Text(
            text = value,
            color = Color(0xFFE2E8F0),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun CameraPermissionOverlay(
    onRequestPermission: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = HudSurface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, HudBorder)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Front camera access is needed for Lumo to see you.",
                color = Color(0xFFE2E8F0),
                fontSize = 14.sp,
                textAlign = TextAlign.Center
            )
            Button(
                onClick = onRequestPermission,
                colors = ButtonDefaults.buttonColors(
                    containerColor = EyeCyan,
                    contentColor = LumoBackground
                )
            ) {
                Text(
                    text = "Grant Camera Permission",
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Preview(showBackground = true, widthDp = 412, heightDp = 915)
@Composable
private fun BotContentPreview() {
    LumoTheme(darkTheme = true, dynamicColor = false) {
        BotContent(
            uiState = BotUiState(
                mlKitMs = 8L,
                faceNetMs = 12L,
                genderMs = 5L,
                totalMs = 26L,
                faceWidthRatio = 0.34f,
                headYawDegrees = -4.2f,
                topMatchName = "Test User",
                matchScore = 0.842f,
                matchMargin = 0.842f,
                gender = "M",
                genderConfidence = 0.96f,
                enrolledCount = 1,
                statusLabel = "Test User",
                isFaceDetected = true
            ),
            hasCameraPermission = true,
            onRequestPermission = {},
            onOpenAdminPin = {}
        )
    }
}
