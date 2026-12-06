package com.ye.zhijiantheater.data.relay

import java.net.InetAddress
import java.net.URI
import java.net.URLEncoder
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class LocalImageProtocol(val wire: String, val label: String, val hint: String) {
    OPENAI_IMAGES(
        "openai_images",
        "OpenAI 生图",
        "标准 /images/edits 与 /images/generations（OpenAI / 硅基流动 / OneAPI）",
    ),
    GEMINI_NATIVE(
        "gemini_native",
        "Gemini 原生",
        "Google AI Studio / Gemini 原生生图接口（支持参考图锁脸）",
    ),
    OPENAI_CHAT(
        "openai_chat",
        "对话生图",
        "通过 /chat/completions 返回图片（OpenRouter / 中转站 Gemini 生图）",
    );

    companion object {
        fun fromWire(raw: String?): LocalImageProtocol =
            entries.find { it.wire.equals(raw?.trim(), ignoreCase = true) } ?: OPENAI_IMAGES
    }
}

data class LocalImagePreset(
    val id: String,
    val label: String,
    val protocol: LocalImageProtocol,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val models: List<Pair<String, String>>,
)

object LocalImagePresets {
    val all = listOf(
        LocalImagePreset(
            id = "openai",
            label = "OpenAI/中转",
            protocol = LocalImageProtocol.OPENAI_IMAGES,
            defaultBaseUrl = "https://api.openai.com/v1",
            defaultModel = "gpt-image-2",
            models = listOf("gpt-image-2" to "GPT Image 2", "gpt-image-1.5" to "GPT Image 1.5"),
        ),
        LocalImagePreset(
            id = "siliconflow",
            label = "硅基流动",
            protocol = LocalImageProtocol.OPENAI_IMAGES,
            defaultBaseUrl = "https://api.siliconflow.cn/v1",
            defaultModel = "Kwai-Kolors/Kolors",
            models = listOf(
                "Kwai-Kolors/Kolors" to "Kolors 可图",
                "black-forest-labs/FLUX.1-schnell" to "FLUX Schnell",
            ),
        ),
        LocalImagePreset(
            id = "gemini",
            label = "Gemini 原生",
            protocol = LocalImageProtocol.GEMINI_NATIVE,
            defaultBaseUrl = "https://generativelanguage.googleapis.com",
            defaultModel = "gemini-2.5-flash-image",
            models = listOf(
                "gemini-2.5-flash-image" to "Gemini 2.5 图像",
                "gemini-3-pro-image-preview" to "Gemini 3 Pro 图",
            ),
        ),
        LocalImagePreset(
            id = "chat_relay",
            label = "中转对话生图",
            protocol = LocalImageProtocol.OPENAI_CHAT,
            defaultBaseUrl = "",
            defaultModel = "gemini-2.5-flash-image",
            models = listOf(
                "gemini-2.5-flash-image" to "Gemini 图像",
                "gpt-image-2" to "GPT Image 2",
            ),
        ),
    )

    fun modelsForProtocol(protocol: LocalImageProtocol): List<Pair<String, String>> = when (protocol) {
        LocalImageProtocol.OPENAI_IMAGES -> listOf(
            "gpt-image-2" to "GPT Image 2",
            "gpt-image-1.5" to "GPT Image 1.5",
            "Kwai-Kolors/Kolors" to "Kolors",
        )
        LocalImageProtocol.GEMINI_NATIVE -> listOf(
            "gemini-2.5-flash-image" to "Gemini 2.5 图",
            "gemini-3-pro-image-preview" to "Gemini 3 Pro 图",
        )
        LocalImageProtocol.OPENAI_CHAT -> listOf(
            "gemini-2.5-flash-image" to "Gemini 图像",
            "gpt-image-2" to "GPT Image 2",
        )
    }

    fun defaultModelFor(protocol: LocalImageProtocol): String = modelsForProtocol(protocol).first().first
}

data class DetectedImageType(val ext: String, val mime: String)

sealed interface ExtractedImagePayload {
    data class InlineBytes(val bytes: ByteArray) : ExtractedImagePayload
    data class RemoteUrl(val url: String) : ExtractedImagePayload
}

