package com.ye.zhijiantheater.util

import android.content.Context
import android.os.Build
import com.ye.zhijiantheater.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

object TheaterLogExporter {
    private val fileTime = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT)

    suspend fun exportToDocuments(context: Context, gatewayId: String): ExportedDocument = withContext(Dispatchers.IO) {
        val fingerprint = if (gatewayId.isBlank()) "unpaired" else TheaterLogRedactor.fingerprint(gatewayId.trim()).take(8)
        val text = TheaterLog.exportText(mapOf(
            "appVersion" to BuildConfig.VERSION_NAME, "androidVersion" to Build.VERSION.RELEASE, "gatewayHash" to fingerprint,
        ))
        TheaterDocuments.publish(context, "zhijian_diag_${LocalDateTime.now().format(fileTime)}.log", "text/plain", text)
    }

    fun shareDiagnosticLog(context: Context, document: ExportedDocument) =
        TheaterDocuments.share(context, document, "分享诊断日志")
}
