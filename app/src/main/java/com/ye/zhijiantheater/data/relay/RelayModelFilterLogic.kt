package com.ye.zhijiantheater.data.relay

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

enum class RelayModelListFilter {
    CHAT,
    IMAGE_OPENAI_IMAGES,
    IMAGE_OPENAI_CHAT,
    IMAGE_GEMINI_NATIVE,
    ALL,
}

data class FilteredRelayModelList(
    val models: List<String>,
    val filteredOutCount: Int = 0,
)

object RelayModelFilterLogic {
    private val nonInteractiveId = Regex(
        """(?:^|[-_/:.])(?:embeddings?|embed|rerank(?:er)?|text2vec|bge|bce-reranker|m3e|voyage|nomic-embed|""" +
            """gte-(?:large|base|small|qwen|multilingual)|whisper|tts|stt|asr|transcribe|transcription|""" +
            """realtime|audio|speech|voice|cosyvoice|sensevoice|funasr|fish-speech|elevenlabs|cartesia|playht|""" +
            """moderation|omni-moderation|llama-guard|shieldgemma|aqa|text-davinci|text-curie|text-babbage|text-ada|""" +
            """davinci-002|babbage-002|gpt-3\.5-turbo-instruct|robotics|computer-use|live-preview|""" +
            """sora|veo|kling|runway|luma|pika|vidu|hailuo|cogvideox?|seedance|suno|udio|lyria|""" +
            """t2v|i2v|text-to-video|image-to-video|video-gen|video)(?:[-_/:.]|$)""",
        RegexOption.IGNORE_CASE,
    )
    private val geminiLiveId = Regex(
        """(?:^|[-_/:.])(?:gemini|flash)[-_/:.](?:.*[-_/:.])?live(?:[-_/:.]|$)""",
        RegexOption.IGNORE_CASE,
    )
    private val nonChatDeepResearchId = Regex(
        """(?:^|[-_/:.])deep-research(?:[-_/:.]|$)""",
        RegexOption.IGNORE_CASE,
    )
    private val sonarId = Regex("""(?:^|[-_/:.])sonar(?:[-_/:.]|$)""", RegexOption.IGNORE_CASE)
    private val responsesOnlyId = Regex(
        """(?:^|[-_/:.])(?:o1-pro|o3-pro|gpt-5(?:\.\d+)?-pro|codex-mini(?:-latest)?|gpt-5(?:\.\d+)?-codex)(?:[-_/:.]|$)""",
        RegexOption.IGNORE_CASE,
    )
    private val imageAnyId = Regex(
        """(?:^|[-_/:.])(?:dall-?e|gpt-image|chatgpt-image|qwen-image|imagen|flux|sdxl|stable-diffusion|""" +
            """midjourney|ideogram|recraft|kolors|cogview|wanx|seedream|jimeng|nano-banana|""" +
            """image-generation|image-preview|image-edit|text-to-image|t2i|i2i|inpainting|outpainting|""" +
            """upscale|remove-bg|image)(?:[-_/:.]|$)""",
        RegexOption.IGNORE_CASE,
    )
    private val openAiImagesOnlyId = Regex(
        """(?:^|[-_/:.])(?:dall-?e|gpt-image|qwen-image|flux|sdxl|stable-diffusion|ideogram|recraft|""" +
            """kolors|cogview|wanx|seedream|jimeng|text-to-image|t2i)(?:[-_/:.]|$)""",
        RegexOption.IGNORE_CASE,
    )
    private val openAiChatImageId = Regex(
        """(?:^|[-_/:.])(?:gpt-4o-image|chatgpt-image|nano-banana|grok-[^/:]*-image|gemini-[^/:]*-image|""" +
            """image-generation|image-preview)(?:[-_/:.]|$)""",
        RegexOption.IGNORE_CASE,
    )
    private val geminiGenerateImageId = Regex(
        """(?:^|[-_/:.])(?:nano-banana|image-generation|image-preview|image)(?:[-_/:.]|$)""",
        RegexOption.IGNORE_CASE,
    )
    private val imagenPredictOnlyId = Regex("""(?:^|[-_/:.])imagen(?:[-_/:.]|$)""", RegexOption.IGNORE_CASE)
    private val fineTunePrefix = Regex("""^ft:""", RegexOption.IGNORE_CASE)
    private val mjActionPrefix = Regex("""^mj_""", RegexOption.IGNORE_CASE)
    private val geminiMethodPath = Regex("""^models/[^/]+:([a-z0-9_]+)$""", RegexOption.IGNORE_CASE)
    private val geminiBareMethods = setOf(
        "generatecontent", "streamgeneratecontent", "predict", "generateimages",
        "embedcontent", "batchembedcontents", "counttokens",
    )

