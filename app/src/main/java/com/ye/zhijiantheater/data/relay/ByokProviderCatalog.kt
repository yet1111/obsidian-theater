package com.ye.zhijiantheater.data.relay

enum class ProviderNetworkTag(val label: String) {
    DOMESTIC_DIRECT("国内直连"), FREE_TIER("有免费额度"), GLOBAL_NETWORK("需国际网络"), CUSTOM("自定义接口")
}

data class ByokProviderPreset(
    val id: String, val displayName: String, val subtitle: String, val networkTags: List<ProviderNetworkTag>,
    val protocol: DirectRelayProtocol, val defaultBaseUrl: String, val recommendedModels: List<String>,
    val keyHint: String, val consoleUrl: String, val isCustom: Boolean = false,
)

sealed interface KeyDetectionResult {
    data object Empty : KeyDetectionResult
    data class Invalid(val reason: String) : KeyDetectionResult
    data class Matched(val presetId: String) : KeyDetectionResult
    data class Ambiguous(val candidateIds: List<String>) : KeyDetectionResult
}

object ByokProviderCatalog {
    private val domestic = listOf(ProviderNetworkTag.DOMESTIC_DIRECT)
    private val international = listOf(ProviderNetworkTag.GLOBAL_NETWORK)
    private val free = listOf(ProviderNetworkTag.FREE_TIER) + international
    val presets = listOf(
        ByokProviderPreset("deepseek", "DeepSeek", "深度求索官方接口", domestic, DirectRelayProtocol.OPENAI,
            "https://api.deepseek.com", listOf("deepseek-chat", "deepseek-reasoner"),
            "在开放平台创建 API Key", "https://platform.deepseek.com/api_keys"),
        ByokProviderPreset("siliconflow", "硅基流动", "一个接口接入多种开源模型", domestic, DirectRelayProtocol.OPENAI,
            "https://api.siliconflow.cn/v1", listOf("deepseek-ai/DeepSeek-V3", "Qwen/Qwen2.5-72B-Instruct"),
            "从控制台的 API 密钥页复制", "https://cloud.siliconflow.cn/account/ak"),
        ByokProviderPreset("custom", "自定义中转站", "OneAPI / NewAPI 兼容接口", listOf(ProviderNetworkTag.CUSTOM),
            DirectRelayProtocol.OPENAI, "", emptyList(), "从你的中转站复制令牌和接口地址", "", isCustom = true),
        ByokProviderPreset("gemini", "Google Gemini", "Google AI Studio", free, DirectRelayProtocol.GEMINI,
            "https://generativelanguage.googleapis.com", listOf("gemini-2.5-flash", "gemini-2.5-pro"),
            "从 AI Studio 复制 API Key", "https://aistudio.google.com/apikey"),
        ByokProviderPreset("openrouter", "OpenRouter", "多厂商模型目录", free, DirectRelayProtocol.OPENAI,
            "https://openrouter.ai/api/v1", listOf("deepseek/deepseek-chat-v3-0324:free", "google/gemini-2.5-flash", "anthropic/claude-sonnet-4"),
            "从 Keys 页面创建密钥", "https://openrouter.ai/settings/keys"),
        ByokProviderPreset("anthropic", "Anthropic Claude", "Claude 官方接口", international, DirectRelayProtocol.ANTHROPIC,
            "https://api.anthropic.com", listOf("claude-sonnet-4-20250514", "claude-3-7-sonnet-20250219"),
            "从 Console 的 API Keys 页面复制", "https://console.anthropic.com/settings/keys"),
        ByokProviderPreset("openai", "OpenAI", "OpenAI 官方接口", international, DirectRelayProtocol.OPENAI,
            "https://api.openai.com/v1", listOf("gpt-4.1", "gpt-4o"),
            "创建项目 API Key 后复制", "https://platform.openai.com/api-keys"),
    )

    fun detectFromKey(rawKey: String): KeyDetectionResult {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) return KeyDetectionResult.Empty
        if (trimmed.any { it.code !in 32..126 }) {
            return KeyDetectionResult.Invalid("粘贴内容包含中文、换行或无效字符，请只复制纯英文 API Key")
        }
        return when {
            trimmed.startsWith("AIza") && trimmed.length >= 20 -> KeyDetectionResult.Matched("gemini")
            trimmed.startsWith("sk-ant-") -> KeyDetectionResult.Matched("anthropic")
            trimmed.startsWith("sk-or-") -> KeyDetectionResult.Matched("openrouter")
            trimmed.startsWith("sk-proj-") -> KeyDetectionResult.Matched("openai")
            trimmed.startsWith("sk-") -> KeyDetectionResult.Ambiguous(listOf("deepseek", "siliconflow", "custom", "openai"))
            trimmed.length >= 8 -> KeyDetectionResult.Ambiguous(listOf("custom", "deepseek", "siliconflow"))
            else -> KeyDetectionResult.Invalid("API Key 长度过短，请确认已完整复制")
        }
    }

    fun validateBaseUrl(raw: String, requireHttps: Boolean): Result<String> {
        val url = normalizeBaseUrl(raw) ?: return Result.failure(IllegalArgumentException("请填写有效的接口地址"))
        if (requireHttps && !url.startsWith("https://", ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("公测版仅支持 HTTPS 加密接口地址，以防密钥明文传输"))
        }
        return Result.success(url)
    }

    fun pickRecommendedModel(preset: ByokProviderPreset?, fetchedModels: List<String>): String {
        val recommendations = preset?.recommendedModels.orEmpty()
        for (name in recommendations) {
            fetchedModels.find { it == name }?.let { return it }
            fetchedModels.find { it.substringAfterLast('/') == name.substringAfterLast('/') }?.let { return it }
        }
        return fetchedModels.firstOrNull { model -> model.isNotBlank() &&
            listOf("embedding", "tts", "whisper", "moderation").none { model.contains(it, ignoreCase = true) }
        } ?: recommendations.firstOrNull().orEmpty()
    }
}
