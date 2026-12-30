package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VideocamOff
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.call.LiveCallMode
import com.example.call.LiveCallPhase
import com.example.call.LiveCallUiState
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

@Composable
fun LiveCallOverlay(
    state: LiveCallUiState,
    onEndCall: () -> Unit,
    onSwitchMode: (LiveCallMode) -> Unit,
    onToggleMute: () -> Unit,
    onToggleCameraFacing: () -> Unit,
    onToggleAutoVision: () -> Unit,
    onToggleFreeze: () -> Unit,
    onManualIdentify: () -> Unit,
    onInterruptSpeaking: () -> Unit,
    onFrameCaptured: (ByteArray) -> Unit,
    onDismissError: () -> Unit,
    onMicPermissionGranted: () -> Unit = {},
    onForceFinishSpeaking: () -> Unit = {}
) {
    BackHandler(onBack = onEndCall)

    val context = LocalContext.current
    var hasCameraPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var hasMicPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val cameraPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPerm = granted
    }
    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPerm = granted
        if (granted) onMicPermissionGranted()
    }

    LaunchedEffect(state.mode, hasMicPerm) {
        if (!hasMicPerm) {
            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else if (state.mode == LiveCallMode.VIDEO_CALL && !hasCameraPerm) {
            cameraPermLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .testTag("live_call_overlay"),
        color = Color(0xFF0A0E17)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Live Camera Background in VIDEO_CALL mode
            if (state.mode == LiveCallMode.VIDEO_CALL && hasCameraPerm) {
                LiveCameraPreview(
                    useFrontCamera = state.useFrontCamera,
                    isFrozen = state.isFrameFrozen,
                    onFrameJpeg = onFrameCaptured,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color(0xB3070A12),
                                    Color(0x26070A12),
                                    Color(0xD9070A12)
                                )
                            )
                        )
                )
            } else {
                // Atmospheric AI Voice Call Backdrop
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color(0xFF0B1324),
                                    Color(0xFF10192D),
                                    Color(0xFF080B12)
                                )
                            )
                        )
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // Top Header Bar
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                text = if (state.mode == LiveCallMode.VIDEO_CALL) "万阳实时视频识别" else "万阳实时语音通话",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                            Text(
                                text = formatCallDuration(state.callDurationSec) +
                                    if (state.activeVisionModelLabel.isNotBlank()) " · ${state.activeVisionModelLabel}" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFB7C4E0)
                            )
                        }

                        if (state.mode == LiveCallMode.VIDEO_CALL && hasCameraPerm) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                IconButton(
                                    onClick = onToggleFreeze,
                                    modifier = Modifier.testTag("call_freeze_button")
                                ) {
                                    Icon(
                                        imageVector = if (state.isFrameFrozen) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                        contentDescription = if (state.isFrameFrozen) "恢复实时画面" else "定格画面",
                                        tint = Color.White
                                    )
                                }
                                IconButton(
                                    onClick = onToggleCameraFacing,
                                    modifier = Modifier.testTag("call_flip_camera_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Cameraswitch,
                                        contentDescription = "切换前后摄像头",
                                        tint = Color.White
                                    )
                                }
                            }
                        }
                    }

                    // Active STT / Auto-Vision Chips
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (state.activeSttSource.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = Color.White.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = "识别：${state.activeSttSource}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFD7E5FF),
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (state.mode == LiveCallMode.VIDEO_CALL) {
                            FilterChip(
                                selected = state.autoVisionScan,
                                onClick = onToggleAutoVision,
                                leadingIcon = {
                                    Icon(
                                        Icons.Rounded.AutoAwesome,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                label = { Text("自动识物解答") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                                    selectedLabelColor = Color.White,
                                    selectedLeadingIconColor = Color.White,
                                    labelColor = Color.White
                                ),
                                modifier = Modifier.testTag("call_auto_vision_chip")
                            )
                        }
                    }
                }

                // Center Area: Voice Orb (Voice Call) or Viewfinder Prompt (Video Call)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    if (state.mode == LiveCallMode.VOICE_CALL) {
                        VoicePulseOrb(
                            phase = state.phase,
                            rmsDb = state.rmsDb,
                            onTap = {
                                if (state.phase == LiveCallPhase.SPEAKING) onInterruptSpeaking()
                            }
                        )
                    } else if (!hasCameraPerm) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color.White.copy(alpha = 0.12f),
                            modifier = Modifier.padding(16.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = "需要相机权限才能实时识别物种、植物或物品问题",
                                    color = Color.White,
                                    textAlign = TextAlign.Center
                                )
                                Button(onClick = { cameraPermLauncher.launch(Manifest.permission.CAMERA) }) {
                                    Text("授予相机权限")
                                }
                            }
                        }
                    } else {
                        // Subtle reticle guide for object/species focus
                        Box(
                            modifier = Modifier
                                .size(210.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .background(Color.White.copy(alpha = 0.04f))
                                .clickable(enabled = state.phase == LiveCallPhase.SPEAKING) {
                                    onInterruptSpeaking()
                                },
                            contentAlignment = Alignment.BottomCenter
                        ) {
                            Text(
                                text = if (state.isFrameFrozen) "画面已定格" else "将物体/植物/问题画面置于框内",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.78f),
                                modifier = Modifier.padding(bottom = 10.dp)
                            )
                        }
                    }
                }

                // Bottom Subtitles & Call Controls
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    AnimatedVisibility(visible = state.errorNotice != null) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.92f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onDismissError() }
                        ) {
                            Text(
                                text = state.errorNotice.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }

                    // Live Subtitles Card
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = Color(0xCC111827),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (state.phase == LiveCallPhase.LISTENING && !state.isMuted) {
                                    LiveMicLevelBars(
                                        rmsDb = state.rmsDb,
                                        speechDetected = state.isSpeechDetected
                                    )
                                }
                                Text(
                                    text = state.statusDetail.ifBlank { state.phase.label },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (state.isSpeechDetected) Color(0xFF4ADE80) else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (state.phase == LiveCallPhase.LISTENING && state.isSpeechDetected) {
                                    Surface(
                                        onClick = onForceFinishSpeaking,
                                        shape = RoundedCornerShape(999.dp),
                                        color = Color.White.copy(alpha = 0.16f),
                                        modifier = Modifier.testTag("call_finish_speaking_button")
                                    ) {
                                        Text(
                                            text = "提前发送",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White.copy(alpha = 0.9f),
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                            if (state.liveUserSubtitle.isNotBlank()) {
                                Text(
                                    text = "你：${state.liveUserSubtitle}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color(0xFFCCE0FF),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (state.liveAiSubtitle.isNotBlank()) {
                                Text(
                                    text = state.liveAiSubtitle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White,
                                    maxLines = 5,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    // Action Buttons Row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CallControlPill(
                            icon = if (state.isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                            label = if (state.isMuted) "已静音" else "麦克风",
                            containerColor = if (state.isMuted) MaterialTheme.colorScheme.errorContainer else Color(0xFF232C3E),
                            contentColor = Color.White,
                            onClick = onToggleMute,
                            testTag = "call_mute_button"
                        )

                        CallControlPill(
                            icon = if (state.mode == LiveCallMode.VIDEO_CALL) Icons.Rounded.Videocam else Icons.Rounded.VideocamOff,
                            label = if (state.mode == LiveCallMode.VIDEO_CALL) "切语音" else "开视频",
                            containerColor = if (state.mode == LiveCallMode.VIDEO_CALL) MaterialTheme.colorScheme.primary else Color(0xFF232C3E),
                            contentColor = Color.White,
                            onClick = {
                                onSwitchMode(
                                    if (state.mode == LiveCallMode.VIDEO_CALL) LiveCallMode.VOICE_CALL
                                    else LiveCallMode.VIDEO_CALL
                                )
                            },
                            testTag = "call_toggle_video_button"
                        )

                        if (state.mode == LiveCallMode.VIDEO_CALL) {
                            CallControlPill(
                                icon = Icons.Rounded.CenterFocusStrong,
                                label = "立即识别",
                                containerColor = Color(0xFF1F6F5B),
                                contentColor = Color.White,
                                onClick = onManualIdentify,
                                testTag = "call_manual_identify_button"
                            )
                        } else if (state.phase == LiveCallPhase.SPEAKING) {
                            CallControlPill(
                                icon = Icons.Rounded.Mic,
                                label = "打断说话",
                                containerColor = Color(0xFF2C4D7A),
                                contentColor = Color.White,
                                onClick = onInterruptSpeaking,
                                testTag = "call_interrupt_button"
                            )
                        }

                        CallControlPill(
                            icon = Icons.Rounded.CallEnd,
                            label = "挂断",
                            containerColor = Color(0xFFD9383A),
                            contentColor = Color.White,
                            onClick = onEndCall,
                            testTag = "call_hangup_button"
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CallControlPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
    testTag: String
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = containerColor,
            modifier = Modifier
                .size(56.dp)
                .testTag(testTag)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = contentColor,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFFD0D8E8)
        )
    }
}

@Composable
private fun VoicePulseOrb(
    phase: LiveCallPhase,
    rmsDb: Float,
    onTap: () -> Unit
) {
    val transition = rememberInfiniteTransition(label = "orb_pulse")
    val idleScale by transition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400),
            repeatMode = RepeatMode.Reverse
        ),
        label = "idle_scale"
    )
    val voiceBoost by animateFloatAsState(
        targetValue = 1f + (rmsDb / 14f) * 0.35f,
        animationSpec = spring(stiffness = 300f),
        label = "voice_boost"
    )

    val primary = MaterialTheme.colorScheme.primary
    val tertiary = MaterialTheme.colorScheme.tertiary

    Box(
        modifier = Modifier
            .size(230.dp)
            .clip(CircleShape)
            .clickable(onClick = onTap),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val scale = when (phase) {
                LiveCallPhase.LISTENING -> voiceBoost
                LiveCallPhase.SPEAKING -> idleScale * 1.12f
                LiveCallPhase.THINKING, LiveCallPhase.TRANSCRIBING -> idleScale * 1.05f
                else -> 0.9f
            }
            val radius = (size.minDimension / 2.6f) * scale
            val center = Offset(size.width / 2f, size.height / 2f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primary.copy(alpha = 0.45f),
                        tertiary.copy(alpha = 0.12f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = radius * 1.45f
                ),
                radius = radius * 1.45f,
                center = center
            )
            drawCircle(
                brush = Brush.linearGradient(
                    colors = if (phase == LiveCallPhase.SPEAKING) {
                        listOf(Color(0xFF42A5F5), Color(0xFF26C6DA))
                    } else {
                        listOf(primary, tertiary)
                    }
                ),
                radius = radius * 0.72f,
                center = center
            )
        }
        Text(
            text = when (phase) {
                LiveCallPhase.SPEAKING -> "播报中\n点此打断"
                LiveCallPhase.PAUSED -> "已静音"
                LiveCallPhase.THINKING -> "思考中"
                LiveCallPhase.TRANSCRIBING -> "识别中"
                else -> "聆听中"
            },
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun LiveCameraPreview(
    useFrontCamera: Boolean,
    isFrozen: Boolean,
    onFrameJpeg: (ByteArray) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    var lastFrameSentAt by remember { mutableLongStateOf(0L) }
    var isDisposed by remember { mutableStateOf(false) }
    var boundProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            isDisposed = true
            runCatching { boundProvider?.unbindAll() }
            boundProvider = null
            runCatching { analysisExecutor.shutdownNow() }
        }
    }

    LaunchedEffect(useFrontCamera, lifecycleOwner) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (isDisposed || analysisExecutor.isShutdown) return@addListener
            val provider = runCatching { future.get() }.getOrNull() ?: return@addListener
            if (isDisposed || analysisExecutor.isShutdown) return@addListener
            boundProvider = provider
            val preview = Preview.Builder().build().also {
                it.surfaceProvider = previewView.surfaceProvider
            }
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()

            runCatching {
                analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                    try {
                        val now = System.currentTimeMillis()
                        if (!isDisposed && !isFrozen && (now - lastFrameSentAt) >= 850L) {
                            lastFrameSentAt = now
                            val rawBitmap = imageProxy.toBitmap()
                            val rotation = imageProxy.imageInfo.rotationDegrees
                            val rotated = if (rotation != 0) {
                                val m = Matrix().apply { postRotate(rotation.toFloat()) }
                                Bitmap.createBitmap(rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, m, true)
                            } else rawBitmap
                            val maxSide = 960
                            val ratio = maxOf(rotated.width, rotated.height).toFloat() / maxSide
                            val scaled = if (ratio > 1f) {
                                Bitmap.createScaledBitmap(
                                    rotated,
                                    (rotated.width / ratio).toInt().coerceAtLeast(1),
                                    (rotated.height / ratio).toInt().coerceAtLeast(1),
                                    true
                                )
                            } else rotated

                            val baos = ByteArrayOutputStream()
                            scaled.compress(Bitmap.CompressFormat.JPEG, 82, baos)
                            if (!isDisposed) {
                                onFrameJpeg(baos.toByteArray())
                            }
                            if (scaled !== rotated) scaled.recycle()
                            if (rotated !== rawBitmap) rotated.recycle()
                            rawBitmap.recycle()
                        }
                    } catch (_: Throwable) {
                    } finally {
                        runCatching { imageProxy.close() }
                    }
                }
            }

            val selector = if (useFrontCamera) {
                CameraSelector.DEFAULT_FRONT_CAMERA
            } else {
                CameraSelector.DEFAULT_BACK_CAMERA
            }
            runCatching {
                provider.unbindAll()
                if (!isDisposed) {
                    provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                }
            }
        }, ContextCompat.getMainExecutor(context))
    }

    AndroidView(
        factory = { previewView },
        modifier = modifier
    )
}

@Composable
private fun LiveMicLevelBars(
    rmsDb: Float,
    speechDetected: Boolean
) {
    val activeColor = if (speechDetected) Color(0xFF4ADE80) else Color(0xFF60A5FA)
    val inactiveColor = Color.White.copy(alpha = 0.22f)
    val level = (rmsDb / 8f).coerceIn(0f, 1f)
    Row(
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val thresholds = listOf(0.08f, 0.22f, 0.40f, 0.62f, 0.84f)
        val heights = listOf(6.dp, 10.dp, 14.dp, 10.dp, 6.dp)
        thresholds.forEachIndexed { idx, th ->
            val lit = level >= th
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(heights[idx])
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (lit) activeColor else inactiveColor)
            )
        }
    }
}

private fun formatCallDuration(seconds: Long): String {
    val m = seconds / 60
    val s = seconds % 60
    return String.format("%02d:%02d", m, s)
}
