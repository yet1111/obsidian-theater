package com.ye.zhijiantheater.data.cardforge

import com.ye.zhijiantheater.data.cardimport.CardImportWarning
import com.ye.zhijiantheater.data.relay.DirectRelayFailureCategory
import kotlinx.serialization.Serializable
import java.io.IOException

enum class ForgeChallengeLevel(val label: String, val summary: String) {
    GENTLE("温润好上手", "分寸自然，容易破冰建立默契"),
    SLOW_BURN("慢热拉扯", "有真实边界与节奏，对频才渐进软化"),
    HIGH_GUARD("高冷硬骨头", "强主体性与多重防线，踩雷必撞铁板"),
}

enum class ForgeNarrativeTone(val label: String) {
    REALISM("现代现实"),
    CITY_SLICE("都市烟火"),
    NOIR_MYSTERY("悬疑微暗"),
    ANCIENT_POETIC("古风雅致"),
    LIGHT_FANTASY("轻奇幻"),
}

enum class ForgeLoreDensity(val label: String, val targetCount: Int) {
    COMPACT("精简 · 3 条", 3),
    RICH("充实 · 5 条", 5),
    CUSTOM("自定义", 8),
}

enum class ForgeImageStyle(val wire: String, val label: String) {
    CINEMATIC("cinematic", "电影写实"),
    ILLUSTRATION("illustration", "温暖插画"),
    FILM("film", "胶片质感"),
}

enum class ForgeCharacterGender(val label: String) {
    UNSPECIFIED("按灵感自动"),
    FEMALE("女性"),
    MALE("男性"),
}

data class ForgeBrief(
    val premise: String = "",
    val heroineName: String = "",
    val playerName: String = "我",
    val playerPersona: String = "",
    val characterGender: ForgeCharacterGender = ForgeCharacterGender.UNSPECIFIED,
    val settingStage: String = "",
    val relationshipHook: String = "",
    val challenge: ForgeChallengeLevel = ForgeChallengeLevel.SLOW_BURN,
    val tone: ForgeNarrativeTone = ForgeNarrativeTone.REALISM,
    val loreDensity: ForgeLoreDensity = ForgeLoreDensity.COMPACT,
    val customLoreCount: Int = 8,
    val generateAlternateGreeting: Boolean = true,
    val extraConstraints: String = "",
    val boundPersonaId: String? = null,
) {
    fun detachIfEdited(previous: ForgeBrief): ForgeBrief {
        val edited = playerName != previous.playerName || playerPersona != previous.playerPersona
        return if (edited && boundPersonaId == previous.boundPersonaId) copy(boundPersonaId = null) else this
    }
    val effectiveLoreCount: Int
        get() = when (loreDensity) {
            ForgeLoreDensity.CUSTOM -> customLoreCount.coerceIn(MIN_CUSTOM_LORE_COUNT, MAX_CUSTOM_LORE_COUNT)
            else -> loreDensity.targetCount
        }

    val loreDensitySummary: String
        get() = when (loreDensity) {
            ForgeLoreDensity.CUSTOM -> if (effectiveLoreCount == 0) "不生成世界书" else "自定义 · $effectiveLoreCount 条"
            else -> loreDensity.label
        }

    companion object {
        const val MIN_CUSTOM_LORE_COUNT = 0
        const val MAX_CUSTOM_LORE_COUNT = 20
    }
}

@Serializable
data class ForgeOutline(
    val bookTitle: String,
    val heroineName: String,
    val playerName: String,
    val tagline: String,
    val settingSummary: String,
    val personaCore: String,
    val challengeDesign: String,
    val openingHook: String,
    val tags: List<String>,
    val playerPersonaSummary: String = "",
)

@Serializable
data class ForgeLoreDraft(
    val id: String,
    val title: String,
    val category: String,
    val keywords: List<String>,
    val content: String,
    val priority: Int = 10,
    val minStage: Int = 0,
    val maxStage: Int = 99,
    val enabled: Boolean = true,
)

data class ForgeCardDraft(
    val draftId: String,
    val bookTitle: String,
    val heroineName: String,
    val playerName: String,
    val tagline: String,
    val tags: List<String>,
    val geminiMd: String,
    val firstGreeting: String,
    val alternateGreetings: List<String>,
    val loreEntries: List<ForgeLoreDraft>,
    val coverImagePrompt: String,
    val avatarImagePrompt: String,
    val warnings: List<CardImportWarning> = emptyList(),
    val playerPersona: String = "",
)

data class ForgePreset(
    val title: String,
    val premise: String,
    val challenge: ForgeChallengeLevel,
    val tone: ForgeNarrativeTone,
    val gender: ForgeCharacterGender = ForgeCharacterGender.UNSPECIFIED,
)

data class ForgePlayerPreset(
    val label: String,
    val persona: String,
)

data class ForgePromptPair(val systemPrompt: String, val userPrompt: String)

class CardForgeException(
    val category: DirectRelayFailureCategory,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)