object DirectImageLogic {
    const val MAX_IMAGE_BYTES = 16 * 1024 * 1024
    const val MAX_API_JSON_BYTES = 32 * 1024 * 1024
    private const val MAX_IMAGE_DIM = 16_384
    private const val MAX_IMAGE_PIXELS = 64_000_000L
    private val versionSuffix = Regex("/v\\d+(?:alpha|beta)?$", RegexOption.IGNORE_CASE)
    private val textOnlyImageModels = listOf(
        "dall-e-3", "kolors", "flux.1-schnell", "flux.1-dev", "cogview", "sdxl", "stable-diffusion",
    )
    private val dataUriRegex = Regex(
        """data:image/(?:png|jpe?g|webp);base64,([A-Za-z0-9+/=\r\n]+)""",
        RegexOption.IGNORE_CASE,
    )
    private val markdownUrlRegex = Regex("""!\[[^\]]*]\((https://[^)\s]+)\)""", RegexOption.IGNORE_CASE)
    private val bareHttpsUrlRegex = Regex("""https://[^\s"'<>)]+""", RegexOption.IGNORE_CASE)

    fun validateImageRelayUrl(raw: String, requireHttps: Boolean): Result<String> {
        val normalized = normalizeBaseUrl(raw)
            ?: return Result.failure(IllegalArgumentException("请填写有效的生图接口地址"))
        val lower = normalized.lowercase()
        if (lower.startsWith("https://")) return Result.success(normalized)
        if (!requireHttps && (lower.startsWith("http://127.0.0.1") || lower.startsWith("http://localhost"))) {
            return Result.success(normalized)
        }
        return Result.failure(IllegalArgumentException("生图接口地址必须使用 HTTPS 加密连接"))
    }