    private data class EndpointInfo(
        val tokens: List<String>,
        val geminiMethodEndpoints: List<String>,
    )

    private val inactiveStatuses = setOf("disabled", "inactive", "unavailable", "deprecated", "offline", "maintenance")
    private val nonChatTypes = setOf(
        "embedding", "embeddings", "rerank", "reranker", "image", "images", "image_generation", "image-generation",
        "audio", "tts", "stt", "asr", "speech", "transcription", "realtime", "video", "music", "moderation",
        "completion", "responses",
    )
    private val nonImageTypes = setOf(
        "embedding", "embeddings", "rerank", "reranker", "audio", "tts", "stt", "asr",
        "speech", "transcription", "realtime", "video", "music", "moderation",
    )
    private val openAiChatEndpoints = setOf("openai", "chat", "openai-chat", "chat_completions", "chat/completions")
    private val anthropicChatEndpoints = setOf("anthropic", "claude", "messages")
    private val geminiStreamChatEndpoints = setOf("gemini", "google", "streamgeneratecontent")
    private val geminiChatMethods = setOf("generatecontent", "streamgeneratecontent")
    private val geminiNativeImageEndpoints = setOf("gemini", "google", "generatecontent")
    private val openAiImagesGenEndpoints = setOf(
        "image-generation", "image_generation", "images", "image", "dalle", "dall-e", "images/generations",
    )
    private val versionPathPrefix = Regex("""^/?(?:api/)?(?:v\d+(?:alpha|beta)?|openai)/""", RegexOption.IGNORE_CASE)

    fun parseAndFilter(
        protocol: DirectRelayProtocol,
        raw: String,
        apiKey: String,
        json: Json,
        filter: RelayModelListFilter = RelayModelListFilter.CHAT,
    ): FilteredRelayModelList {
        val gemini = protocol == DirectRelayProtocol.GEMINI
        val root = json.parseToJsonElement(raw) as? JsonObject ?: throw IllegalArgumentException("模型列表响应格式无效")
        val rows = (root[if (gemini) "models" else "data"] as? JsonArray)
            ?: throw IllegalArgumentException("模型列表缺少数据字段")
        val accepted = LinkedHashSet<String>()
        val rejected = LinkedHashSet<String>()
        for (row in rows) {
            val obj = row as? JsonObject ?: continue
            val value = obj[if (gemini) "name" else "id"] as? JsonPrimitive ?: continue
            if (!value.isString) continue
            val rawId = (if (gemini) value.content.removePrefix("models/") else value.content).trim()
            if (rawId.isEmpty() || redactSecret(rawId, apiKey) != rawId) continue
            if (!isDirectRelayModelId(rawId)) {
                rejected.add(rawId)
                continue
            }
            if (isUsableModel(protocol, rawId, obj, filter)) {
                accepted.add(rawId)
                rejected.remove(rawId)
            } else if (rawId !in accepted) {
                rejected.add(rawId)
            }
        }
        return FilteredRelayModelList(accepted.toList(), rejected.size)
    }

