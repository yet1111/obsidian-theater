package com.ye.zhijiantheater.data.cardimport

import java.io.*
import java.util.zip.ZipInputStream
import java.text.Normalizer

internal data class CharxContents(val card: ImportedCharacterCard, val images: Map<CardImageRole, File>)

internal object CharxCardParser {
    fun read(source: File, staging: File, limits: CardImportLimits): CharxContents {
        var card: ImportedCharacterCard? = null
        walk(source, limits) { name, stream, remaining ->
            if (name == "card.json") {
                val out = ByteArrayOutputStream()
                val count = stream.copyLimited(out, minOf(remaining, limits.jsonBytes.toLong()))
                card = CharacterCardNormalizer.normalize(utf8(out.toByteArray()))
                count
            } else stream.copyLimited(null, remaining)
        }
        val parsed = card ?: invalid("CHARX 缺少根 card.json")
        val refs = parsed.assetUris.mapNotNull { (role, uri) ->
            val raw = when {
                uri.startsWith("embeded://") -> uri.removePrefix("embeded://")
                uri.startsWith("embedded://") -> uri.removePrefix("embedded://")
                "://" !in uri && uri.isNotEmpty() -> uri
                else -> return@mapNotNull null
            }
            role to path(raw)
        }.toMap()
        val images = mutableMapOf<CardImageRole,File>()
        if (refs.isNotEmpty()) walk(source, limits) { name, stream, remaining ->
            val roles = refs.filterValues { it == name }.keys
            if (roles.isEmpty()) stream.copyLimited(null, remaining) else {
                val file = File.createTempFile("asset-", ".bin", staging)
                val count = file.outputStream().use { stream.copyLimited(it, minOf(remaining, limits.imageBytes)) }
                roles.forEach { images[it] = file }
                count
            }
        }
        if (images.keys != refs.keys) invalid("CHARX 引用的图像缺失")
        return CharxContents(parsed, images)
    }

    private fun path(raw: String): String {
        if (raw.isEmpty() || raw.startsWith('/') || '\\' in raw || ':' in raw ||
            raw.any { Character.isISOControl(it) } || raw.endsWith('/')) invalid("CHARX 路径无效")
        val parts = Normalizer.normalize(raw, Normalizer.Form.NFC).split('/')
        if (parts.any { it.isEmpty() || it == ".." }) invalid("CHARX 路径越界")
        return parts.filter { it != "." }.joinToString("/").ifEmpty { invalid("CHARX 路径为空") }
    }

    private fun walk(source: File, limits: CardImportLimits, visit: (String, InputStream, Long) -> Long) {
        val names = mutableSetOf<String>()
        var total = 0L
        ZipInputStream(source.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = path(if (entry.isDirectory) entry.name.removeSuffix("/") else entry.name)
                if (!names.add(name) || names.size > limits.zipEntries) invalid("CHARX 重名或条目过多")
                val n = if (entry.isDirectory) zip.copyLimited(null, 0) else visit(name, zip, limits.zipBytes - total)
                total += n
                zip.closeEntry()
            }
        }
    }
}
