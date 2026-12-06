package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.workspace.AppEdition
import java.net.URLEncoder

object TheaterImagePaths {
    fun imagePath(projectId: String, file: String, thumb: Boolean = false): String {
        fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
        return "/__app_api/image?project=${encode(projectId)}&file=${encode(file)}" +
            if (thumb) "&thumb=1" else ""
    }
}

object ModelDefaults {
    const val IMAGE_MODEL_ID = "gpt-image-2.6-exact"
    val imageModelOptions = listOf(
        IMAGE_MODEL_ID to "2.6 Exact",
        "gpt-image-2.6-flare" to "2.6 Flare",
        "gpt-image-2.6-sunburst" to "2.6 Sunburst",
    )

    val FALLBACK_MODEL_ID = AppEdition.defaultFallbackModelId
    val FALLBACK_MODEL_LABEL = AppEdition.defaultFallbackModelLabel
    val FALLBACK_SHORT_LABEL = AppEdition.defaultFallbackShortLabel
}
