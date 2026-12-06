package com.ye.zhijiantheater.data.relay

import com.ye.zhijiantheater.data.model.SceneItem
import com.ye.zhijiantheater.data.model.StoryMoment
import com.ye.zhijiantheater.data.model.TheaterMessage

data class DecodedSceneMeta(
    val style: String = "cinematic",
    val framing: String = "duo",
    val aspect: String = "landscape",
    val createdAt: Long = 0L,
    val sessionId: String = "",
)

object SceneMetaCodec {
    fun encode(
        style: String,
        framing: String,
        aspect: String,
        createdAt: Long,
        sessionId: String = "",
    ): String {
        val cleanSession = sessionId.trim().replace("|", "").take(80)
        return "scene|${ScenePromptLogic.normalizeStyle(style)}|${ScenePromptLogic.normalizeFraming(framing)}|" +
            "${ScenePromptLogic.normalizeAspect(aspect)}|${createdAt.coerceAtLeast(0L)}|$cleanSession"
    }

    fun decode(raw: String): DecodedSceneMeta {
        val parts = raw.split('|')
        if (parts.size < 5 || parts[0] != "scene") return DecodedSceneMeta()
        return DecodedSceneMeta(
            style = ScenePromptLogic.normalizeStyle(parts[1]),
            framing = ScenePromptLogic.normalizeFraming(parts[2]),
            aspect = ScenePromptLogic.normalizeAspect(parts[3]),
            createdAt = parts[4].toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
            sessionId = parts.getOrNull(5).orEmpty().trim(),
        )
    }
}

data class SceneReferenceSpec(val role: String, val filename: String)

data class ResolvedSceneTarget(
    val effectiveMsgId: String,
    val targetText: String,
    val prevText: String,
    val prevScene: SceneItem? = null,
    val error: String? = null,
)

object ScenePromptLogic {
    private val styleLabels = mapOf("cinematic" to "电影写实", "illustration" to "温暖插画", "film" to "胶片质感")
    private val framingLabels = mapOf("duo" to "双人同框", "heroine" to "角色特写", "scenery" to "场景空镜")

    fun normalizeStyle(raw: String?): String = when (raw?.trim()?.lowercase()) {
        "anime", "illustration" -> "illustration"
        "soft", "film" -> "film"
        else -> "cinematic"
    }

    fun normalizeFraming(raw: String?): String = when (raw?.trim()?.lowercase()) {
        "solo", "heroine" -> "heroine"
        "ambient", "scenery" -> "scenery"
        else -> "duo"
    }

    fun normalizeAspect(raw: String?): String = when (raw?.trim()?.lowercase()) {
        "portrait" -> "portrait"
        "square" -> "square"
        else -> "landscape"
    }

    fun aspectRatioString(aspect: String): String = when (normalizeAspect(aspect)) {
        "portrait" -> "2:3"
        "square" -> "1:1"
        else -> "3:2"
    }

    fun cleanProseExcerpt(text: String, maxLen: Int = 700): String {
        val clean = text.replace("\r\n", "\n")
            .replace(Regex("(?m)^>\\s*"), "")
            .replace(Regex("\\*\\*([^*\n]+?)\\*\\*"), "$1")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
        return if (clean.length > maxLen) clean.take(maxLen) + "…" else clean
    }

