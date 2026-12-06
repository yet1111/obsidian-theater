package com.ye.zhijiantheater.util

import android.content.Context
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.data.model.TheaterResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

typealias ExportedManuscript = ExportedDocument

/** A stable snapshot renderer: no Android calls, clock reads, or filesystem access. */
fun buildManuscriptContent(theater: TheaterResponse, format: String): String =
    ManuscriptExporter.buildManuscriptContent(theater, format)

object ManuscriptExporter {
    private val displayTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC+08:00'", Locale.ROOT)
        .withZone(ZoneOffset.ofHours(8))
    private val fileTime = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS", Locale.ROOT)
        .withZone(ZoneOffset.ofHours(8))

    fun buildManuscriptContent(theater: TheaterResponse, format: String): String =
        render(theater, normalizedFormat(format), theater.messages.maxOfOrNull { it.tsMs } ?: 0L)

    /** Production export supplies its actual timestamp; snapshot rendering stays deterministic. */
    internal fun render(theater: TheaterResponse, format: String, exportedAt: Long): String {
        val markdown = normalizedFormat(format) == "md"
        val book = theater.project.title.ifBlank { theater.project.name }.ifBlank { "未命名故事" }
        val chapter = theater.sessions.firstOrNull {
            it.id == theater.activeSessionId && it.source == theater.activeSource
        }?.title?.takeIf { it.isNotBlank() }
            ?: theater.project.suggestedChapterTitle.ifBlank { "本章手抄本" }
        val storyDate = theater.moment?.storyDate?.takeIf { it.isNotBlank() }
            ?: theater.project.storyDate.ifBlank { "未记录" }
        val stageLabel = theater.moment?.stageLabel?.takeIf { it.isNotBlank() }
            ?: theater.project.stageLabel
        val stageNumber = theater.moment?.stage ?: theater.project.stage
        val stage = listOfNotNull(stageNumber?.let { "第 $it 阶段" }, stageLabel.takeIf { it.isNotBlank() })
            .joinToString(" · ").ifBlank { "未记录" }
        val version = theater.project.version?.let { "v$it" } ?: "未记录"
        val timestamp = if (exportedAt > 0L) displayTime.format(Instant.ofEpochMilli(exportedAt)) else "未记录"
        val messages = theater.messages.filterNot { it.isOoc }
        val highlightedIds = theater.highlights.asSequence()
            .filter { it.sessionId.isBlank() || it.sessionId == theater.activeSessionId }
            .map { it.msgId }.filter { it.isNotBlank() }.toSet()
        val excerpts = messages.filter { it.id in highlightedIds }.distinctBy { it.id }

        fun metadata(text: String): String = if (markdown) escapeMarkdown(text) else text.replace('\n', ' ')
        fun speaker(message: TheaterMessage): String = if (message.role == "user") {
            "${theater.playerName.ifBlank { "我" }} · 行动 / 发言"
        } else {
            "${theater.heroineName.ifBlank { "她" }} · 叙事"
        }
        fun body(message: TheaterMessage): String = if (markdown) message.text.trim() else plainText(message.text)

        return buildString {
            append(if (markdown) "# ${metadata(book)}\n\n## ${metadata(chapter)}\n\n" else "$book\n$chapter\n\n")
            append("故事日期：${metadata(storyDate)}\n")
            append("阶段：${metadata(stage)} · 版本：${metadata(version)}\n")
            append("导出时间：$timestamp\n")
            if (theater.hasMore || theater.totalMessages > theater.messages.size) {
                append("导出范围：当前可用的最近 ${theater.messages.size} 条消息（全章 ${theater.totalMessages.coerceAtLeast(theater.messages.size)} 条，舞台外内容已过滤）\n")
            }
            append('\n')
            append(if (markdown) "---\n\n" else "────────────────────\n\n")
            if (messages.isEmpty()) append("（本章暂无故事正文）\n\n")
            messages.forEach { message ->
                val label = metadata(speaker(message))
                append(if (markdown) "### $label\n\n" else "【$label】\n\n")
                if (message.id in highlightedIds) append(if (markdown) "**★ 高光书签**\n\n" else "★ 高光书签\n\n")
                append(body(message)).append("\n\n")
            }
            if (excerpts.isNotEmpty()) {
                append(if (markdown) "---\n\n## ★ 高光摘录\n\n" else "────────────────────\n\n★ 高光摘录\n\n")
                excerpts.forEachIndexed { index, message ->
                    append("${index + 1}. ${metadata(speaker(message))}\n\n")
                    if (markdown) {
                        append(message.text.trim().lineSequence().joinToString("\n") { "> $it" })
                    } else {
                        append(body(message))
                    }
                    append("\n\n")
                }
            }
        }.trimEnd() + "\n"
    }

    suspend fun exportToDocuments(
        context: Context,
        theater: TheaterResponse,
        format: String,
    ): Result<ExportedManuscript> = withContext(Dispatchers.IO) {
        try {
            val extension = normalizedFormat(format)
            val now = System.currentTimeMillis()
            val name = theater.project.title.ifBlank { theater.project.name }.ifBlank { "私人手抄本" }
                .replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_").trim().trim('.').take(72)
                .ifBlank { "私人手抄本" }
            val fileName = "${name}_${fileTime.format(Instant.ofEpochMilli(now))}.$extension"
            val mimeType = if (extension == "md") "text/markdown" else "text/plain"
            Result.success(TheaterDocuments.publish(context, fileName, mimeType, render(theater, extension, now)))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }

    fun shareManuscript(context: Context, exported: ExportedManuscript) =
        TheaterDocuments.share(context, exported, "分享私人手抄本")

    private fun normalizedFormat(format: String): String = format.trim().lowercase(Locale.ROOT).also {
        require(it == "md" || it == "txt") { "仅支持 md 或 txt 格式" }
    }

    private fun escapeMarkdown(text: String): String = text.replace('\n', ' ')
        .replace(Regex("""([\\`*_{}\[\]<>#])""")) { "\\${it.value}" }

    private fun plainText(text: String): String = text.trim()
        .replace(Regex("(?m)^\\s{0,3}(?:#{1,6}\\s+|>\\s?)"), "")
        .replace(Regex("\\*\\*(.+?)\\*\\*"), "$1")
        .replace(Regex("__(.+?)__"), "$1")
        .replace(Regex("(?m)^\\*([^*\\n]+)\\*$"), "$1")
        .replace(Regex("`([^`\\n]+)`"), "$1")
}
