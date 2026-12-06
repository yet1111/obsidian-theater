package com.ye.zhijiantheater.data.persona

import com.ye.zhijiantheater.data.cardforge.*
import com.ye.zhijiantheater.data.local.VaultAssetEntity
import com.ye.zhijiantheater.data.local.VaultBookPersonaBindingEntity
import com.ye.zhijiantheater.data.local.VaultNovelEntity
import com.ye.zhijiantheater.data.local.VaultPlayerPersonaEntity
import com.ye.zhijiantheater.data.vault.LocalPromptCacheLogic
import kotlinx.serialization.json.*

object PlayerPersonaPromptLogic {
    private const val START = "<!-- zj:player-identity:start -->"
    private const val END = "<!-- zj:player-identity:end -->"
    private val baked = Regex("$START.*?$END", RegexOption.DOT_MATCHES_ALL)

    fun resolve(
        novel: VaultNovelEntity, bookAvatar: VaultAssetEntity?, binding: VaultBookPersonaBindingEntity?,
        specific: VaultPlayerPersonaEntity?, default: VaultPlayerPersonaEntity?,
    ): EffectivePlayerIdentity = resolveIdentity(
        fallbackPlayerName = novel.playerName,
        fallbackAvatarSha = bookAvatar?.sha256.orEmpty(),
        fallbackAvatarUrl = bookAvatar?.downloadPath.orEmpty(),
        fallbackAvatarFile = bookAvatar?.fileParam.orEmpty(),
        fallbackFingerprintSeed = novel.geminiMd.orEmpty().trim(),
        binding = binding,
        specific = specific,
        default = default,
    )

    fun resolveForRemoteBook(
        fallbackPlayerName: String,
        fallbackAvatarUrl: String,
        fallbackAvatarFile: String,
        binding: VaultBookPersonaBindingEntity?,
        specific: VaultPlayerPersonaEntity?,
        default: VaultPlayerPersonaEntity?,
    ): EffectivePlayerIdentity = resolveIdentity(
        fallbackPlayerName = fallbackPlayerName,
        fallbackAvatarSha = "",
        fallbackAvatarUrl = fallbackAvatarUrl,
        fallbackAvatarFile = fallbackAvatarFile,
        fallbackFingerprintSeed = fallbackPlayerName.trim(),
        binding = binding,
        specific = specific,
        default = default,
    )

    private fun resolveIdentity(
        fallbackPlayerName: String,
        fallbackAvatarSha: String,
        fallbackAvatarUrl: String,
        fallbackAvatarFile: String,
        fallbackFingerprintSeed: String,
        binding: VaultBookPersonaBindingEntity?,
        specific: VaultPlayerPersonaEntity?,
        default: VaultPlayerPersonaEntity?,
    ): EffectivePlayerIdentity {
        val mode = BookPersonaBindingMode.fromWire(binding?.mode)
        val selected = when (mode) {
            BookPersonaBindingMode.BOOK_NATIVE -> null
            BookPersonaBindingMode.SPECIFIC -> specific?.takeIf { it.personaId == binding?.personaId } ?: default
            BookPersonaBindingMode.FOLLOW_DEFAULT -> default
        }
        val source = when {
            selected == null -> EffectivePersonaSource.BOOK_NATIVE
            mode == BookPersonaBindingMode.SPECIFIC && selected.personaId == binding?.personaId -> EffectivePersonaSource.BOOK_SPECIFIC
            else -> EffectivePersonaSource.GLOBAL_DEFAULT
        }
        val portrait = selected?.avatarSha256?.takeIf(String::isNotBlank)
        val fingerprint = selected?.run {
            val fields = listOf(personaId, displayName, tagline, pronouns, personaText, avatarSha256, avatarPrompt)
            LocalPromptCacheLogic.sha256Hex(fields.joinToString("") { "${it.length}:$it" })
        } ?: LocalPromptCacheLogic.sha256Hex(fallbackFingerprintSeed)
        return EffectivePlayerIdentity(
            source, selected?.personaId, mode, selected?.displayName ?: fallbackPlayerName, selected?.pronouns.orEmpty(),
            selected?.personaText.orEmpty(), portrait ?: fallbackAvatarSha,
            if (portrait == null) fallbackAvatarUrl else PlayerPersonaImagePaths.path(selected.personaId, portrait),
            if (portrait == null) fallbackAvatarFile else "", fingerprint,
        )
    }

