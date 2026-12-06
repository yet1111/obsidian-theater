package com.ye.zhijiantheater.ui.components

import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale

@Composable
internal fun displayPixelSize(): TargetPixelSize {
    val resources = LocalContext.current.resources
    val display = LocalView.current.display
    val configuration = LocalConfiguration.current
    val mode = display?.mode
    val rotation = display?.rotation
    return remember(configuration, mode, rotation) {
        when {
            mode == null -> TargetPixelSize(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
            rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270 ->
                TargetPixelSize(mode.physicalHeight, mode.physicalWidth)
            else -> TargetPixelSize(mode.physicalWidth, mode.physicalHeight)
        }
    }
}

@Composable
internal fun displayImageRequest(url: String, size: TargetPixelSize, scale: Scale, crossfadeMs: Int = 0): ImageRequest {
    val context = LocalContext.current
    return remember(context, url, size, scale, crossfadeMs) {
        ImageRequest.Builder(context)
            .data(url)
            .size(size.width, size.height)
            .precision(Precision.INEXACT)
            .scale(scale)
            .crossfade(crossfadeMs)
            .build()
    }
}
