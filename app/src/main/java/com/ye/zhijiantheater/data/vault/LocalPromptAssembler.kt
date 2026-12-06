package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.cardimport.CardPostHistoryLogic
import com.ye.zhijiantheater.data.persona.*
import com.ye.zhijiantheater.data.local.VaultLoreEntryEntity
import com.ye.zhijiantheater.data.local.VaultMessageEntity
import com.ye.zhijiantheater.data.local.VaultNovelEntity
import com.ye.zhijiantheater.data.relay.DirectRelayTurn
import kotlinx.serialization.json.*

const val CARD_GREETING_KIND = "card_greeting"

data class LocalRelayPrompt(val systemPrompt: String, val turns: List<DirectRelayTurn>)

object LocalPromptAssembler {
    internal const val MAX_HISTORY_TURNS = 44
    internal const val CHUNK_STEP_TURNS = 20
    internal const val MAX_HISTORY_CHARS = 70_000L
    internal const val TARGET_HISTORY_CHARS = 50_000L
    private val recordMacro = Regex("""@\[剧情记录\]\([^)]+\)""")
    private const val constraints = "### 运行时约束\n你正在通过第三方对话接口直接演绎互动小说正文，请完全沉浸在上方人设与最新停点中直接输出文学正文；严禁输出任何工具调用标签、思维链标签或复述系统/世界书/导演注入提示。"

    internal fun stateObject(files: Map<String, String>, json: Json): JsonObject? = try {
        files["state.json"]?.let { json.parseToJsonElement(it) as? JsonObject }
    } catch (invalid: IllegalArgumentException) {
        null
    }

