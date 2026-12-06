package com.ye.zhijiantheater.data.persona

import com.ye.zhijiantheater.data.local.VaultPlayerPersonaEntity

enum class BookPersonaBindingMode(val wire: String) {
    FOLLOW_DEFAULT("follow_default"), SPECIFIC("specific"), BOOK_NATIVE("book_native");

    companion object {
        fun fromWire(value: String?) = entries.find { it.wire == value } ?: FOLLOW_DEFAULT
    }
}

enum class EffectivePersonaSource { GLOBAL_DEFAULT, BOOK_SPECIFIC, BOOK_NATIVE }

data class EffectivePlayerIdentity(
    val source: EffectivePersonaSource,
    val personaId: String?,
    val bindingMode: BookPersonaBindingMode,
    val playerName: String,
    val pronouns: String,
    val personaText: String,
    val avatarSha256: String,
    val avatarUrl: String,
    val avatarFileParam: String,
    val contentFingerprint: String,
)

data class PersonaForgeResult(
    val displayName: String = "",
    val tagline: String = "",
    val pronouns: String = "",
    val personaText: String = "",
    val avatarPrompt: String = "",
) {
    fun validated(): PersonaForgeResult {
        require(displayName.isNotBlank()) { "请填写玩家称呼" }
        fun limit(label: String, value: String, bytes: Int) {
            require(value.toByteArray().size <= bytes) { "${label}最多 $bytes 字节" }
        }
        limit("称呼", displayName, 128)
        limit("简介", tagline, 180)
        limit("人称", pronouns, 48)
        limit("人设", personaText, 3072)
        limit("头像描述", avatarPrompt, 1200)
        return this
    }
}

fun VaultPlayerPersonaEntity.draft() = PersonaForgeResult(displayName, tagline, pronouns, personaText, avatarPrompt)

data class PersonaForgePreset(val title: String, val brief: String) {
    companion object {
        val presets = listOf(
            PersonaForgePreset("夜班电台主持", "我主持深夜点歌节目，能记住来电者的声音，却总忘记问名字。"),
            PersonaForgePreset("社区修理师", "我喜欢拆开旧机器寻找故障，也习惯先问主人希望保留什么。"),
            PersonaForgePreset("流动厨师", "我带着一锅家乡汤四处做饭，遇到陌生人会先交换一道食谱。"),
            PersonaForgePreset("野外测绘员", "我独自勘测山路，随身的地图上还标着只有我能读懂的回忆。"),
            PersonaForgePreset("剧团替身", "我能记住每个角色的动作，第一次有机会以自己的名字登台。"),
            PersonaForgePreset("古籍修复学徒", "我修书时耐心极好，遇到不公却比谁都先开口。"),
        )
    }
}
