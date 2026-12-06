package com.ye.zhijiantheater.ui

import com.ye.zhijiantheater.data.cardforge.CardForgeInterviewLogic
import com.ye.zhijiantheater.data.cardforge.CardForgeParserLogic
import com.ye.zhijiantheater.data.cardforge.ForgeBrief
import com.ye.zhijiantheater.data.cardforge.ForgeCardDraft
import com.ye.zhijiantheater.data.cardforge.ForgeImageStyle
import com.ye.zhijiantheater.data.cardforge.ForgeInterviewMessage
import com.ye.zhijiantheater.data.cardforge.ForgeInterviewRole
import com.ye.zhijiantheater.data.cardforge.ForgeInterviewTurnResult
import com.ye.zhijiantheater.data.cardforge.ForgeOutline
import com.ye.zhijiantheater.data.cardforge.ForgePlayerPreset
import com.ye.zhijiantheater.data.cardforge.ForgePreset
import com.ye.zhijiantheater.data.cardimport.CardImageRole
import com.ye.zhijiantheater.data.cardimport.ImportedCardAsset
import com.ye.zhijiantheater.data.model.ModelOption
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.ui.screens.home.HomeShelfLogic
import java.io.File

enum class CardForgeStep(val label: String) {
    BRIEF("构思"),
    OUTLINE("大纲"),
    PREVIEW("装帧"),
}

enum class CardForgeBusyTask(val label: String, val cancellable: Boolean = true) {
    INTERVIEW("导演正在构思追问…"),
    OUTLINE("正在构思大纲…"),
    CARD("正在铸造人设卡…"),
    COVER("正在绘制封面…"),
    AVATAR("正在绘制头像…"),
    IMPORT_IMAGE("正在处理图片…"),
    COMMIT("正在装帧入架…", cancellable = false),
}

data class CardForgeUiState(
    val step: CardForgeStep = CardForgeStep.BRIEF,
    val brief: ForgeBrief = ForgeBrief(),
    val interviewMessages: List<ForgeInterviewMessage> = emptyList(),
    val interviewReady: Boolean = false,
    val pendingInterviewInput: String? = null,
    val outline: ForgeOutline? = null,
    val outlineRevision: Long = 0L,
    val draft: ForgeCardDraft? = null,
    val assets: Map<CardImageRole, ImportedCardAsset> = emptyMap(),
    val selectedGreetingIndex: Int = 0,
    val imageStyle: ForgeImageStyle = ForgeImageStyle.CINEMATIC,
    val syncAvatarFromCover: Boolean = true,
    val overrideModelId: String? = null,
    val busyTask: CardForgeBusyTask? = null,
    val errorMessage: String? = null,
    val detailsExpanded: Boolean = false,
    val sessionStagingDir: File? = null,
) {
    val isBusy: Boolean get() = busyTask != null
}

object CardForgeLogic {
    private val tagSplitRegex = Regex("[,，、;；\\n]+")

    fun availableModels(relays: List<RelayProfile>): List<ModelOption> =
        HomeShelfLogic.models(relays, emptyList())

    fun resolveActiveModel(
        overrideModelId: String?,
        selectedModel: String,
        relays: List<RelayProfile>,
    ): ModelOption? {
        val options = availableModels(relays)
        if (options.isEmpty()) return null
        val override = overrideModelId?.trim().orEmpty()
        if (override.isNotEmpty()) {
            options.firstOrNull { it.id == override }?.let { return it }
        }
        val preferred = standaloneModel(selectedModel, relays)
        if (preferred != null) {
            options.firstOrNull { it.id == preferred }?.let { return it }
        }
        return options.firstOrNull()
    }

    fun formatModelBadge(option: ModelOption?): String {
        if (option == null) return "未配置模型"
        val raw = option.label.substringAfter("·", option.label).trim()
        return raw.ifBlank { option.label }
    }