    fun isUsableModel(
        protocol: DirectRelayProtocol,
        modelId: String,
        meta: JsonObject,
        filter: RelayModelListFilter,
    ): Boolean {
        if (!isDirectRelayModelId(modelId) || isExplicitlyDisabled(meta)) return false
        if (filter == RelayModelListFilter.ALL) return true
        val endpoints = readEndpoints(meta)
        val outputs = readOutputModalities(meta)
        val geminiMethods = readGeminiMethods(protocol, meta)
        if (!matchesDeclaredType(meta, filter)) return false
        val targetId = extractTargetModelId(modelId) ?: return false
        return when (filter) {
            RelayModelListFilter.CHAT -> isUsableChatModel(protocol, targetId, endpoints, outputs, geminiMethods)
            RelayModelListFilter.IMAGE_OPENAI_IMAGES -> isUsableOpenAiImagesModel(targetId, endpoints, outputs)
            RelayModelListFilter.IMAGE_OPENAI_CHAT -> isUsableOpenAiChatImageModel(targetId, endpoints, outputs)
            RelayModelListFilter.IMAGE_GEMINI_NATIVE -> isUsableGeminiNativeImageModel(targetId, endpoints, outputs, geminiMethods)
            RelayModelListFilter.ALL -> true
        }
    }

    private fun extractTargetModelId(modelId: String): String? =
        if (fineTunePrefix.containsMatchIn(modelId)) modelId.substring(3).substringBefore(':').ifBlank { null }
        else modelId

    private fun isUsableChatModel(
        protocol: DirectRelayProtocol,
        targetId: String,
        endpoints: EndpointInfo?,
        outputs: List<String>?,
        geminiMethods: List<String>?,
    ): Boolean {
        val explicitChatEndpoint: Boolean
        if (protocol == DirectRelayProtocol.GEMINI) {
            val methodEndpoints = endpoints?.geminiMethodEndpoints.orEmpty()
            if (methodEndpoints.isNotEmpty()) {
                if ("streamgeneratecontent" !in methodEndpoints) return false
                explicitChatEndpoint = true
            } else {
                if (geminiMethods != null && geminiMethods.none { it.lowercase() in geminiChatMethods }) return false
                explicitChatEndpoint = endpoints != null && endpoints.tokens.any { it in geminiStreamChatEndpoints }
                if (endpoints != null && !explicitChatEndpoint) return false
            }
        } else {
            val allowed = when (protocol) {
                DirectRelayProtocol.OPENAI -> openAiChatEndpoints
                DirectRelayProtocol.ANTHROPIC -> anthropicChatEndpoints
                DirectRelayProtocol.GEMINI -> geminiStreamChatEndpoints
            }
            explicitChatEndpoint = endpoints != null && endpoints.tokens.any { it in allowed }
            if (endpoints != null && !explicitChatEndpoint) return false
        }
        val explicitTextOutput = outputs != null && "text" in outputs
        if (outputs != null && !explicitTextOutput) return false
        if (nonInteractiveId.containsMatchIn(targetId) || geminiLiveId.containsMatchIn(targetId)) return false
        if (mjActionPrefix.containsMatchIn(targetId) || imageAnyId.containsMatchIn(targetId)) return false
        if (nonChatDeepResearchId.containsMatchIn(targetId) && !sonarId.containsMatchIn(targetId)) return false
        if (responsesOnlyId.containsMatchIn(targetId) && !explicitChatEndpoint) return false
        return true
    }

    private fun isUsableOpenAiImagesModel(
        targetId: String,
        endpoints: EndpointInfo?,
        outputs: List<String>?,
    ): Boolean {
        if (nonInteractiveId.containsMatchIn(targetId) || geminiLiveId.containsMatchIn(targetId)) return false
        val hasGenEndpoint = endpoints != null && endpoints.tokens.any { it in openAiImagesGenEndpoints }
        if (endpoints != null && !hasGenEndpoint) return false
        if (outputs != null && "image" !in outputs) return false
        return hasGenEndpoint || openAiImagesOnlyId.containsMatchIn(targetId)
    }

    private fun isUsableOpenAiChatImageModel(
        targetId: String,
        endpoints: EndpointInfo?,
        outputs: List<String>?,
    ): Boolean {
        if (nonInteractiveId.containsMatchIn(targetId) || geminiLiveId.containsMatchIn(targetId)) return false
        if (endpoints != null && endpoints.tokens.none { it in openAiChatEndpoints }) return false
        if (outputs != null && "image" !in outputs) return false
        val explicitImageOut = outputs != null && "image" in outputs
        return explicitImageOut || openAiChatImageId.containsMatchIn(targetId)
    }

