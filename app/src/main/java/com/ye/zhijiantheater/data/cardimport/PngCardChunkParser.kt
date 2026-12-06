package com.ye.zhijiantheater.data.cardimport

import java.io.*
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

object PngCardChunkParser {
    internal val signature = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)

    fun parse(input: InputStream, limits: CardImportLimits = CardImportLimits()): ImportedCharacterCard {
        try {
            return chunks(DataInputStream(input), limits)
        } catch (e: EOFException) {
            throw CardImportException("PNG 已截断", e)
        }
    }

    private fun chunks(input: DataInputStream, limits: CardImportLimits): ImportedCharacterCard {
        val magic = ByteArray(8).also(input::readFully)
        if (!magic.contentEquals(signature)) invalid("PNG 签名无效")
        var total = 8L
        var first = true
        var image = false
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        val candidates = mutableMapOf<String,ByteArray>()
        while (true) {
            val size = input.readInt()
            total += 12L + size
            if (size < 0 || total > limits.inputBytes) invalid("PNG chunk 越限")
            val type = ByteArray(4).also(input::readFully)
            val name = type.toString(Charsets.US_ASCII)
            if (!name.all { it in 'a'..'z' || it in 'A'..'Z' } || name[2] !in 'A'..'Z') invalid("PNG chunk 名无效")
            if (first && name != "IHDR" || name == "IHDR" && (!first || size != 13)) invalid("PNG 头无效")
            first = false
            if (name == "IDAT" && size > 0) image = true
            if (name == "IEND" && (!image || size != 0)) invalid("PNG 尾无效")
            val crc = CRC32().apply { update(type) }
            var remaining = size
            val metadata = name == "tEXt" || name == "iTXt"
            val keyword = ByteArrayOutputStream()
            var key: String? = null
            var capture: ByteArrayOutputStream? = null
            while (remaining > 0) {
                val count = minOf(remaining, buffer.size)
                input.readFully(buffer, 0, count)
                crc.update(buffer, 0, count)
                remaining -= count
                if (!metadata) continue
                var offset = 0
                while (key == null && offset < count) {
                    val b = buffer[offset++].toInt()
                    if (b == 0) {
                        key = keyword.toString("ISO-8859-1")
                        if (key == "ccv3" || key == "chara") capture = ByteArrayOutputStream()
                    } else {
                        if (keyword.size() >= 79) invalid("PNG 文本关键字无效")
                        keyword.write(b)
                    }
                }
                capture?.let {
                    if (it.size().toLong() + count - offset > encodedLimit(limits)) invalid("PNG 卡片 chunk 越限")
                    it.write(buffer, offset, count - offset)
                }
            }
            if (input.readInt().toLong() and 0xffffffffL != crc.value) invalid("PNG CRC 不匹配")
            if (metadata && key.isNullOrEmpty()) invalid("PNG 文本缺少关键字")
            val data = capture?.toByteArray()
            if (data != null && key != null) {
                val decoded = if (name == "iTXt") international(data, limits) else data
                val previous = candidates.put(key, decoded)
                if (previous != null && !previous.contentEquals(decoded)) invalid("PNG 包含冲突的卡片 chunk")
            }
            if (name == "IEND") break
        }
        if (input.read() != -1) invalid("PNG 尾部有额外数据")
        val cards = candidates.mapValues { (_, bytes) ->
            val decoded = if (bytes.firstOrNull { it.toInt() > 32 } == '{'.code.toByte()) bytes else try {
                Base64.getDecoder().decode(bytes)
            } catch (invalid: IllegalArgumentException) { return@mapValues null }
            if (decoded.size > limits.jsonBytes) invalid("PNG 卡片 JSON 越限")
            try { CharacterCardNormalizer.normalize(utf8(decoded)) } catch (invalid: InvalidCardContentException) { null }
        }
        return cards["ccv3"]?.takeIf { it.specVersion.startsWith("3") } ?:
            cards["chara"]?.takeIf { it.specVersion.startsWith("2") || it.specVersion.startsWith("1") } ?:
            invalid("PNG 中没有有效角色卡，请确认原图未被相册或聊天软件压缩")
    }

    private fun encodedLimit(limits: CardImportLimits) = ((limits.jsonBytes.toLong() + 2) / 3 * 4 + 1024).coerceAtMost(Int.MAX_VALUE.toLong())

    private fun international(data: ByteArray, limits: CardImportLimits): ByteArray {
        if (data.size < 4 || data[0].toInt() !in 0..1 || data[1].toInt() != 0) invalid("iTXt 压缩头无效")
        var cursor = 2
        repeat(2) {
            while (cursor < data.size && data[cursor] != 0.toByte()) cursor++
            if (cursor >= data.size) invalid("iTXt 字段已截断")
            cursor++
        }
        if (data[0].toInt() == 0) return data.copyOfRange(cursor, data.size)
        val inflater = Inflater()
        try {
            inflater.setInput(data, cursor, data.size - cursor)
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (out.size().toLong() + n > encodedLimit(limits)) invalid("PNG 解压数据越限")
                if (n == 0 && !inflater.finished()) invalid("iTXt 压缩流无效")
                out.write(buffer, 0, n)
            }
            if (inflater.remaining != 0) invalid("iTXt 压缩流尾部有额外数据")
            return out.toByteArray()
        } catch (e: DataFormatException) {
            throw CardImportException("iTXt 解压失败", e)
        } finally { inflater.end() }
    }
}