    fun formatModelStationAndName(option: ModelOption?): Pair<String, String> {
        if (option == null) return "" to "尚未配置可用模型"
        val station = option.label.substringBefore("·", "").trim()
        val model = option.label.substringAfter("·", option.label).trim().ifBlank { option.label }
        return station to model
    }

    fun filterRelaysByQuery(relays: List<RelayProfile>, query: String): List<RelayProfile> {
        val term = query.trim()
        val enabled = relays.filter { it.enabled }
        if (term.isEmpty()) return enabled
        return enabled.mapNotNull { profile ->
            val stationHit = profile.name.contains(term, ignoreCase = true)
            val allModels = (listOf(profile.defaultModel) + profile.models)
                .map(String::trim)
                .filter(String::isNotEmpty)
                .distinct()
            val matched = if (stationHit) allModels else allModels.filter { it.contains(term, ignoreCase = true) }
            if (matched.isEmpty()) null else profile.copy(defaultModel = matched.first(), models = matched)
        }
    }

    fun briefPills(brief: ForgeBrief): List<String> = buildList {
        brief.heroineName.trim().takeIf(String::isNotEmpty)?.let { add("主角：$it") }
        brief.playerName.trim().takeIf { it.isNotEmpty() && it != "我" }?.let { add("称呼：$it") }
        brief.playerPersona.trim().takeIf(String::isNotEmpty)?.let { add("我：${it.take(16)}") }
        brief.settingStage.trim().takeIf(String::isNotEmpty)?.let { add("舞台：${it.take(16)}") }
        add(brief.challenge.label)
        add(brief.tone.label)
        val loreTag = if (brief.effectiveLoreCount == 0) "不生成世界书" else "${brief.effectiveLoreCount} 条世界书"
        add(loreTag)
    }

    fun mergeInterviewTurn(
        cur: CardForgeUiState,
        userInput: String,
        result: ForgeInterviewTurnResult,
        turnSeq: Long,
    ): CardForgeUiState {
        val userMsg = ForgeInterviewMessage(
            id = "u_$turnSeq",
            role = ForgeInterviewRole.USER,
            text = userInput,
        )
        val assistantMsg = ForgeInterviewMessage(
            id = "a_$turnSeq",
            role = ForgeInterviewRole.ASSISTANT,
            text = result.reply,
            questions = result.questions,
            readinessHint = result.readinessHint,
            readyToForge = result.readyToForge,
        )
        val nextBrief = CardForgeInterviewLogic.applyBriefPatch(cur.brief, result.briefPatch, fallbackUserMessage = userInput)
        return cur.copy(
            brief = nextBrief,
            interviewMessages = cur.interviewMessages + userMsg + assistantMsg,
            interviewReady = cur.interviewReady || result.readyToForge,
            pendingInterviewInput = null,
            busyTask = null,
            errorMessage = null,
        )
    }

    fun applyPreset(brief: ForgeBrief, preset: ForgePreset): ForgeBrief = brief.copy(
        premise = preset.premise,
        heroineName = "",
        characterGender = preset.gender,
        settingStage = "",
        relationshipHook = "",
        challenge = preset.challenge,
        tone = preset.tone,
    )

    fun applyPlayerPreset(brief: ForgeBrief, preset: ForgePlayerPreset): ForgeBrief =
        brief.copy(playerPersona = preset.persona)

    fun briefSummary(brief: ForgeBrief): String {
        val loreTag = if (brief.effectiveLoreCount == 0) "不生成世界书" else "${brief.effectiveLoreCount} 条世界书"
        return "${brief.characterGender.label} · ${brief.challenge.label} · ${brief.tone.label} · $loreTag"
    }

    fun availableGreetings(draft: ForgeCardDraft?): List<String> {
        if (draft == null) return emptyList()
        return listOf(draft.firstGreeting) + draft.alternateGreetings
    }