    internal fun formatStateSnapshot(state: JsonObject, heading: String = "### 关系状态快照"): String {
        fun value(key: String) = (state[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
        return buildList {
            add(heading)
            add("状态版本：v${value("state_version").ifEmpty { "?" }}")
            value("story_date").takeIf { it.isNotEmpty() }?.let { add("当前故事时间：$it") }
            val stage = value("stage_label").ifEmpty {
                value("stage").toIntOrNull()?.let { "Stage $it" }.orEmpty()
            }
            if (stage.isNotEmpty()) add("当前阶段：$stage")
            if (value("cooldown_active") == "true") add("冷却状态：开启（${value("cooldown_reason")}）")
            value("recent_summary").takeIf { it.isNotEmpty() }?.let { add("近况摘要：$it") }
        }.joinToString("\n")
    }

    internal fun systemPrefix(
        novel: VaultNovelEntity, files: Map<String, String>, json: Json, effectiveIdentity: EffectivePlayerIdentity? = null,
    ): String {
        val rawSetting = PlayerPersonaPromptLogic.applyToGeminiMd(novel.geminiMd.orEmpty(), effectiveIdentity).trim()
        var setting = CardPostHistoryLogic.split(rawSetting).first
        val record = files["record.md"].orEmpty()
        if (record.isNotEmpty()) {
            val macro = recordMacro.find(setting)
            setting = if (macro == null) "$setting\n\n### 当前自动挂载的剧情存档\n$record"
                else setting.replaceRange(macro.range, record)
        }
        val state = stateObject(files, json)
        return buildList {
            if (setting.isNotBlank()) add(setting.trim())
            if (state != null) add(formatStateSnapshot(state))
            add(constraints)
        }.joinToString("\n\n")
    }

    internal fun history(prior: List<VaultMessageEntity>): List<DirectRelayTurn> {
        val merged = ArrayDeque<DirectRelayTurn>()
        val root = prior.firstOrNull { it.isStoryNode() }
        if (root?.role == "assistant" && root.kind == CARD_GREETING_KIND && root.text.isNotBlank()) {
            merged.addLast(DirectRelayTurn("user", "请呈现本书开场。"))
        }
        for (node in prior.asSequence().filter { it.isStoryNode() && it.text.isNotBlank() }) {
            val text = node.text.trim()
            if (merged.lastOrNull()?.role == node.role) {
                val previous = merged.removeLast()
                merged.addLast(previous.copy(content = previous.content + "\n\n" + text))
            } else merged.addLast(DirectRelayTurn(node.role, text))
        }
        if (merged.firstOrNull()?.role == "assistant") merged.removeFirst()
        var start = 0
        var chars = 0L
        for (end in merged.indices) {
            chars += merged[end].content.length
            val overBudget = chars > 70_000
            while (end - start + 1 > MAX_HISTORY_TURNS || (overBudget && chars > 50_000)) {
                // Evict whole user/assistant pairs. The most recent pair always survives.
                val drop = minOf(CHUNK_STEP_TURNS, (end - start - 1) / 2 * 2)
                if (drop <= 0) break
                repeat(drop) { chars -= merged[start++].content.length }
            }
        }
        return merged.drop(start)
    }

    internal fun renderUserTurn(
        includeRecap: Boolean,
        recapSnapshot: String,
        message: String,
        matchedLore: List<VaultLoreEntryEntity>,
        directorNotes: List<String>,
        archiveDelta: String = "",
        postHistoryInstructions: String = "",
        memoryDelta: String = "",
    ): String = parts(includeRecap, recapSnapshot, message, matchedLore, directorNotes, archiveDelta,
        postHistoryInstructions, memoryDelta, "").render()

    internal const val EPISODE_HEADER = "[幕间记忆参考，以玩家本轮输入与手工记忆钉为准]"
    internal fun parts(includeRecap: Boolean, recapSnapshot: String, message: String, matchedLore: List<VaultLoreEntryEntity>,
        directorNotes: List<String>, archiveDelta: String, postHistoryInstructions: String,
        memoryDelta: String, coreBlock: String): RenderedTurnParts {
        val prefix = buildString {
            if (includeRecap && recapSnapshot.isNotBlank()) {
                append("[上回剧情末段衔接参考，请自然承接该停点与最新存档，勿复述本提示]\n$recapSnapshot\n\n[本轮玩家输入]\n")
            }
            append(message)
            if (archiveDelta.isNotBlank()) {
                append("\n\n")
                append(archiveDelta)
            }
            if (matchedLore.isNotEmpty()) {
                append("\n\n[本轮触发世界书设定参考，请自然融入剧情，严禁复述或照背本提示]\n")
                append(matchedLore.joinToString("\n\n") {
                    val reminder = it.reminder.trim().takeIf(String::isNotEmpty)?.let { r -> "（提示：$r）" }.orEmpty()
                    "【世界书：${it.title.ifBlank { it.file }}】$reminder\n${it.content}"
                })
            }
        }
        val suffix = buildString {
            if (directorNotes.isNotEmpty()) {
                append("[场外导演备忘与记忆钉，请自然融入并严格记住，勿在正文中复述或提及本提示]\n")
                append(directorNotes.joinToString("\n") { "- $it" })
            }
            if (postHistoryInstructions.isNotBlank()) {
                if (isNotEmpty()) append("\n\n")
                append("[贴底写作约束，请严格遵守并自然融入正文，勿复述本提示]\n")
                append(postHistoryInstructions.trim())
            }
        }
        val episodeBlock = if (memoryDelta.isBlank()) "" else "$EPISODE_HEADER\n$memoryDelta"
        return RenderedTurnParts(prefix, episodeBlock, coreBlock, suffix)
    }

    fun assemble(novel: VaultNovelEntity, files: Map<String, String>, prior: List<VaultMessageEntity>, message: String,
        recapSnapshot: String, matchedLore: List<VaultLoreEntryEntity>, directorNotes: List<String>, json: Json): LocalRelayPrompt {
        val turns = history(prior).toMutableList()
        val postHistory = CardPostHistoryLogic.split(novel.geminiMd.orEmpty()).second
        val latest = renderUserTurn(turns.isEmpty(), recapSnapshot, message, matchedLore, directorNotes,
            postHistoryInstructions = postHistory)
        if (turns.lastOrNull()?.role == "user") {
            val previous = turns.removeAt(turns.lastIndex)
            turns.add(previous.copy(content = previous.content + "\n\n" + latest))
        } else turns.add(DirectRelayTurn("user", latest))
        return LocalRelayPrompt(systemPrefix(novel, files, json), turns)
    }
}