    fun resolveTargetMessage(
        messages: List<TheaterMessage>,
        scenes: List<SceneItem>,
        moment: StoryMoment?,
        requestedMsgId: String = "",
        regenerateOfSceneId: String = "",
    ): ResolvedSceneTarget {
        val explicitRegen = regenerateOfSceneId.trim()
        val explicitMsg = requestedMsgId.trim()
        val prevScene = if (explicitRegen.isNotEmpty()) {
            scenes.find { it.id == explicitRegen } ?: return ResolvedSceneTarget(
                effectiveMsgId = "",
                targetText = "",
                prevText = "",
                error = "原剧照已不存在，无法重画",
            )
        } else null
        var effectiveMsgId = explicitMsg.ifEmpty { prevScene?.msgId.orEmpty() }
        val explicitTarget = explicitMsg.isNotEmpty() || explicitRegen.isNotEmpty()
        var targetText = ""
        var prevText = ""

        if (effectiveMsgId == "__recap__") {
            targetText = moment?.lastTurnRaw?.trim().orEmpty().ifEmpty { moment?.stopPoint?.trim().orEmpty() }
        } else if (effectiveMsgId.isNotEmpty()) {
            val idx = messages.indexOfFirst { it.id == effectiveMsgId }
            if (idx >= 0) {
                targetText = messages[idx].text.trim()
                prevText = previousStoryText(messages, idx - 1)
            }
        }

        if (explicitTarget && targetText.isEmpty()) {
            return ResolvedSceneTarget(
                effectiveMsgId = effectiveMsgId,
                targetText = "",
                prevText = "",
                prevScene = prevScene,
                error = "未找到指定剧情段（可能会话已切换），已取消绘制以避免画错幕",
            )
        }

        if (targetText.isEmpty()) {
            val idx = messages.indexOfLast {
                it.role == "assistant" && !it.isOoc && it.kind != "save" && it.text.isNotBlank()
            }
            if (idx >= 0) {
                effectiveMsgId = messages[idx].id
                targetText = messages[idx].text.trim()
                prevText = previousStoryText(messages, idx - 1)
            }
        }

        if (targetText.isEmpty()) {
            effectiveMsgId = effectiveMsgId.ifEmpty { "__recap__" }
            targetText = moment?.lastTurnRaw?.trim().orEmpty().ifEmpty { moment?.stopPoint?.trim().orEmpty() }
        }
        return ResolvedSceneTarget(effectiveMsgId, targetText, prevText, prevScene)
    }

    private fun previousStoryText(messages: List<TheaterMessage>, startIndex: Int): String {
        for (i in startIndex downTo 0) {
            val m = messages[i]
            if (!m.isOoc && m.kind != "save" && m.text.isNotBlank()) return m.text.trim()
        }
        return ""
    }

