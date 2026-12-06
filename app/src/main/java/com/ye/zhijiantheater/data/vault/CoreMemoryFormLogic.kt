package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.local.CoreFactCategory

internal data class CoreFactDraft(
    val category: CoreFactCategory,
    val text: String = "",
    val name: String = "",
    val role: String = "",
    val relation: String = "",
    val title: String = "",
    val detail: String = "",
    val actor: String = "",
    val kind: String = "KNOWN",
)

internal sealed interface CoreFormCheck {
    data class Valid(val payload: CoreEventPayload) : CoreFormCheck
    data class Invalid(val reason: String) : CoreFormCheck
}

internal data class CoreDossierProjection(
    val stopPoint: CoreFact? = null,
    val relation: CoreFact? = null,
    val arrangements: List<CoreFact> = emptyList(),
    val cast: List<CoreFact> = emptyList(),
    val echoes: List<CoreFact> = emptyList(),
    val knowledge: List<CoreFact> = emptyList(),
    val manualLocked: Set<String> = emptySet(),
) {
    val isEmpty: Boolean
        get() = stopPoint == null && relation == null && arrangements.isEmpty() &&
            cast.isEmpty() && echoes.isEmpty() && knowledge.isEmpty()
}

internal object CoreMemoryFormLogic {
    const val MAX_TEXT = 120
    const val MAX_NAME = 24
    const val MAX_ROLE = 32
    const val MAX_RELATION = 80
    const val MAX_TITLE = 36
    const val MAX_DETAIL = 120

    fun codePoints(text: String): Int = text.codePointCount(0, text.length)

    fun categoryLabel(category: CoreFactCategory): String = when (category) {
        CoreFactCategory.STOP_POINT -> "当前停点"
        CoreFactCategory.RELATION -> "关系温度"
        CoreFactCategory.ARRANGEMENT -> "约定与待办"
        CoreFactCategory.CAST -> "配角档案"
        CoreFactCategory.ECHO -> "伏笔回响"
        CoreFactCategory.KNOWLEDGE -> "信息差"
    }

    fun draftFrom(category: CoreFactCategory, payload: CoreEventPayload?, defaultActor: String = ""): CoreFactDraft =
        if (payload == null) {
            CoreFactDraft(category = category, actor = defaultActor, kind = "KNOWN")
        } else {
            CoreFactDraft(
                category = category,
                text = payload.text,
                name = payload.name,
                role = payload.role,
                relation = payload.relation,
                title = payload.title,
                detail = payload.detail,
                actor = payload.actor.ifBlank { defaultActor },
                kind = payload.kind.ifBlank { "KNOWN" },
            )
        }

    fun buildPayload(draft: CoreFactDraft): CoreFormCheck {
        fun checkField(label: String, raw: String, required: Boolean, limit: Int): Pair<String, String?> {
            val cleaned = raw.trim()
            if (required && cleaned.isEmpty()) return "" to "请填写$label"
            if (cleaned.isNotEmpty() && !CoreKeys.safe(cleaned)) return "" to "${label}含非法控制字符"
            if (codePoints(cleaned) > limit) return "" to "${label}不能超过 $limit 字"
            return cleaned to null
        }
        val payload = when (draft.category) {
            CoreFactCategory.STOP_POINT, CoreFactCategory.RELATION, CoreFactCategory.ARRANGEMENT -> {
                val label = categoryLabel(draft.category)
                val (text, err) = checkField(label, draft.text, required = true, limit = MAX_TEXT)
                if (err != null) return CoreFormCheck.Invalid(err)
                CoreEventPayload(text = text)
            }
            CoreFactCategory.CAST -> {
                val (name, errName) = checkField("人物姓名", draft.name, required = true, limit = MAX_NAME)
                if (errName != null) return CoreFormCheck.Invalid(errName)
                val (role, errRole) = checkField("身份定位", draft.role, required = false, limit = MAX_ROLE)
                if (errRole != null) return CoreFormCheck.Invalid(errRole)
                val (relation, errRel) = checkField("关系与近况", draft.relation, required = false, limit = MAX_RELATION)
                if (errRel != null) return CoreFormCheck.Invalid(errRel)
                CoreEventPayload(name = name, role = role, relation = relation)
            }
            CoreFactCategory.ECHO -> {
                val (title, errTitle) = checkField("伏笔标题", draft.title, required = true, limit = MAX_TITLE)
                if (errTitle != null) return CoreFormCheck.Invalid(errTitle)
                val (detail, errDetail) = checkField("伏笔详情", draft.detail, required = false, limit = MAX_DETAIL)
                if (errDetail != null) return CoreFormCheck.Invalid(errDetail)
                CoreEventPayload(title = title, detail = detail)
            }
            CoreFactCategory.KNOWLEDGE -> {
                val (actor, errActor) = checkField("对象姓名", draft.actor, required = true, limit = MAX_NAME)
                if (errActor != null) return CoreFormCheck.Invalid(errActor)
                val (text, errText) = checkField("知情内容", draft.text, required = true, limit = MAX_TEXT)
                if (errText != null) return CoreFormCheck.Invalid(errText)
                val kind = if (draft.kind == "BLIND_SPOT") "BLIND_SPOT" else "KNOWN"
                CoreEventPayload(actor = actor, kind = kind, text = text)
            }
        }
        return try {
            CoreFormCheck.Valid(payload.checked(draft.category))
        } catch (invalid: IllegalArgumentException) {
            CoreFormCheck.Invalid("内容格式不符合要求，请检查后重试")
        }
    }

    fun project(snapshot: CoreMemorySnapshot): CoreDossierProjection {
        val active = snapshot.facts.values.filter { !it.removed && it.value != null }
        fun byCat(category: CoreFactCategory) = active
            .filter { it.event.category == category }
            .sortedWith(compareBy<CoreFact> { it.resolved }.thenByDescending { it.event.seq })
        return CoreDossierProjection(
            stopPoint = active.firstOrNull { it.event.category == CoreFactCategory.STOP_POINT },
            relation = active.firstOrNull { it.event.category == CoreFactCategory.RELATION },
            arrangements = byCat(CoreFactCategory.ARRANGEMENT),
            cast = byCat(CoreFactCategory.CAST),
            echoes = byCat(CoreFactCategory.ECHO),
            knowledge = byCat(CoreFactCategory.KNOWLEDGE),
            manualLocked = snapshot.manualLocked,
        )
    }
}