    fun applyToGeminiMd(geminiMd: String, effective: EffectivePlayerIdentity?): String {
        if (effective == null || effective.source == EffectivePersonaSource.BOOK_NATIVE) return geminiMd
        fun literal(value: String) = value.replace("<!-- zj:player-identity:", "&lt;!-- zj:player-identity:")
        return buildString {
            val body = baked.replace(geminiMd, "").trimEnd()
            if (body.isNotEmpty()) append(body).append("\n\n")
            appendLine(START)
            appendLine("## 玩家设定（用户自选）")
            appendLine("<!-- ${effective.contentFingerprint} -->")
            appendLine("- 玩家称呼：${literal(effective.playerName)}")
            if (effective.pronouns.isNotBlank()) appendLine("- 玩家人称：${literal(effective.pronouns)}")
            appendLine("- 玩家人设：${literal(effective.personaText).ifBlank { "客观留白，以玩家在对话中的自述为准。" }}")
            appendLine("- 互动边界：尊重玩家自选称呼与人称，禁止替玩家说话、编造内心或越权做决定。")
            append(END)
        }
    }

    internal const val INTERVIEW = "你与玩家共创主控身份。尊重自选称呼、人称，不推断性别。" +
        "每轮提1至3道轻量选择题，允许自填；信息足够时可设readyToForge为true并给readinessHint。" +
        "输出JSON对象，含reply、questions、readyToForge、readinessHint；每题含id、question及options，每项含id和label。"
    internal const val GENERATE = "依据灵感和已确认的问答，创作玩家自己扮演的主控。保留自选称呼和人称，未指定人称时留空，不推断性别。" +
        "仅输出JSON字符串字段displayName、tagline、pronouns、personaText、avatarPrompt，UTF-8字节上限依次为128、180、48、3072、1200。"

    fun parseInterview(raw: String): ForgeInterviewTurnResult {
        val obj = requireNotNull(CardForgeParserLogic.findObject(raw) {
            it["questions"] is JsonArray || (it["readyToForge"] as? JsonPrimitive)?.booleanOrNull == true
        }) { "共创回复格式有误" }
        val ready = (obj["readyToForge"] as? JsonPrimitive)?.booleanOrNull == true
        val rows = (obj["questions"] as? JsonArray).orEmpty().take(3)
        val questions = rows.mapIndexed { i, element ->
            val row = requireNotNull(element as? JsonObject) { "选择题格式有误" }
            val title = requireNotNull(row.string("question")) { "选择题缺少题目" }
            val id = row.string("id") ?: "q${i + 1}"
            val options = (row["options"] as? JsonArray).orEmpty().take(8).mapIndexed { j, item ->
                val option = requireNotNull(item as? JsonObject) { "选项格式有误" }
                ForgeInterviewOption(option.string("id") ?: "${id}_${j + 1}", requireNotNull(option.string("label")) { "选项缺少内容" },
                    option.string("detail").orEmpty(), (option["recommended"] as? JsonPrimitive)?.booleanOrNull == true)
            }
            require(options.isNotEmpty() && options.distinctBy { it.id }.size == options.size) { "选择题选项缺失或重复" }
            ForgeInterviewQuestion(id, title, (row["multiSelect"] as? JsonPrimitive)?.booleanOrNull == true, options, allowCustom = true)
        }
        val reply = obj.string("reply") ?: obj.string("readinessHint") ?: questions.firstOrNull()?.question
        require(questions.distinctBy { it.id }.size == questions.size) { "共创题目缺失或重复" }
        require(questions.isNotEmpty() || (ready && reply != null)) { "共创题目缺失或重复" }
        return ForgeInterviewTurnResult(
            reply = requireNotNull(reply) { "共创回复格式有误" },
            questions = questions,
            readyToForge = ready,
            readinessHint = obj.string("readinessHint").orEmpty(),
        )
    }

    private fun JsonObject.string(key: String) =
        (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf(String::isNotEmpty)

    fun parsePersona(raw: String): PersonaForgeResult {
        val obj = requireNotNull(CardForgeParserLogic.findObject(raw) { "displayName" in it }) { "未收到完整人设" }
        fun field(name: String): String {
            val value = obj[name] ?: return ""
            require(value is JsonPrimitive && value.isString) { "人设字段格式有误" }
            return value.content.trim()
        }
        return PersonaForgeResult(field("displayName"), field("tagline"), field("pronouns"), field("personaText"), field("avatarPrompt"))
            .validated()
    }
}
