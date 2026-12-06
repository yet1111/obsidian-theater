package com.ye.zhijiantheater.ui.screens.reader

import com.ye.zhijiantheater.data.prologue.PrologueChoice
import com.ye.zhijiantheater.data.prologue.PrologueStatus

internal sealed interface PrologueDockMode {
    data object FreeCompose : PrologueDockMode
    data class FreeComposeWithStrip(val completed: Boolean) : PrologueDockMode
    data class StreamingRibbon(val chosenLabel: String?) : PrologueDockMode
    data class CollapsedBar(val prompt: String, val hasUsableModel: Boolean) : PrologueDockMode
    data class ChoiceDeck(
        val nodeId: String,
        val stepLabel: String,
        val choices: List<PrologueChoice>,
        val hasUsableModel: Boolean,
    ) : PrologueDockMode
    data object HandoffCard : PrologueDockMode
}

internal object PrologueDockLogic {
    const val REVEAL_SETTLE_MS = 260L

    fun stepLabel(nodeId: String): String = when (nodeId) {
        "root" -> "第一折 · 择一回应"
        "step2" -> "第二折 · 顺线追问"
        "step3" -> "第三折 · 序章抉择"
        "end" -> "序章落定"
        else -> "序章 · 择一回应"
    }

    fun collapsedPrompt(nodeId: String, choiceCount: Int, completed: Boolean): String = when {
        completed || choiceCount <= 0 -> "序章落定 · 续写这一页"
        nodeId == "root" -> "第一折 · 展开 $choiceCount 个选择"
        nodeId == "step2" -> "第二折 · 展开 $choiceCount 个选择"
        nodeId == "step3" -> "第三折 · 展开 $choiceCount 个选择"
        else -> "展开此刻的选择（$choiceCount）"
    }

    fun resolveMode(
        status: PrologueStatus?,
        isStreaming: Boolean,
        awaitingReveal: Boolean,
        composeFreely: Boolean,
        userCollapsed: Boolean,
        pendingChoiceLabel: String?,
    ): PrologueDockMode {
        if (status == null || status.handedOff) return PrologueDockMode.FreeCompose
        if (status.hasUsableModel && status.completed) return PrologueDockMode.FreeComposeWithStrip(completed = true)
        if (status.hasUsableModel && composeFreely && status.choices.isNotEmpty()) {
            return PrologueDockMode.FreeComposeWithStrip(completed = false)
        }
        if (isStreaming || awaitingReveal) return PrologueDockMode.StreamingRibbon(pendingChoiceLabel)
        val finished = status.completed || status.choices.isEmpty()
        if (userCollapsed) {
            return PrologueDockMode.CollapsedBar(
                prompt = collapsedPrompt(status.currentNodeId, status.choices.size, finished),
                hasUsableModel = status.hasUsableModel,
            )
        }
        return if (!finished) {
            PrologueDockMode.ChoiceDeck(
                nodeId = status.currentNodeId,
                stepLabel = stepLabel(status.currentNodeId),
                choices = status.choices,
                hasUsableModel = status.hasUsableModel,
            )
        } else {
            PrologueDockMode.HandoffCard
        }
    }
}
