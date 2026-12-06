package com.ye.zhijiantheater.util

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.OutputStream

object GallerySaver {
    suspend fun saveImageToAlbum(
        context: Context,
        okHttpClient: OkHttpClient,
        imageUrl: String,
        displayName: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url(imageUrl).get().build()
            val bytes = okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("下载失败（HTTP ${resp.code}）")
                try {
                    resp.body?.bytes() ?: error("图片内容为空")
                } catch (oom: OutOfMemoryError) {
                    return@withContext Result.failure(oom)
                }
            }
            val safeName = displayName
                .replace(Regex("""[^\w\u4e00-\u9fff.-]+"""), "_")
                .trim('_')
                .ifBlank { "scene_${System.currentTimeMillis()}" }
            val ext = if (safeName.endsWith(".jpg", true) || safeName.endsWith(".jpeg", true)) "jpg" else "png"
            val mime = if (ext == "jpg") "image/jpeg" else "image/png"
            val fileName = if (safeName.endsWith(".$ext", true)) safeName else "$safeName.$ext"

            writeAlbumEntry(context.contentResolver, fileName, mime) { it.write(bytes) }
            Result.success(fileName)
        } catch (ce: CancellationException) {
            throw ce
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }

    suspend fun saveLocalImageToAlbum(context: Context, file: java.io.File, name: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(file.path, bounds)
            val mime = bounds.outMimeType ?: error("无法识别图片格式")
            val ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: error("不支持的图片格式")
            val base = name.replace(Regex("""[^\w\u4e00-\u9fff.-]+"""), "_").trim('_').ifBlank { "剧场插图" }
            val filename = if (base.endsWith(".$ext", true)) base else "$base.$ext"
            writeAlbumEntry(context.contentResolver, filename, mime) { out -> file.inputStream().use { it.copyTo(out) } }
            Result.success(filename)
        } catch (ce: CancellationException) { throw ce }
        catch (error: Exception) { Result.failure(error) }
    }

    suspend fun saveBitmapToAlbum(
        context: Context,
        bitmap: Bitmap,
        displayName: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val safeName = displayName
                .replace(Regex("""[^\w\u4e00-\u9fff.-]+"""), "_")
                .trim('_')
                .ifBlank { "keepsake_${System.currentTimeMillis()}" }
            val fileName = if (safeName.endsWith(".png", true)) safeName else "$safeName.png"
            writeAlbumEntry(context.contentResolver, fileName, "image/png") { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) error("PNG 编码失败")
            }
            Result.success(fileName)
        } catch (ce: CancellationException) {
            throw ce
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }

    private fun writeAlbumEntry(resolver: ContentResolver, fileName: String, mime: String, write: (OutputStream) -> Unit) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/指尖剧场")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("无法创建相册文件")
        var published = false
        try {
            resolver.openOutputStream(uri)?.use(write) ?: error("无法写入相册")
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            published = resolver.update(uri, values, null, null) > 0
            check(published) { "无法发布相册文件" }
        } finally {
            if (!published) resolver.delete(uri, null, null)
        }
    }
}
