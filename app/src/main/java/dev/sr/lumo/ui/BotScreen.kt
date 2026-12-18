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
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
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
import kotlin.random.Random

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
                cameraStatusMessage = uiState.cameraStatusMessage,
                voiceCacheProgress = uiState.voiceCacheProgress,
                bulkImportProgress = uiState.bulkImportProgress,
                bulkImportReport = uiState.bulkImportReport,
                onDismissStatus = viewModel::clearAdminStatus,
                onDismissBulkImportReport = viewModel::dismissBulkImportReport,
                onTeacherCooldownChange = viewModel::updateTeacherCooldownSec,
                onGuestCooldownChange = viewModel::updateGuestCooldownSec,
                onMatchThresholdChange = viewModel::updateMatchThreshold,
                onMinFaceWidthRatioChange = viewModel::updateMinFaceWidthRatio,
                onShowDebugHudChange = viewModel::updateShowDebugHud,
                onCameraSourceChange = viewModel::updateCameraSource,
                onMirrorCameraChange = viewModel::updateMirrorCamera,
                onExportZip = viewModel::exportBackup,
                onImportZip = viewModel::importBackup,
                onBulkImportZip = viewModel::bulkImportFacultyZip,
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
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(LumoBackground)
    ) {
        val baseSize = minOf(maxWidth, maxHeight)
        val scale = (baseSize / 400.dp).coerceIn(0.75f, 2.2f)
        val faceWidth = (baseSize * 0.74f).coerceIn(220.dp, 560.dp)
        val faceHeight = (faceWidth * 0.62f).coerceAtMost(maxHeight * 0.54f)
        val greetEvent = uiState.greetingEvent as? GreetingEvent.Greet
        val isCompactHeight = maxHeight < 500.dp

        val faceVerticalShift by animateDpAsState(
            targetValue = if (isCompactHeight && greetEvent != null) -18.dp else 0.dp,
            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
            label = "FaceVerticalShift"
        )

        BotFace(
            isFaceDetected = uiState.isFaceDetected,
            isSpeaking = uiState.isSpeaking,
            faceOffsetX = uiState.faceOffsetX,
            faceOffsetY = uiState.faceOffsetY,
            greetingEvent = uiState.greetingEvent,
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = faceVerticalShift)
                .width(faceWidth)
                .height(faceHeight)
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

        val bannerGap = (14.dp * scale).coerceIn(8.dp, 28.dp)
        val bannerTopOffset = (maxHeight / 2f) + (faceHeight / 2f) + faceVerticalShift + bannerGap
        val greetingFontSize = (28f * scale).coerceIn(22f, 48f).sp
        val greetingLineHeight = (34f * scale).coerceIn(26f, 56f).sp

        AnimatedVisibility(
            visible = greetEvent != null,
            enter = fadeIn(tween(240)) + slideInVertically(tween(260, easing = FastOutSlowInEasing)) { it / 3 },
            exit = fadeOut(tween(240)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = bannerTopOffset, start = 24.dp, end = 24.dp)
        ) {
            greetEvent?.let { greet ->
                Text(
                    text = greet.displayText,
                    color = if (greet.isTeacher) EyeTeacherGreen else EyeCyanActive,
                    fontSize = greetingFontSize,
                    lineHeight = greetingLineHeight,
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
                fontSize = (12f * scale).coerceIn(11f, 16f).sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 6.sp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .safeDrawingPadding()
                    .padding(bottom = if (isCompactHeight) 10.dp else 24.dp)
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
private fun BotFace(
    isFaceDetected: Boolean,
    isSpeaking: Boolean,
    faceOffsetX: Float,
    faceOffsetY: Float,
    greetingEvent: GreetingEvent,
    modifier: Modifier = Modifier
) {
    val isGreeting = greetingEvent is GreetingEvent.Greet
    val isTeacherGreet = (greetingEvent as? GreetingEvent.Greet)?.isTeacher == true
    val isVerifying = greetingEvent is GreetingEvent.Verifying

    val blinkScaleY = remember { Animatable(1f) }
    val infiniteTransition = rememberInfiniteTransition(label = "BotFaceIdle")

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
        initialValue = 0.24f,
        targetValue = 0.40f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "IdleGlowAlpha"
    )

    val speakPulse by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 135, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "MouthSpeakPulse"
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
        isGreeting -> 1.10f
        isVerifying -> 1.15f
        isFaceDetected -> 1.06f
        else -> idleBreathScale
    }
    val focusScale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = tween(durationMillis = 250),
        label = "FocusScale"
    )

    val smileEyeProgress by animateFloatAsState(
        targetValue = if (isGreeting) 1f else 0f,
        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
        label = "SmileEyeProgress"
    )

    val blushAlpha by animateFloatAsState(
        targetValue = if (isGreeting) 0.36f else 0f,
        animationSpec = tween(durationMillis = 280),
        label = "BlushAlpha"
    )

    val verifyingMouthProgress by animateFloatAsState(
        targetValue = if (isVerifying) 1f else 0f,
        animationSpec = tween(durationMillis = 200),
        label = "VerifyingMouthProgress"
    )

    val greetMouthProgress by animateFloatAsState(
        targetValue = if (isGreeting) 1f else 0f,
        animationSpec = tween(durationMillis = 220),
        label = "GreetMouthProgress"
    )

    val speakingWeight by animateFloatAsState(
        targetValue = if (isGreeting && isSpeaking) 1f else 0f,
        animationSpec = tween(durationMillis = 120),
        label = "SpeakingWeight"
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
        while (true) {
            delay(Random.nextLong(2400L, 4300L))
            blinkScaleY.animateTo(0.08f, animationSpec = tween(durationMillis = 75))
            delay(35L)
            blinkScaleY.animateTo(1f, animationSpec = tween(durationMillis = 115))

            if (Random.nextFloat() < 0.30f) {
                delay(130L)
                blinkScaleY.animateTo(0.08f, animationSpec = tween(durationMillis = 70))
                delay(30L)
                blinkScaleY.animateTo(1f, animationSpec = tween(durationMillis = 105))
            }
        }
    }

    Canvas(modifier = modifier) {
        val uiScale = (size.width / 320.dp.toPx()).coerceAtLeast(0.5f)
        val eyeWidth = size.width * 0.25f * focusScale
        val baseEyeHeight = size.height * 0.45f * focusScale
        val eyeHeight = (baseEyeHeight * blinkScaleY.value).coerceAtLeast(8f)
        val corner = CornerRadius(eyeWidth / 2f, eyeWidth / 2f)

        val scaledGazeX = gazeOffsetX * uiScale
        val scaledGazeY = gazeOffsetY * uiScale

        val eyeCenterY = size.height * 0.40f + scaledGazeY
        val leftCenterX = size.width * 0.29f + scaledGazeX
        val rightCenterX = size.width * 0.71f + scaledGazeX

        val glowAlpha = when {
            isGreeting -> 0.56f
            isVerifying -> 0.48f
            isFaceDetected -> 0.44f
            else -> idleGlowAlpha
        }

        // 1. Eyes + Specular Shine + Joyful ^ ^ Smile Morph + Cheek Blush
        listOf(leftCenterX to -1f, rightCenterX to 1f).forEach { (cx, sideSign) ->
            val glowRadius = eyeWidth * if (isGreeting) 1.32f else 1.12f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        eyeColor.copy(alpha = glowAlpha),
                        Color.Transparent
                    ),
                    center = Offset(cx, eyeCenterY),
                    radius = glowRadius
                ),
                radius = glowRadius,
                center = Offset(cx, eyeCenterY)
            )

            // Cheek blush ovals beneath outer edge of eyes
            if (blushAlpha > 0.01f) {
                val blushCenter = Offset(
                    x = cx + sideSign * eyeWidth * 0.30f,
                    y = eyeCenterY + baseEyeHeight * 0.62f
                )
                val blushRadius = eyeWidth * 0.48f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFFFF7EB6).copy(alpha = blushAlpha),
                            Color.Transparent
                        ),
                        center = blushCenter,
                        radius = blushRadius
                    ),
                    radius = blushRadius,
                    center = blushCenter
                )
            }

            // Rounded-oval eye + specular highlight dots (fades out during Greet ^ ^ smile)
            val ovalAlpha = (1f - smileEyeProgress).coerceIn(0f, 1f)
            if (ovalAlpha > 0.01f) {
                drawRoundRect(
                    color = eyeColor.copy(alpha = ovalAlpha),
                    topLeft = Offset(cx - eyeWidth / 2f, eyeCenterY - eyeHeight / 2f),
                    size = Size(eyeWidth, eyeHeight),
                    cornerRadius = corner
                )
                if (blinkScaleY.value > 0.45f) {
                    val shineRadius = eyeWidth * 0.14f
                    drawCircle(
                        color = Color.White.copy(alpha = 0.85f * ovalAlpha),
                        radius = shineRadius,
                        center = Offset(
                            x = cx - eyeWidth * 0.16f,
                            y = eyeCenterY - eyeHeight * 0.22f
                        )
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.55f * ovalAlpha),
                        radius = shineRadius * 0.55f,
                        center = Offset(
                            x = cx + eyeWidth * 0.15f,
                            y = eyeCenterY + eyeHeight * 0.16f
                        )
                    )
                }
            }

            // Joyful upward-curved ^ ^ smiling eyes during Greet
            if (smileEyeProgress > 0.01f) {
                val archHalfWidth = eyeWidth * 0.52f
                val archHeight = eyeWidth * 0.42f * smileEyeProgress
                val archBaseY = eyeCenterY + archHeight * 0.35f
                val archPath = Path().apply {
                    moveTo(cx - archHalfWidth, archBaseY)
                    quadraticTo(cx, archBaseY - archHeight * 2f, cx + archHalfWidth, archBaseY)
                }
                drawPath(
                    path = archPath,
                    color = eyeColor.copy(alpha = smileEyeProgress),
                    style = Stroke(
                        width = eyeWidth * 0.22f,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }
        }

        // 2. Cute Animated Companion Mouth
        val mouthCenterX = size.width * 0.50f + scaledGazeX * 0.45f
        val mouthCenterY = size.height * 0.78f + scaledGazeY * 0.35f

        when {
            greetMouthProgress > 0.15f -> {
                // Happy open D-grin when Greet is active; oscillates height/width smoothly while speaking
                val mouthScale = greetMouthProgress * uiScale
                val speakFactor = speakingWeight * speakPulse
                val mouthHalfW = (30.dp.toPx() - 4.dp.toPx() * speakFactor) * mouthScale
                val mouthDepth = (18.dp.toPx() + 14.dp.toPx() * speakFactor) * mouthScale
                val topCurveY = mouthCenterY - 4.dp.toPx() * mouthScale

                val grinPath = Path().apply {
                    moveTo(mouthCenterX - mouthHalfW, topCurveY)
                    quadraticTo(
                        mouthCenterX,
                        topCurveY + 3.dp.toPx() * mouthScale,
                        mouthCenterX + mouthHalfW,
                        topCurveY
                    )
                    quadraticTo(
                        mouthCenterX,
                        topCurveY + mouthDepth * 1.65f,
                        mouthCenterX - mouthHalfW,
                        topCurveY
                    )
                    close()
                }
                drawPath(path = grinPath, color = eyeColor)
                drawPath(
                    path = grinPath,
                    color = eyeColor,
                    style = Stroke(
                        width = 4.dp.toPx() * uiScale,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }

            verifyingMouthProgress > 0.2f -> {
                // Small curious "o" attentive mouth while verifying
                val oWidth = 14.dp.toPx() * verifyingMouthProgress * uiScale
                val oHeight = 17.dp.toPx() * verifyingMouthProgress * uiScale
                drawRoundRect(
                    color = eyeColor.copy(alpha = 0.92f),
                    topLeft = Offset(mouthCenterX - oWidth / 2f, mouthCenterY - oHeight / 2f),
                    size = Size(oWidth, oHeight),
                    cornerRadius = CornerRadius(oWidth / 2f, oWidth / 2f),
                    style = Stroke(width = 4.5.dp.toPx() * uiScale, cap = StrokeCap.Round)
                )
            }

            else -> {
                // Cute gentle curved smile in Idle with subtle breathing motion
                val breathDelta = (idleBreathScale - 1.0f) * 80f * uiScale
                val smileHalfW = 20.dp.toPx() * uiScale + breathDelta * 0.4f
                val smileDip = 9.dp.toPx() * uiScale + breathDelta * 0.5f
                val smilePath = Path().apply {
                    moveTo(mouthCenterX - smileHalfW, mouthCenterY - smileDip * 0.25f)
                    quadraticTo(
                        mouthCenterX,
                        mouthCenterY + smileDip,
                        mouthCenterX + smileHalfW,
                        mouthCenterY - smileDip * 0.25f
                    )
                }
                drawPath(
                    path = smilePath,
                    color = eyeColor.copy(alpha = 0.88f),
                    style = Stroke(width = 5.dp.toPx() * uiScale, cap = StrokeCap.Round)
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
