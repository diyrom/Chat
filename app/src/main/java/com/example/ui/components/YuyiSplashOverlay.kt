package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Brief (~1.35s) pure-white launch splash displaying the authentic sweeping cursive
 * colorful artistic signature artwork ("于艺") with a left-to-right brush-stroke reveal.
 * Matches splash_window_bg (#FFFFFF) so there is zero rectangle seam or black flash.
 */
@Composable
fun YuyiSplashOverlay(
    onFinished: () -> Unit
) {
    val revealProgress = remember { Animatable(0f) }
    val overlayAlpha = remember { Animatable(1f) }
    val scaleAnim = remember { Animatable(0.95f) }

    LaunchedEffect(Unit) {
        launch {
            scaleAnim.animateTo(
                targetValue = 1.0f,
                animationSpec = tween(durationMillis = 760, easing = FastOutSlowInEasing)
            )
        }
        revealProgress.animateTo(
            targetValue = 1.0f,
            animationSpec = tween(durationMillis = 760, easing = FastOutSlowInEasing)
        )
        delay(340L)
        launch {
            scaleAnim.animateTo(
                targetValue = 1.03f,
                animationSpec = tween(durationMillis = 240, easing = LinearOutSlowInEasing)
            )
        }
        overlayAlpha.animateTo(
            targetValue = 0f,
            animationSpec = tween(durationMillis = 240, easing = LinearOutSlowInEasing)
        )
        onFinished()
    }

    val isPreview = LocalInspectionMode.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .alpha(overlayAlpha.value)
            .background(Color.White)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onFinished
            )
            .testTag("yuyi_splash_overlay"),
        contentAlignment = Alignment.Center
    ) {
        // Very faint pastel corner glow so the pure white signature area remains completely seamless
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x12FF4D8D), Color.Transparent),
                    center = Offset(size.width * 0.14f, size.height * 0.16f),
                    radius = size.minDimension * 0.55f
                ),
                radius = size.minDimension * 0.55f,
                center = Offset(size.width * 0.14f, size.height * 0.16f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x1238BDF8), Color.Transparent),
                    center = Offset(size.width * 0.86f, size.height * 0.84f),
                    radius = size.minDimension * 0.55f
                ),
                radius = size.minDimension * 0.55f,
                center = Offset(size.width * 0.86f, size.height * 0.84f)
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .widthIn(max = 520.dp)
                .aspectRatio(16f / 9f)
                .graphicsLayer {
                    scaleX = scaleAnim.value
                    scaleY = scaleAnim.value
                }
                .drawWithContent {
                    val clipRight = size.width * revealProgress.value.coerceIn(0f, 1f)
                    clipRect(left = 0f, top = 0f, right = clipRight, bottom = size.height) {
                        this@drawWithContent.drawContent()
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            AsyncImage(
                model = R.drawable.img_yuyi_signature_1798365360458,
                contentDescription = "于艺彩色手写艺术签名",
                contentScale = ContentScale.Fit,
                placeholder = if (isPreview) painterResource(R.drawable.img_yuyi_signature_1798365360458) else null,
                error = painterResource(R.drawable.img_yuyi_signature_1798365360458),
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
