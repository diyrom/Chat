package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val YuyiSignatureFont = FontFamily(
    Font(R.font.liu_jian_mao_cao, FontWeight.Normal)
)

private val YuyiAccentFont = FontFamily(
    Font(R.font.ma_shan_zheng, FontWeight.Normal)
)

/**
 * Brief (~920ms) colorful handwritten artistic signature ("于艺") launch screen.
 * Matches splash_window_bg (#FFFDF9 -> #F7F1FF -> #EEF6FF) so app startup never
 * flashes a black rectangle or stalls on a tiny fallback launcher icon.
 */
@Composable
fun YuyiSplashOverlay(
    onFinished: () -> Unit
) {
    val strokeProgress = remember { Animatable(0f) }
    val textReveal = remember { Animatable(0f) }
    val overlayAlpha = remember { Animatable(1f) }
    val scaleAnim = remember { Animatable(0.90f) }

    LaunchedEffect(Unit) {
        launch {
            scaleAnim.animateTo(
                targetValue = 1.0f,
                animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing)
            )
        }
        launch {
            textReveal.animateTo(
                targetValue = 1.0f,
                animationSpec = tween(durationMillis = 360, easing = LinearOutSlowInEasing)
            )
        }
        launch {
            strokeProgress.animateTo(
                targetValue = 1.0f,
                animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing)
            )
        }
        delay(680L)
        launch {
            scaleAnim.animateTo(
                targetValue = 1.04f,
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
            )
        }
        overlayAlpha.animateTo(
            targetValue = 0f,
            animationSpec = tween(durationMillis = 220, easing = LinearOutSlowInEasing)
        )
        onFinished()
    }

    val colorfulInk = remember {
        Brush.linearGradient(
            colors = listOf(
                Color(0xFFFF3D77), // Coral Rose
                Color(0xFFFF9234), // Sunset Orange
                Color(0xFF00C896), // Jade Emerald
                Color(0xFF2B7FFF), // Electric Azure
                Color(0xFF8B5CF6)  // Iris Violet
            ),
            start = Offset(0f, 0f),
            end = Offset(520f, 220f)
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .alpha(overlayAlpha.value)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFFFFFDF9),
                        Color(0xFFF7F1FF),
                        Color(0xFFEEF6FF)
                    ),
                    start = Offset.Zero,
                    end = Offset(1000f, 1800f)
                )
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onFinished
            )
            .testTag("yuyi_splash_overlay"),
        contentAlignment = Alignment.Center
    ) {
        // Soft colorful watercolor aurora backdrop
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x38FF5E8E), Color.Transparent),
                    center = Offset(size.width * 0.22f, size.height * 0.34f),
                    radius = size.minDimension * 0.48f
                ),
                radius = size.minDimension * 0.48f,
                center = Offset(size.width * 0.22f, size.height * 0.34f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x33FFA834), Color.Transparent),
                    center = Offset(size.width * 0.78f, size.height * 0.38f),
                    radius = size.minDimension * 0.42f
                ),
                radius = size.minDimension * 0.42f,
                center = Offset(size.width * 0.78f, size.height * 0.38f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x302CE5B5), Color.Transparent),
                    center = Offset(size.width * 0.35f, size.height * 0.64f),
                    radius = size.minDimension * 0.46f
                ),
                radius = size.minDimension * 0.46f,
                center = Offset(size.width * 0.35f, size.height * 0.64f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x335B7CFF), Color.Transparent),
                    center = Offset(size.width * 0.72f, size.height * 0.62f),
                    radius = size.minDimension * 0.44f
                ),
                radius = size.minDimension * 0.44f,
                center = Offset(size.width * 0.72f, size.height * 0.62f)
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .graphicsLayer {
                    scaleX = scaleAnim.value
                    scaleY = scaleAnim.value
                }
                .padding(horizontal = 24.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                // Soft luminous shadow copy for brush stroke depth
                Text(
                    text = "于艺",
                    style = TextStyle(
                        fontFamily = YuyiSignatureFont,
                        fontSize = 104.sp,
                        letterSpacing = 6.sp,
                        color = Color(0x288B5CF6)
                    ),
                    modifier = Modifier
                        .alpha(textReveal.value)
                        .graphicsLayer {
                            translationX = 3f
                            translationY = 6f
                            rotationZ = -4f
                        }
                )
                // Main vibrant multi-color handwritten signature
                Text(
                    text = "于艺",
                    style = TextStyle(
                        fontFamily = YuyiSignatureFont,
                        fontSize = 104.sp,
                        letterSpacing = 6.sp,
                        brush = colorfulInk
                    ),
                    modifier = Modifier
                        .alpha(textReveal.value)
                        .graphicsLayer { rotationZ = -4f }
                )
            }

            // Expressive hand-signed calligraphy underline & flourish tail
            Canvas(
                modifier = Modifier
                    .width(240.dp)
                    .height(48.dp)
            ) {
                val w = size.width
                val h = size.height

                val fullPath = Path().apply {
                    moveTo(w * 0.08f, h * 0.42f)
                    cubicTo(
                        w * 0.32f, h * 0.14f,
                        w * 0.62f, h * 0.72f,
                        w * 0.88f, h * 0.24f
                    )
                    cubicTo(
                        w * 0.96f, h * 0.09f,
                        w * 0.74f, h * 0.56f,
                        w * 0.46f, h * 0.68f
                    )
                    cubicTo(
                        w * 0.32f, h * 0.74f,
                        w * 0.66f, h * 0.86f,
                        w * 0.90f, h * 0.78f
                    )
                }

                val measure = PathMeasure()
                measure.setPath(fullPath, false)
                val animatedPath = Path()
                measure.getSegment(
                    startDistance = 0f,
                    stopDistance = measure.length * strokeProgress.value,
                    destination = animatedPath,
                    startWithMoveTo = true
                )

                drawPath(
                    path = animatedPath,
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color(0xFFFF3D77),
                            Color(0xFFFF9F1C),
                            Color(0xFF00C896),
                            Color(0xFF2B7FFF),
                            Color(0xFF9333EA)
                        )
                    ),
                    style = Stroke(
                        width = 6.5.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )

                // Artistic vermilion signature seal dot when flourish completes
                if (strokeProgress.value > 0.7f) {
                    val dotAlpha = ((strokeProgress.value - 0.7f) / 0.3f).coerceIn(0f, 1f)
                    drawCircle(
                        color = Color(0xFFFF3D5A).copy(alpha = dotAlpha),
                        radius = 4.5.dp.toPx(),
                        center = Offset(w * 0.94f, h * 0.72f)
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            // Delicate artist chop seal badge
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0x18FF3D5A),
                modifier = Modifier.alpha(textReveal.value)
            ) {
                Text(
                    text = "手写艺术签 · 万阳智联",
                    style = TextStyle(
                        fontFamily = YuyiAccentFont,
                        fontSize = 14.sp,
                        letterSpacing = 2.sp,
                        color = Color(0xFF5C4B78)
                    ),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }
    }
}
