package com.ye.zhijiantheater.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import coil.size.Scale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterUiColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val WarmEyecare = TheaterUiColors.warmEyecare
private const val PORTRAIT_SAFE_VERTICAL_BIAS = -0.18f

/**
 * 极轻量 16×16 底图感知亮度采样（总内存 1KB，支持 HARDWARE Bitmap 安全绘制采样）：
 * 返回 0f..1f 区间均值，驱动亮底图自适应遮罩，确保 2K 原画不模糊的前提下文字可读。
 */
private suspend fun sampleDrawableLuminance(drawable: Drawable): Float = withContext(Dispatchers.Default) {
    val sampleSize = 16
    val software = Bitmap.createBitmap(sampleSize, sampleSize, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(software)
        val src = (drawable as? BitmapDrawable)?.bitmap
        if (src != null && !src.isRecycled && src.config != Bitmap.Config.HARDWARE) {
            val rect = android.graphics.Rect(0, 0, sampleSize, sampleSize)
            canvas.drawBitmap(src, null, rect, null)
        } else {
            drawable.setBounds(0, 0, sampleSize, sampleSize)
            drawable.draw(canvas)
        }
        val pixels = IntArray(sampleSize * sampleSize)
        software.getPixels(pixels, 0, sampleSize, 0, 0, sampleSize, sampleSize)
        var sum = 0.0
        for (px in pixels) {
            val r = ((px ushr 16) and 0xFF) / 255.0
            val g = ((px ushr 8) and 0xFF) / 255.0
            val b = (px and 0xFF) / 255.0
            sum += 0.2126 * r + 0.7152 * g + 0.0722 * b
        }
        (sum / pixels.size).toFloat().coerceIn(0f, 1f)
    } catch (failure: RuntimeException) {
        0f
    } finally {
        software.recycle()
    }
}

@Composable
fun CinemaBackdropLayer(
    imageUrl: String,
    enabled: Boolean,
    opacity: Float,
    bgFit: String,
    focusX: Int,
    isPeekMode: Boolean,
    nightDim: Boolean,
    modifier: Modifier = Modifier,
    onLuminanceMeasured: ((Float) -> Unit)? = null,
) {
    val palette = LocalTheaterPalette.current
    val showImage = enabled && imageUrl.isNotBlank()
    val isFrame = bgFit.trim().equals("frame", ignoreCase = true)
    val isCover = !isFrame
    val scope = rememberCoroutineScope()
    var sampledLuminance by remember(imageUrl) { mutableFloatStateOf(0f) }
    LaunchedEffect(imageUrl, showImage) {
        if (!showImage) {
            sampledLuminance = 0f
            onLuminanceMeasured?.invoke(0f)
        }
    }
    val stops = BackdropVeilLogic.computeAdaptiveStops(opacity, nightDim, sampledLuminance)
    val veilAlpha by animateFloatAsState(
        targetValue = if (isPeekMode) 0f else 1f,
        animationSpec = tween(if (rememberProseMotionEnabled()) 220 else 0, easing = FastOutSlowInEasing),
        label = "backdropVeil",
    )

    Box(modifier = modifier.fillMaxSize().background(palette.bg)) {
        if (!showImage) {
            AmbientEmptyBackdrop()
        } else {
            val screen = displayPixelSize()
            val target = DisplayImageQualityLogic.backdropDecodeSize(screen.width, screen.height, isCover)
            val request = displayImageRequest(imageUrl, target, if (isCover) Scale.FILL else Scale.FIT, 260)
            val handleSuccess: (coil.compose.AsyncImagePainter.State.Success) -> Unit = { success ->
                val urlSnapshot = imageUrl
                scope.launch {
                    val lum = sampleDrawableLuminance(success.result.drawable)
                    if (urlSnapshot == imageUrl) {
                        sampledLuminance = lum
                        onLuminanceMeasured?.invoke(lum)
                    }
                }
            }
            if (isCover) {
                val bias = (focusX / 50f - 1f).coerceIn(-1f, 1f)
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alignment = BiasAlignment(horizontalBias = bias, verticalBias = PORTRAIT_SAFE_VERTICAL_BIAS),
                    onSuccess = handleSuccess,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                AmbientEmptyBackdrop()
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.Center,
                    onSuccess = handleSuccess,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth(),
                )
            }

            Box(Modifier.fillMaxSize().drawWithCache {
                val topAlpha = if (palette.isDark) stops.top * 0.66f else stops.top * 0.44f
                val bodyAlpha = if (palette.isDark) stops.body * 0.48f else stops.body * 0.26f
                val bottomAlpha = if (palette.isDark) stops.bottom * 0.60f else stops.bottom * 0.38f
                val upperMid = topAlpha * 0.72f + bodyAlpha * 0.28f
                val veil = Brush.verticalGradient(
                    0f to palette.backdropVeil(topAlpha),
                    0.18f to palette.backdropVeil(upperMid),
                    0.38f to palette.backdropVeil(bodyAlpha),
                    0.76f to palette.backdropVeil(bodyAlpha),
                    1f to palette.backdropVeil(bottomAlpha),
                )
                val vignette = if (palette.isDark && size.maxDimension > 0f) {
                    Brush.radialGradient(
                        0.55f to Color.Transparent,
                        1f to palette.scrim((stops.body * 0.35f).coerceIn(0.08f, 0.24f)),
                        center = Offset(size.width * 0.5f, size.height * 0.42f),
                        radius = size.maxDimension * 0.78f,
                    )
                } else null
                onDrawBehind {
                    drawRect(brush = veil, alpha = veilAlpha)
                    if (vignette != null) drawRect(brush = vignette, alpha = veilAlpha)
                }
            })
        }
    }
}

@Composable
private fun AmbientEmptyBackdrop() {
    val palette = LocalTheaterPalette.current
    Box(
        Modifier
            .fillMaxSize()
            .drawBehind {
                drawRect(Brush.verticalGradient(listOf(palette.bgTop, palette.bg, palette.bgBottom)))
                if (size.minDimension > 0f) {
                    drawRect(
                        Brush.radialGradient(
                            colors = listOf(palette.ambientGlow, Color.Transparent),
                            center = Offset(size.width * 0.5f, size.height * 0.12f),
                            radius = size.maxDimension * 0.65f,
                        ),
                    )
                }
            },
    )
}

@Composable
fun EyecareOverlay(level: Int, modifier: Modifier = Modifier) {
    val target = level.coerceIn(0, 50) / 100f
    val strength by animateFloatAsState(
        targetValue = target,
        animationSpec = tween(480, easing = FastOutSlowInEasing),
        label = "eyecareStrength",
    )
    // 无任何指针修饰符 → 触摸完全穿透，全 GPU 确定性暖色护眼柔纱
    Box(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                val s = strength
                if (s > 0.001f) drawRect(WarmEyecare.copy(alpha = s * 0.42f))
            },
    )
}