    private fun isUsableGeminiNativeImageModel(
        targetId: String,
        endpoints: EndpointInfo?,
        outputs: List<String>?,
        geminiMethods: List<String>?,
    ): Boolean {
        if (nonInteractiveId.containsMatchIn(targetId) || geminiLiveId.containsMatchIn(targetId)) return false
        if (imagenPredictOnlyId.containsMatchIn(targetId)) return false
        val methodEndpoints = endpoints?.geminiMethodEndpoints.orEmpty()
        if (methodEndpoints.isNotEmpty()) {
            if ("generatecontent" !in methodEndpoints) return false
        } else {
            if (geminiMethods != null && geminiMethods.none { it.equals("generateContent", ignoreCase = true) }) return false
            if (endpoints != null && endpoints.tokens.none { it in geminiNativeImageEndpoints }) return false
        }
        if (outputs != null && "image" !in outputs) return false
        val explicitImageOut = outputs != null && "image" in outputs
        return explicitImageOut || geminiGenerateImageId.containsMatchIn(targetId)
    }

    private fun isExplicitlyDisabled(meta: JsonObject): Boolean {
        if (meta.boolFlag("enabled") == false || meta.boolFlag("available") == false || meta.boolFlag("active") == false) return true
        if (meta.boolFlag("deprecated") == true) return true
        val status = (meta.str("status") ?: meta.str("state"))?.lowercase()
        return status != null && status in inactiveStatuses
    }

    private fun matchesDeclaredType(meta: JsonObject, filter: RelayModelListFilter): Boolean {
        val declared = listOfNotNull(
            meta.str("type"), meta.str("mode"), meta.str("model_type"), meta.str("task"),
        ).map { it.lowercase() }
        if (declared.isEmpty()) return true
        val blocked = if (filter == RelayModelListFilter.CHAT) nonChatTypes else nonImageTypes
        return declared.none { it in blocked }
    }

    private fun readGeminiMethods(protocol: DirectRelayProtocol, meta: JsonObject): List<String>? {
        if (protocol != DirectRelayProtocol.GEMINI) return null
        return meta.nullableStringList("supportedGenerationMethods")
    }

    private fun readEndpoints(meta: JsonObject): EndpointInfo? {
        val keys = listOf("supported_endpoint_types", "endpoint_types", "endpoints")
        var present = false
        val tokens = mutableListOf<String>()
        val pathMethods = mutableListOf<String>()
        for (key in keys) {
            val items = meta.nullableStringList(key) ?: continue
            present = true
            for (item in items) {
                val stripped = versionPathPrefix.replace(item.trim().lowercase().substringBefore('?'), "").trim('/')
                val method = geminiMethodPath.matchEntire(stripped)?.groupValues?.get(1)
                if (method != null) {
                    tokens += method
                    pathMethods += method
                } else {
                    tokens += stripped
                    if (stripped in geminiBareMethods) pathMethods += stripped
                }
            }
        }
        return if (present) EndpointInfo(tokens, pathMethods) else null
    }

    private fun readOutputModalities(meta: JsonObject): List<String>? {
        val arch = meta["architecture"] as? JsonObject ?: return null
        return arch.nullableStringList("output_modalities")?.map { it.lowercase() }
    }

    private fun JsonObject.str(key: String): String? =
        (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.boolFlag(key: String): Boolean? {
        val p = get(key) as? JsonPrimitive ?: return null
        p.booleanOrNull?.let { return it }
        p.intOrNull?.let { return if (it == 0) false else if (it == 1) true else null }
        val text = p.contentOrNull?.trim()?.lowercase() ?: return null
        return when (text) {
            "true", "1" -> true
            "false", "0" -> false
            else -> null
        }
    }

    private fun JsonObject.nullableStringList(key: String): List<String>? {
        val el = get(key) ?: return null
        if (el is JsonNull) return null
        val arr = el as? JsonArray ?: return null
        return arr.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim() }
            .filter { it.isNotEmpty() }
    }
}