    fun buildImageEndpointUrl(
        protocol: LocalImageProtocol,
        baseUrl: String,
        modelId: String = "",
        useEdits: Boolean = false,
        forModelsProbe: Boolean = false,
    ): String {
        val url = requireNotNull(normalizeBaseUrl(baseUrl)) { "无效的生图接口地址" }.toHttpUrl()
        val origin = url.newBuilder().encodedPath("/").build().toString().dropLast(1)
        val basePath = url.encodedPath.trimEnd('/')
            .replace(Regex("/images/(?:edits|generations)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("/chat/completions$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("/models(?:/.*)?$", RegexOption.IGNORE_CASE), "")
        val prefix = when {
            versionSuffix.containsMatchIn(basePath) -> basePath
            protocol == LocalImageProtocol.GEMINI_NATIVE -> "$basePath/v1beta"
            basePath.endsWith("/openai", ignoreCase = true) -> basePath
            else -> "$basePath/v1"
        }
        val endpoint = when {
            forModelsProbe -> "/models"
            protocol == LocalImageProtocol.OPENAI_IMAGES -> if (useEdits) "/images/edits" else "/images/generations"
            protocol == LocalImageProtocol.OPENAI_CHAT -> "/chat/completions"
            else -> {
                val clean = modelId.trim().replace(Regex("^models/", RegexOption.IGNORE_CASE), "")
                require(isDirectRelayModelId(clean)) { "无效的生图模型 ID" }
                "/models/${URLEncoder.encode(clean, "UTF-8")}:generateContent"
            }
        }
        return origin + prefix + endpoint
    }

    fun shouldUseEditsEndpoint(model: String, hasRefs: Boolean): Boolean {
        if (!hasRefs) return false
        val lower = model.trim().lowercase()
        return textOnlyImageModels.none { lower.contains(it) }
    }

    fun isSiliconFlowHost(baseUrl: String): Boolean {
        val host = runCatching { URI(baseUrl.trim()).host.orEmpty().lowercase() }.getOrDefault("")
        return host == "api.siliconflow.cn" || host.endsWith(".siliconflow.cn") ||
            host == "api.siliconflow.com" || host.endsWith(".siliconflow.com")
    }

    fun isOpenRouterHost(baseUrl: String): Boolean {
        val host = runCatching { URI(baseUrl.trim()).host.orEmpty().lowercase() }.getOrDefault("")
        return host == "openrouter.ai" || host.endsWith(".openrouter.ai")
    }

    fun resolveOpenAiImageSize(model: String, aspect: String, siliconFlow: Boolean): String {
        val cleanAspect = ScenePromptLogic.normalizeAspect(aspect)
        val lower = model.trim().lowercase()
        if (lower.contains("dall-e-2")) return "1024x1024"
        if (lower.contains("dall-e-3")) {
            return when (cleanAspect) {
                "portrait" -> "1024x1792"
                "square" -> "1024x1024"
                else -> "1792x1024"
            }
        }
        if (siliconFlow) {
            return when (cleanAspect) {
                "portrait" -> "960x1280"
                "square" -> "1024x1024"
                else -> "1280x960"
            }
        }
        return when (cleanAspect) {
            "portrait" -> "1024x1536"
            "square" -> "1024x1024"
            else -> "1536x1024"
        }
    }

    fun detectImageType(bytes: ByteArray): DetectedImageType? {
        if (bytes.size < 12) return null
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        if (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47) return DetectedImageType(".png", "image/png")
        if (b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF) return DetectedImageType(".jpg", "image/jpeg")
        val riff = String(bytes, 0, 4, Charsets.US_ASCII)
        val webp = String(bytes, 8, 4, Charsets.US_ASCII)
        if (riff == "RIFF" && webp == "WEBP") return DetectedImageType(".webp", "image/webp")
        return null
    }

    /** Structural & dimension integrity validation so truncated or malformed payloads never persist. */
    fun validateImagePayload(bytes: ByteArray): DetectedImageType? {
        if (bytes.isEmpty() || bytes.size > MAX_IMAGE_BYTES) return null
        val detected = detectImageType(bytes) ?: return null
        val valid = when (detected.mime) {
            "image/png" -> validatePngStructure(bytes)
            "image/jpeg" -> validateJpegStructure(bytes)
            "image/webp" -> validateWebpStructure(bytes)
            else -> false
        }
        return if (valid) detected else null
    }

    private fun validatePngStructure(b: ByteArray): Boolean {
        if (b.size < 33) return false
        val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        for (i in sig.indices) if (b[i] != sig[i]) return false
        var pos = 8
        var sawIhdr = false
        var sawIdat = false
        var sawIend = false
        while (pos + 12 <= b.size) {
            val len = readUInt32Be(b, pos)
            if (len < 0 || pos + 12L + len > b.size.toLong()) return false
            val type = String(b, pos + 4, 4, Charsets.US_ASCII)
            val dataStart = pos + 8
            if (type == "IHDR") {
                if (len != 13L) return false
                val w = readUInt32Be(b, dataStart)
                val h = readUInt32Be(b, dataStart + 4)
                if (!validDimensions(w, h)) return false
                sawIhdr = true
            } else if (type == "IDAT" && len > 0L) {
                sawIdat = true
            } else if (type == "IEND") {
                sawIend = true
                break
            }
            pos += 12 + len.toInt()
        }
        return sawIhdr && sawIdat && sawIend
    }

    private fun validateJpegStructure(b: ByteArray): Boolean {
        if (b.size < 16) return false
        if ((b[0].toInt() and 0xFF) != 0xFF || (b[1].toInt() and 0xFF) != 0xD8) return false
        var pos = 2
        var sawSof = false
        var sawEoi = false
        while (pos + 1 < b.size) {
            if ((b[pos].toInt() and 0xFF) != 0xFF) return false
            while (pos < b.size && (b[pos].toInt() and 0xFF) == 0xFF) pos++
            if (pos >= b.size) break
            val marker = b[pos++].toInt() and 0xFF
            if (marker == 0xD9) {
                sawEoi = true
                break
            }
            if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) continue
            if (pos + 2 > b.size) return false
            val segLen = ((b[pos].toInt() and 0xFF) shl 8) or (b[pos + 1].toInt() and 0xFF)
            if (segLen < 2 || pos + segLen > b.size) return false
            if (marker in setOf(0xC0, 0xC1, 0xC2, 0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF)) {
                if (segLen < 7) return false
                val h = (((b[pos + 3].toInt() and 0xFF) shl 8) or (b[pos + 4].toInt() and 0xFF)).toLong()
                val w = (((b[pos + 5].toInt() and 0xFF) shl 8) or (b[pos + 6].toInt() and 0xFF)).toLong()
                if (!validDimensions(w, h)) return false
                sawSof = true
            }
            pos += segLen
            if (marker == 0xDA) {
                sawEoi = hasJpegEoi(b, pos)
                break
            }
        }
        return sawSof && sawEoi
    }

    private fun hasJpegEoi(b: ByteArray, from: Int): Boolean {
        for (i in b.size - 2 downTo from) {
            if ((b[i].toInt() and 0xFF) == 0xFF && (b[i + 1].toInt() and 0xFF) == 0xD9) return true
        }
        return false
    }