    fun buildPrompt(
        heroineName: String,
        playerName: String,
        projectTitle: String,
        moment: StoryMoment?,
        targetText: String,
        prevText: String,
        style: String,
        framing: String,
        aspect: String,
        customNote: String,
        refs: List<SceneReferenceSpec>,
        variation: Boolean,
    ): String {
        val cleanStyle = normalizeStyle(style)
        val cleanFraming = normalizeFraming(framing)
        val cleanAspect = normalizeAspect(aspect)
        val cleanNote = customNote.replace(Regex("\\s+"), " ").trim().take(240)
        val hName = heroineName.trim().ifBlank { "对手角色" }
        val pName = playerName.trim().ifBlank { "玩家" }

        val styleDirective = when (cleanStyle) {
            "illustration" -> "High-aesthetic modern 2D refined semi-painterly visual novel anime film still illustration. " +
                "Clean delicate linework, luminous atmospheric lighting, rich tactile details, strictly 2D illustration, zero 3D render."
            "film" -> "Contemporary realist indie cinema 35mm Kodak Portra film still photography. Subtle organic film grain, " +
                "soft natural window/ambient lighting, authentic lived-in textures, shallow depth of field, zero AI plastic gloss."
            else -> "High-aesthetic contemporary East Asian realist cinema film still. Authentic lived-in everyday atmosphere, " +
                "crisp natural lighting, delicate skin & fabric textures, unposed candid emotional framing, zero glossy cliche."
        }
        val framingDirective = when (cleanFraming) {
            "scenery" -> "Pure atmospheric environmental empty-scene still (NO people or faces in frame). " +
                "Focus entirely on the lived-in room, street, lighting, and tangible objects mentioned in the story excerpt."
            "heroine" -> "Strictly SOLO single-person candid portrait focusing ONLY on $hName. $hName is the ONLY person visible " +
                "in the entire frame from a natural observer POV. EXCLUDE $pName and every other person completely — " +
                "NO second person, NO shoulder/arm/hand/back/silhouette of anyone else."
            else -> "Natural candid two-person cinematic scene featuring BOTH $hName and $pName together in frame, " +
                "with authentic physical proximity and body language faithfully matching the story moment."
        }
        val aspectDirective = when (cleanAspect) {
            "portrait" -> "Vertical 2:3 portrait composition tailored for mobile fullscreen viewing."
            "square" -> "Balanced 1:1 square editorial composition."
            else -> "Widescreen 3:2 cinematic still composition."
        }
        val refDirective = if (refs.isNotEmpty()) {
            refs.mapIndexed { idx, ref ->
                if (ref.role == "heroine") {
                    "Reference image ${idx + 1} is $hName (lead character): strictly preserve $hName's EXACT facial features, " +
                        "eye shape, hairstyle, hair color, gender presentation, and temperament."
                } else {
                    "Reference image ${idx + 1} is $pName (player character): strictly preserve $pName's EXACT facial features, " +
                        "hairstyle, build, gender presentation, and temperament."
                }
            }.joinToString(" ") + " Adapt clothing, lighting, pose, and camera angle naturally to the scene below."
        } else ""

        val contextLines = buildList {
            if (projectTitle.isNotBlank()) add("Story: ${projectTitle.trim()}")
            if (!moment?.storyDate.isNullOrBlank()) add("Time/Date: ${moment?.storyDate?.trim()}")
            if (!moment?.stopPoint.isNullOrBlank()) {
                add("Setting/Stop point: ${cleanProseExcerpt(moment?.stopPoint.orEmpty(), 220)}")
            }
            if (prevText.isNotBlank()) add("Preceding beat: ${cleanProseExcerpt(prevText, 240)}")
        }
        val mainExcerpt = cleanProseExcerpt(
            targetText.ifBlank { moment?.lastTurnRaw.orEmpty() }.ifBlank { moment?.stopPoint.orEmpty() },
            720,
        )
        val parts = buildList {
            add(styleDirective)
            add(framingDirective)
            add(aspectDirective)
            if (refDirective.isNotBlank()) add(refDirective)
            if (contextLines.isNotEmpty()) add("Scene context:\n${contextLines.joinToString("\n")}")
            if (mainExcerpt.isNotBlank()) add("Key story moment to visualize faithfully:\n$mainExcerpt")
            if (cleanNote.isNotBlank()) add("User's explicit visual direction (HIGHEST PRIORITY): $cleanNote")
            if (variation) {
                add("Create a fresh, distinct alternative camera angle, subtle lighting variation, and natural candid pose.")
            }
            if (cleanFraming == "heroine") {
                add("Strict solo-frame rule: EXACTLY ONE PERSON in the entire image ($hName alone); ZERO other people.")
            } else if (cleanFraming == "scenery") {
                add("Strict empty-scene rule: ZERO people, ZERO faces, ZERO hands, and ZERO silhouettes anywhere in the frame.")
            }
            add("Strict constraints: NO text, NO subtitles, NO speech bubbles, NO watermarks, NO UI elements, NO distorted hands.")
        }
        return parts.joinToString("\n\n")
    }

    fun buildCaption(targetText: String, customNote: String, framing: String, style: String): String {
        val note = customNote.trim().replace(Regex("[*_`]+"), "")
        if (note.isNotEmpty()) return if (note.length > 36) note.take(35) + "…" else note
        val excerpt = cleanProseExcerpt(targetText, 80)
            .replace(Regex("[*_`>#]+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (excerpt.isNotEmpty()) return if (excerpt.length > 36) excerpt.take(35) + "…" else excerpt
        return "${framingLabels[normalizeFraming(framing)] ?: "剧照"} · ${styleLabels[normalizeStyle(style)].orEmpty()}"
    }
}
