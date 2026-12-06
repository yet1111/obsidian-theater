package com.ye.zhijiantheater.data.cardforge

import kotlinx.serialization.Serializable

enum class ForgeInterviewRole { ASSISTANT, USER }

@Serializable
data class ForgeInterviewOption(
    val id: String,
    val label: String,
    val detail: String = "",
    val recommended: Boolean = false,
)

@Serializable
data class ForgeInterviewQuestion(
    val id: String,
    val question: String,
    val multiSelect: Boolean = false,
    val options: List<ForgeInterviewOption> = emptyList(),
    val allowCustom: Boolean = true,
)

data class ForgeInterviewAnswer(
    val questionId: String,
    val questionText: String,
    val selectedLabels: List<String> = emptyList(),
    val customText: String = "",
)

data class ForgeInterviewMessage(
    val id: String,
    val role: ForgeInterviewRole,
    val text: String,
    val questions: List<ForgeInterviewQuestion> = emptyList(),
    val readinessHint: String = "",
    val readyToForge: Boolean = false,
)

@Serializable
data class ForgeBriefPatch(
    val premise: String? = null,
    val heroineName: String? = null,
    val playerName: String? = null,
    val playerPersona: String? = null,
    val characterGender: String? = null,
    val settingStage: String? = null,
    val relationshipHook: String? = null,
    val challenge: String? = null,
    val tone: String? = null,
    val extraConstraints: String? = null,
)

data class ForgeInterviewTurnResult(
    val reply: String,
    val briefPatch: ForgeBriefPatch = ForgeBriefPatch(),
    val questions: List<ForgeInterviewQuestion> = emptyList(),
    val readyToForge: Boolean = false,
    val readinessHint: String = "",
)
