package com.ye.zhijiantheater.data.cardimport

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

fun interface CardImageSanitizer {
    fun sanitize(source: File, output: File, role: CardImageRole, limits: CardImportLimits)
}

object AndroidCardImageSanitizer : CardImageSanitizer {
    override fun sanitize(source: File, output: File, role: CardImageRole, limits: CardImportLimits) {
        if (source.length() > limits.imageBytes) invalid("卡片原图过大")
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.path, opts)
        val width = opts.outWidth
        val height = opts.outHeight
        if (width <= 0 || height <= 0 || width.toLong() * height > limits.maxPixels) invalid("原图像素尺寸无效")
        val edge = if (role == CardImageRole.AVATAR) limits.avatarEdge else limits.coverEdge
        require(edge > 0)
        val longest = maxOf(width, height)
        var sample = 1
        while (longest / sample / 2 >= edge) sample *= 2
        val bitmap = BitmapFactory.decodeFile(source.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: invalid("无法解码卡片原图")
        try {
            val scale = minOf(1.0, edge.toDouble() / maxOf(bitmap.width, bitmap.height))
            val resized = Bitmap.createScaledBitmap(bitmap, maxOf(1, (bitmap.width * scale).toInt()),
                maxOf(1, (bitmap.height * scale).toInt()), true)
            try {
                output.outputStream().use { if (!resized.compress(Bitmap.CompressFormat.JPEG, 90, it)) invalid("图像编码失败") }
            } finally { if (resized !== bitmap) resized.recycle() }
        } finally { bitmap.recycle() }
    }
}
