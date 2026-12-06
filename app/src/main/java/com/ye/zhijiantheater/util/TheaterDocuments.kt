package com.ye.zhijiantheater.util

import android.content.ClipDescription
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class ExportedDocument(val fileName: String, val uri: Uri, val mimeType: String)

internal object TheaterDocuments {
    suspend fun publish(context: Context, name: String, mime: String, content: String): ExportedDocument {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/指尖剧场")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Files.getContentUri("external"), values) ?: error("无法创建文档")
        var published = false
        try {
            resolver.openOutputStream(uri, "w")?.bufferedWriter(Charsets.UTF_8)?.use { it.write(content) }
                ?: error("无法写入文档")
            currentCoroutineContext().ensureActive()
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            published = resolver.update(uri, values, null, null) > 0
            check(published) { "文档发布失败" }
            return ExportedDocument(name, uri, mime)
        } finally {
            if (!published) {
                try {
                    resolver.delete(uri, null, null)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    TheaterLog.w("Documents", "pending_cleanup_failed", err)
                }
            }
        }
    }

    fun share(context: Context, document: ExportedDocument, title: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = document.mimeType
            putExtra(Intent.EXTRA_STREAM, document.uri)
            putExtra(Intent.EXTRA_SUBJECT, document.fileName)
            clipData = ClipData(ClipDescription(document.fileName, arrayOf(document.mimeType)), ClipData.Item(document.uri))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(send, title).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }
}