    fun playerIdentityValidationError(draft: ForgeCardDraft?): String? {
        if (draft == null) return null
        return CardForgeParserLogic.validatePlayerIdentityError(draft.playerName, draft.playerPersona)
    }

    fun draftCommitValidationError(draft: ForgeCardDraft?): String? {
        if (draft == null) return null
        return playerIdentityValidationError(draft) ?: CardForgeParserLogic.validateGreetingRenderError(draft)
    }

    fun renderGreetingPreview(raw: String, draft: ForgeCardDraft): String {
        if (playerIdentityValidationError(draft) != null) return raw.take(4096)
        return CardForgeParserLogic.renderPlaceholders(
            text = raw,
            charName = draft.heroineName,
            playerName = draft.playerName,
            playerPersona = draft.playerPersona,
            maxOutputBytes = CardForgeParserLogic.PREVIEW_RENDER_MAX_BYTES,
        )
    }

    fun clampGreetingIndex(draft: ForgeCardDraft?, index: Int): Int {
        val greetings = availableGreetings(draft)
        if (greetings.isEmpty()) return 0
        return index.coerceIn(0, greetings.lastIndex)
    }

    fun hasInterviewProgress(messages: List<ForgeInterviewMessage>): Boolean =
        messages.any { it.role == ForgeInterviewRole.USER && it.text.isNotBlank() }

    fun canGenerateFromBrief(
        brief: ForgeBrief,
        activeModel: ModelOption?,
        busy: Boolean,
        interviewMessages: List<ForgeInterviewMessage> = emptyList(),
    ): Boolean = !busy && activeModel != null && (brief.premise.isNotBlank() || hasInterviewProgress(interviewMessages))

    fun updateGreetingText(draft: ForgeCardDraft, index: Int, text: String): ForgeCardDraft {
        if (index <= 0) return draft.copy(firstGreeting = text)
        val altIndex = index - 1
        if (altIndex !in draft.alternateGreetings.indices) return draft
        val updated = draft.alternateGreetings.toMutableList()
        updated[altIndex] = text
        return draft.copy(alternateGreetings = updated)
    }

    fun updateLoreEntry(
        draft: ForgeCardDraft,
        updated: com.ye.zhijiantheater.data.cardforge.ForgeLoreDraft,
    ): ForgeCardDraft {
        val entries = draft.loreEntries.map { entry ->
            if (entry.id != updated.id) {
                entry
            } else {
                updated.copy(keywords = updated.keywords.ifEmpty { entry.keywords })
            }
        }
        return draft.copy(loreEntries = entries)
    }

    fun resolvePickedImageTarget(
        roleName: String?,
        expectedDraftId: String?,
        currentDraftId: String?,
    ): CardImageRole? {
        if (roleName.isNullOrBlank()) return null
        if (expectedDraftId.isNullOrBlank() || expectedDraftId != currentDraftId) return null
        return CardImageRole.entries.firstOrNull { it.name == roleName }
    }

    fun parseTagsInput(raw: String): List<String> = raw
        .split(tagSplitRegex)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(8)

    fun parseKeywordsInput(raw: String): List<String> = raw
        .split(tagSplitRegex)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(12)

    fun shouldConfirmReset(state: CardForgeUiState): Boolean =
        state.outline != null || state.draft != null || state.assets.isNotEmpty() ||
            state.brief.premise.isNotBlank() || state.interviewMessages.isNotEmpty()

    fun unlockedSteps(state: CardForgeUiState): Set<CardForgeStep> = buildSet {
        add(CardForgeStep.BRIEF)
        if (state.outline != null) add(CardForgeStep.OUTLINE)
        if (state.draft != null) add(CardForgeStep.PREVIEW)
    }

    fun canCommit(state: CardForgeUiState): Boolean {
        val draft = state.draft ?: return false
        return !state.isBusy &&
            draft.heroineName.isNotBlank() &&
            draft.geminiMd.isNotBlank() &&
            draftCommitValidationError(draft) == null
    }
}