    private fun validateWebpStructure(b: ByteArray): Boolean {
        if (b.size < 20) return false
        val riffSize = readUInt32Le(b, 4)
        if (riffSize < 12L || riffSize + 8L > b.size.toLong()) return false
        val chunk = String(b, 12, 4, Charsets.US_ASCII)
        val chunkSize = readUInt32Le(b, 16)
        if (chunkSize <= 0L || 20L + chunkSize > b.size.toLong()) return false
        return chunk == "VP8 " || chunk == "VP8L" || chunk == "VP8X"
    }

    private fun validDimensions(w: Long, h: Long): Boolean =
        w in 1L..MAX_IMAGE_DIM.toLong() && h in 1L..MAX_IMAGE_DIM.toLong() && w * h <= MAX_IMAGE_PIXELS

    private fun readUInt32Be(b: ByteArray, o: Int): Long =
        (((b[o].toInt() and 0xFF).toLong()) shl 24) or (((b[o + 1].toInt() and 0xFF).toLong()) shl 16) or
            (((b[o + 2].toInt() and 0xFF).toLong()) shl 8) or (b[o + 3].toInt() and 0xFF).toLong()

    private fun readUInt32Le(b: ByteArray, o: Int): Long =
        (b[o].toInt() and 0xFF).toLong() or (((b[o + 1].toInt() and 0xFF).toLong()) shl 8) or
            (((b[o + 2].toInt() and 0xFF).toLong()) shl 16) or (((b[o + 3].toInt() and 0xFF).toLong()) shl 24)

