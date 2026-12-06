package com.ye.zhijiantheater.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.request.ImageRequest
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.designsystem.glass.*

private val TbFaceFocus = BiasAlignment(horizontalBias = 0f, verticalBias = -0.45f)

@Composable
fun PortraitAvatar(
    imageUrl: String,
    contentDescription: String?,
    size: Dp,
    accentRim: Boolean = true,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalTheaterPalette.current
    val context = LocalContext.current

    var loaded by remember(imageUrl) { mutableStateOf(false) }
    val placeholderAlpha by animateFloatAsState(
        targetValue = if (imageUrl.isBlank() || !loaded) 1f else 0f,
        animationSpec = tween(durationMillis = 260),
        label = "avatarPlaceholderAlpha",
    )

    val rimBrush = if (accentRim) {
        Brush.sweepGradient(
            listOf(
                palette.dialogue,
                palette.accent,
                palette.accent.copy(alpha = 0.55f),
                palette.dialogue.copy(alpha = 0.9f),
                palette.dialogue,
            )
        )
    } else {
        Brush.sweepGradient(
            listOf(
                palette.cardBorder.copy(alpha = 0.549f),
                palette.cardBorder.copy(alpha = 0.141f),
                palette.cardBorder.copy(alpha = 0.322f),
                palette.cardBorder.copy(alpha = 0.549f),
            )
        )
    }

    val request = remember(imageUrl) {
        ImageRequest.Builder(context)
            .data(imageUrl)
            .crossfade(220)
            .build()
    }

    val clickModifier = if (onClick != null) {
        Modifier.pressScale(onClick = onClick, pressedScale = 0.9f)
    } else Modifier

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .then(clickModifier)
            .background(palette.elev)
            .border(width = 0.5.dp, color = palette.hairline, shape = CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (placeholderAlpha > 0.01f) {
            TbAvatarPlaceholder(
                label = contentDescription,
                diameter = size,
                modifier = Modifier.graphicsLayer { alpha = placeholderAlpha },
            )
        }
        if (imageUrl.isNotBlank()) {
            AsyncImage(
                model = request,
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxSize(),
                onState = { state -> loaded = state is AsyncImagePainter.State.Success },
                alignment = TbFaceFocus,
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
private fun TbAvatarPlaceholder(
    label: String?,
    diameter: Dp,
    modifier: Modifier = Modifier,
) {
    val palette = LocalTheaterPalette.current
    val density = LocalDensity.current
    val initial = remember(label) {
        label?.trim()
            ?.firstOrNull { it.isLetterOrDigit() }
            ?.uppercaseChar()
            ?.toString()
    }
    val fontSize = with(density) { (diameter * 0.42f).toSp() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.elev),
        contentAlignment = Alignment.Center,
    ) {
        if (initial != null) {
            Text(
                text = initial,
                style = TextStyle(
                    color = palette.inkSecondary,
                    fontSize = fontSize,
                    fontWeight = FontWeight.SemiBold,
                ),
                maxLines = 1,
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.Person,
                contentDescription = null,
                tint = palette.muted,
                modifier = Modifier.fillMaxSize(0.58f),
            )
        }
    }
}
