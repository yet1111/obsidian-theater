package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.VaultNovelEntity
import com.ye.zhijiantheater.data.model.VaultArchiveForkSummary

data class VaultArchiveDocument(val fileName: String, val content: String)

object VaultArchiveForkExporter {
    fun document(novel: VaultNovelEntity, fork: VaultArchiveForkSummary, files: Map<String, String>): VaultArchiveDocument {
        val title = novel.title.ifBlank { novel.name }.ifBlank { novel.bookId }
        val safeTitle = title.replace(Regex("""[^\p{L}\p{N}._-]"""), "_").take(60)
        val content = buildString {
            appendLine("# $title · 手机分支存档")
            appendLine()
            appendLine("- baseRev: ${fork.baseRev}")
            appendLine("- phoneHeadRev: ${fork.phoneHeadRev} (v${fork.phoneVersion})")
            appendLine("- macHeadRev: ${fork.macHeadRev} (v${fork.macVersion})")
            appendLine()
            appendLine("## 剧情记录.md")
            appendLine()
            appendLine(files.getValue("record.md"))
            for ((key, label) in mapOf("state.json" to "关系状态.json", "cast_memory.json" to "配角记忆.json")) {
                val body = files[key] ?: continue
                val fence = "`".repeat(maxOf(3, 1 + (Regex("`+").findAll(body).maxOfOrNull { it.value.length } ?: 0)))
                appendLine()
                appendLine("## $label")
                appendLine()
                appendLine("${fence}json")
                appendLine(body)
                appendLine(fence)
            }
        }
        return VaultArchiveDocument("$safeTitle-手机分支-${fork.phoneHeadRev.takeLast(12)}.md", content)
    }
}