    fun validateImageDownloadUrl(rawUrl: String): Result<String> {
        val value = rawUrl.trim()
        if (value.isEmpty() || value.length > 4096 || value.any { it.isISOControl() }) {
            return Result.failure(IllegalArgumentException("图片下载地址格式无效"))
        }
        val parsed = value.toHttpUrlOrNull()
            ?: return Result.failure(IllegalArgumentException("图片下载地址不可解析"))
        if (!parsed.scheme.equals("https", ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("仅允许从 HTTPS 安全地址下载生成图片"))
        }
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            return Result.failure(IllegalArgumentException("图片下载地址包含非法凭证段"))
        }
        val host = parsed.host.lowercase()
        if (host.isBlank() || host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) {
            return Result.failure(IllegalArgumentException("已拦截内网或本机图片下载地址"))
        }
        if (isPrivateOrLocalLiteral(host)) {
            return Result.failure(IllegalArgumentException("已拦截内网或保留地址的图片下载"))
        }
        return Result.success(parsed.toString())
    }

    fun isDisallowedAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress || addr.isMulticastAddress
        ) return true
        val raw = addr.address
        if (raw.size == 4) return isDisallowedIpv4Bytes(raw, 0)
        if (raw.size == 16) {
            val b0 = raw[0].toInt() and 0xFF
            val b1 = raw[1].toInt() and 0xFF
            val b2 = raw[2].toInt() and 0xFF
            val b3 = raw[3].toInt() and 0xFF
            if ((b0 and 0xFE) == 0xFC) return true // fc00::/7 ULA
            if (b0 == 0x20 && b1 == 0x01 && b2 == 0x0D && b3 == 0xB8) return true // 2001:db8::/32 doc
            if (b0 == 0x01 && b1 == 0x00 && raw.slice(2..7).all { it == 0.toByte() }) return true // 100::/64 discard
            val mappedPrefix = raw.slice(0..9).all { it == 0.toByte() } &&
                (raw[10].toInt() and 0xFF) == 0xFF && (raw[11].toInt() and 0xFF) == 0xFF
            if (mappedPrefix) return isDisallowedIpv4Bytes(raw, 12)
        }
        return false
    }

    private fun isDisallowedIpv4Bytes(raw: ByteArray, offset: Int): Boolean {
        val a = raw[offset].toInt() and 0xFF
        val b = raw[offset + 1].toInt() and 0xFF
        val c = raw[offset + 2].toInt() and 0xFF
        if (a == 0 || a == 127 || a == 10 || a >= 224) return true
        if (a == 100 && b in 64..127) return true // CGNAT 100.64.0.0/10
        if (a == 169 && b == 254) return true // link-local
        if (a == 172 && b in 16..31) return true // RFC1918
        if (a == 192 && b == 168) return true // RFC1918
        if (a == 192 && b == 0 && (c == 0 || c == 2)) return true // IETF / TEST-NET-1
        if (a == 198 && (b == 18 || b == 19)) return true // benchmark 198.18.0.0/15
        if (a == 198 && b == 51 && c == 100) return true // TEST-NET-2
        if (a == 203 && b == 0 && c == 113) return true // TEST-NET-3
        return false
    }

    private fun isPrivateOrLocalLiteral(host: String): Boolean {
        val bare = host.removePrefix("[").removeSuffix("]")
        val looksIp = bare.all { it.isDigit() || it == '.' } || ':' in bare
        if (!looksIp) return false
        return runCatching { isDisallowedAddress(InetAddress.getByName(bare)) }.getOrDefault(true)
    }

    fun parseImageResponse(
        protocol: LocalImageProtocol,
        rawJson: String,
        json: Json = Json { ignoreUnknownKeys = true },
    ): Result<ExtractedImagePayload> {
        val root = try {
            json.parseToJsonElement(rawJson).jsonObject
        } catch (err: Exception) {
            return Result.failure(IllegalArgumentException("生图接口返回的不是有效 JSON 数据"))
        }
        return when (protocol) {
            LocalImageProtocol.OPENAI_IMAGES -> parseOpenAiImages(root)
            LocalImageProtocol.GEMINI_NATIVE -> parseGeminiNative(root)
            LocalImageProtocol.OPENAI_CHAT -> parseOpenAiChat(root)
        }
    }

    private fun parseOpenAiImages(root: JsonObject): Result<ExtractedImagePayload> {
        val arr = (root["data"] as? JsonArray) ?: (root["images"] as? JsonArray)
        val first = arr?.firstOrNull() as? JsonObject
            ?: return Result.failure(IllegalArgumentException("生图接口未返回有效图片数据"))
        val b64 = (first["b64_json"] ?: first["image_base64"] ?: first["base64"])
            ?.let { it as? JsonPrimitive }?.contentOrNull?.trim().orEmpty()
        if (b64.isNotEmpty()) return decodeBoundedBase64(b64)
        val url = (first["url"] ?: first["image_url"])
            ?.let { it as? JsonPrimitive }?.contentOrNull?.trim().orEmpty()
        if (url.isNotEmpty()) return extractFromUrlOrDataUri(url)
        return Result.failure(IllegalArgumentException("生图接口返回的图片字段格式不受支持"))
    }

    private fun parseGeminiNative(root: JsonObject): Result<ExtractedImagePayload> {
        val candidates = root["candidates"] as? JsonArray
        if (candidates != null) {
            for (cand in candidates) {
                val obj = cand as? JsonObject ?: continue
                val parts = ((obj["content"] as? JsonObject)?.get("parts") as? JsonArray) ?: continue
                for (part in parts) {
                    val partObj = part as? JsonObject ?: continue
                    val inline = (partObj["inlineData"] as? JsonObject) ?: (partObj["inline_data"] as? JsonObject)
                    val b64 = inline?.get("data")?.let { it as? JsonPrimitive }?.contentOrNull?.trim().orEmpty()
                    if (b64.isNotEmpty()) return decodeBoundedBase64(b64)
                }
            }
            val finish = (candidates.firstOrNull() as? JsonObject)?.get("finishReason")
                ?.let { it as? JsonPrimitive }?.contentOrNull.orEmpty()
            if (finish.equals("SAFETY", ignoreCase = true) || finish.equals("IMAGE_SAFETY", ignoreCase = true)) {
                return Result.failure(IllegalArgumentException("画面描述触发了模型安全审核，请调整补充描述后重试"))
            }
        }
        val block = (root["promptFeedback"] as? JsonObject)?.get("blockReason")
            ?.let { it as? JsonPrimitive }?.contentOrNull.orEmpty()
        if (block.isNotEmpty()) {
            return Result.failure(IllegalArgumentException("请求触发模型安全拦截（$block），请调整描述后重试"))
        }
        return Result.failure(IllegalArgumentException("Gemini 接口未返回图片数据，请确认所选模型支持生图"))
    }

    private fun parseOpenAiChat(root: JsonObject): Result<ExtractedImagePayload> {
        val choices = root["choices"] as? JsonArray
        val message = (choices?.firstOrNull() as? JsonObject)?.get("message") as? JsonObject
            ?: return Result.failure(IllegalArgumentException("对话生图接口未返回有效消息"))
        (message["images"] as? JsonArray)?.let { images ->
            for (entry in images) extractFromChatPart(entry)?.let { return it }
        }
        val content = message["content"]
        if (content is JsonArray) {
            for (part in content) extractFromChatPart(part)?.let { return it }
        } else if (content is JsonPrimitive && content.isString) {
            val text = content.content
            dataUriRegex.find(text)?.groupValues?.getOrNull(1)?.let { return decodeBoundedBase64(it) }
            markdownUrlRegex.find(text)?.groupValues?.getOrNull(1)?.let { return extractFromUrlOrDataUri(it) }
            bareHttpsUrlRegex.find(text)?.value?.let { return extractFromUrlOrDataUri(it) }
        }
        return Result.failure(IllegalArgumentException("对话接口仅返回了文字，未包含可解析的图片"))
    }

    private fun extractFromChatPart(element: JsonElement): Result<ExtractedImagePayload>? {
        val obj = element as? JsonObject ?: return null
        val imageUrlObj = obj["image_url"] as? JsonObject
        val urlFromObj = imageUrlObj?.get("url")?.let { it as? JsonPrimitive }?.contentOrNull?.trim().orEmpty()
        if (urlFromObj.isNotEmpty()) return extractFromUrlOrDataUri(urlFromObj)
        val directUrl = (obj["url"] ?: obj["image_url"])?.let { it as? JsonPrimitive }?.contentOrNull?.trim().orEmpty()
        if (directUrl.isNotEmpty()) return extractFromUrlOrDataUri(directUrl)
        val b64 = (obj["b64_json"] ?: (obj["inline_data"] as? JsonObject)?.get("data"))
            ?.let { it as? JsonPrimitive }?.contentOrNull?.trim().orEmpty()
        if (b64.isNotEmpty()) return decodeBoundedBase64(b64)
        val text = obj["text"]?.let { it as? JsonPrimitive }?.contentOrNull.orEmpty()
        if (text.isNotEmpty()) {
            dataUriRegex.find(text)?.groupValues?.getOrNull(1)?.let { return decodeBoundedBase64(it) }
            markdownUrlRegex.find(text)?.groupValues?.getOrNull(1)?.let { return extractFromUrlOrDataUri(it) }
        }
        return null
    }

    private fun extractFromUrlOrDataUri(raw: String): Result<ExtractedImagePayload> {
        val clean = raw.trim()
        dataUriRegex.find(clean)?.groupValues?.getOrNull(1)?.let { return decodeBoundedBase64(it) }
        val validated = validateImageDownloadUrl(clean).getOrElse { return Result.failure(it) }
        return Result.success(ExtractedImagePayload.RemoteUrl(validated))
    }

    fun decodeBoundedBase64(raw: String): Result<ExtractedImagePayload> {
        val normalized = raw.replace(Regex("^data:image/[a-z0-9.+-]+;base64,", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), "")
            .replace('-', '+')
            .replace('_', '/')
        val pad = normalized.length % 4
        val stripped = if (pad == 0) normalized else normalized + "=".repeat(4 - pad)
        val maxB64Chars = ((MAX_IMAGE_BYTES.toLong() * 4L) / 3L) + 128L
        if (stripped.isEmpty() || stripped.length > maxB64Chars) {
            return Result.failure(IllegalArgumentException("生成的图片体积超出 16MB 安全上限"))
        }
        val bytes = try {
            Base64.getDecoder().decode(stripped)
        } catch (err: IllegalArgumentException) {
            return Result.failure(IllegalArgumentException("图片 Base64 编码损坏，无法解码"))
        }
        if (bytes.isEmpty() || bytes.size > MAX_IMAGE_BYTES) {
            return Result.failure(IllegalArgumentException("生成的图片体积异常"))
        }
        return Result.success(ExtractedImagePayload.InlineBytes(bytes))
    }

    fun extractApiErrorMessage(rawText: String, statusCode: Int, apiKey: String, json: Json): String {
        val redactedFull = redactSecret(rawText, apiKey)
        val extracted = runCatching {
            val root = json.parseToJsonElement(redactedFull).jsonObject
            val errObj = root["error"] as? JsonObject
            errObj?.get("message")?.jsonPrimitive?.contentOrNull
                ?: root["message"]?.jsonPrimitive?.contentOrNull
                ?: root["error"]?.jsonPrimitive?.contentOrNull
        }.getOrNull().orEmpty()
        val clean = redactSecret(extracted, apiKey).replace(Regex("\\s+"), " ").trim()
        val msg = clean.ifBlank { "生图接口返回 HTTP $statusCode" }
        return if (msg.length > 220) msg.take(219) + "…" else msg
    }
}
