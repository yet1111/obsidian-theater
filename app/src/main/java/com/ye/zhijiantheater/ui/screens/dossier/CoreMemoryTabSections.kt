package com.ye.zhijiantheater.ui.screens.dossier

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.local.CoreFactCategory
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.data.vault.CoreDossierProjection
import com.ye.zhijiantheater.data.vault.CoreDossierState
import com.ye.zhijiantheater.data.vault.CoreDossierView
import com.ye.zhijiantheater.data.vault.CoreFact
import com.ye.zhijiantheater.data.vault.CoreFactDraft
import com.ye.zhijiantheater.ui.designsystem.glass.GroupedInsetDivider
import com.ye.zhijiantheater.ui.designsystem.glass.GroupedInsetSection
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.screens.sheets.DossierPlayerMaskCard
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

internal data class CoreTabActionHandlers(
    val onAdd: (CoreFactCategory, CoreFactDraft?) -> Unit,
    val onEdit: (CoreFact) -> Unit,
    val onToggleResolve: (CoreFact) -> Unit,
)

@Composable
internal fun CoreNowTabSection(
    theater: TheaterResponse,
    view: CoreDossierView,
    projection: CoreDossierProjection,
    healthLine: String,
    seal: () -> Unit,
    actions: CoreTabActionHandlers,
) {
    val baseline = view.state is CoreDossierState.BaselineFallback
    val moment = theater.moment
    val stopBody = if (baseline) moment?.stopPoint.orEmpty() else projection.stopPoint?.value?.text.orEmpty()
    val relationBody = if (baseline) moment?.relationSummary.orEmpty() else projection.relation?.value?.text.orEmpty()
    val canEdit = view.canEdit

    GroupedInsetSection(
        header = "此刻状态",
        footer = if (baseline && canEdit) "轻点任意一条即可编辑。" else null,
    ) {
        CoreSingletonRow(
            label = "当前停点",
            body = stopBody.ifBlank { "等待新一幕展开" },
            placeholder = stopBody.isBlank(),
            locked = projection.stopPoint?.event?.factKey in projection.manualLocked,
            canEdit = canEdit,
            onClick = {
                val fact = projection.stopPoint
                if (fact != null) actions.onEdit(fact)
                else actions.onAdd(CoreFactCategory.STOP_POINT, CoreFactDraft(CoreFactCategory.STOP_POINT, text = stopBody))
            },
        )
        GroupedInsetDivider(startInset = 16.dp)
        CoreSingletonRow(
            label = "关系温度",
            body = relationBody.ifBlank { "尚未记录双方关系温度" },
            placeholder = relationBody.isBlank(),
            locked = projection.relation?.event?.factKey in projection.manualLocked,
            canEdit = canEdit,
            onClick = {
                val fact = projection.relation
                if (fact != null) actions.onEdit(fact)
                else actions.onAdd(CoreFactCategory.RELATION, CoreFactDraft(CoreFactCategory.RELATION, text = relationBody))
            },
        )
    }

    CoreSectionHeaderRow(
        title = "约定与待办",
        canAdd = canEdit,
        addLabel = "新增",
        onAdd = { actions.onAdd(CoreFactCategory.ARRANGEMENT, null) },
    )
    GroupedInsetSection {
        val baselineTodos = if (baseline) moment?.arrangements?.ifEmpty { moment.pending }.orEmpty() else emptyList()
        when {
            !baseline && projection.arrangements.isNotEmpty() -> {
                projection.arrangements.forEachIndexed { index, fact ->
                    if (index > 0) GroupedInsetDivider(startInset = 52.dp)
                    CoreCheckableRow(
                        title = fact.value?.text.orEmpty(),
                        subtitle = null,
                        resolved = fact.resolved,
                        locked = fact.event.factKey in projection.manualLocked,
                        canEdit = canEdit,
                        onToggle = { actions.onToggleResolve(fact) },
                        onEdit = { actions.onEdit(fact) },
                    )
                }
            }
            baseline && baselineTodos.isNotEmpty() -> {
                baselineTodos.forEachIndexed { index, item ->
                    if (index > 0) GroupedInsetDivider(startInset = 16.dp)
                    CoreBaselineRow(title = item, canEdit = canEdit) {
                        actions.onAdd(CoreFactCategory.ARRANGEMENT, CoreFactDraft(CoreFactCategory.ARRANGEMENT, text = item))
                    }
                }
            }
            else -> CoreEmptyRow(if (baseline) "暂无初始约定，可随时点右上角新增" else "暂无进行中的约定与待办")
        }
    }

    if (view.staleManualItems.isNotEmpty()) {
        StaleManualSection(view)
    }

    val p = LocalTheaterPalette.current
    GroupedInsetSection(header = "本局进度") {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp)) {
            Text(
                text = healthLine,
                color = p.inkSecondary,
                fontSize = 13.5.sp,
                fontStyle = FontStyle.Normal,
            )
        }
        GroupedInsetDivider(startInset = 16.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressScale(onClick = seal, pressedScale = 0.985f)
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "封卷归档本局",
                color = p.accent,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                fontStyle = FontStyle.Normal,
                modifier = Modifier.weight(1f),
            )
            Icon(Icons.Rounded.ChevronRight, null, tint = p.muted.copy(alpha = 0.55f), modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
internal fun CoreCastTabSection(
    theater: TheaterResponse,
    view: CoreDossierView,
    projection: CoreDossierProjection,
    onSwitchPersona: (() -> Unit)?,
    actions: CoreTabActionHandlers,
) {
    val baseline = view.state is CoreDossierState.BaselineFallback
    val canEdit = view.canEdit
    GroupedInsetSection(header = "主要人物") {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp)) {
            Text(
                text = theater.heroineName.ifBlank { theater.project.name },
                color = LocalTheaterPalette.current.ink,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                fontStyle = FontStyle.Normal,
            )
            Text(
                text = "主角",
                color = LocalTheaterPalette.current.muted,
                fontSize = 12.sp,
                fontStyle = FontStyle.Normal,
            )
        }
        if (onSwitchPersona != null) {
            GroupedInsetDivider(startInset = 16.dp)
            DossierPlayerMaskCard(
                playerName = theater.playerName.ifBlank { "我" },
                avatarUrl = theater.playerAvatarUrl,
                onSwitch = onSwitchPersona,
            )
        }
    }
    CoreSectionHeaderRow(
        title = "已入场人物",
        canAdd = canEdit,
        addLabel = "添加人物",
        onAdd = { actions.onAdd(CoreFactCategory.CAST, null) },
    )
    GroupedInsetSection {
        val baselineCast = if (baseline) theater.moment?.cast.orEmpty() else emptyList()
        when {
            !baseline && projection.cast.isNotEmpty() -> {
                projection.cast.forEachIndexed { index, fact ->
                    if (index > 0) GroupedInsetDivider(startInset = 16.dp)
                    val v = fact.value
                    CoreCastRow(
                        name = v?.name.orEmpty(),
                        role = v?.role.orEmpty(),
                        relation = v?.relation.orEmpty(),
                        locked = fact.event.factKey in projection.manualLocked,
                        canEdit = canEdit,
                        onClick = { actions.onEdit(fact) },
                    )
                }
            }
            baseline && baselineCast.isNotEmpty() -> {
                baselineCast.forEachIndexed { index, c ->
                    if (index > 0) GroupedInsetDivider(startInset = 16.dp)
                    CoreCastRow(
                        name = c.name,
                        role = c.role,
                        relation = c.relation,
                        locked = false,
                        canEdit = canEdit,
                        onClick = {
                            actions.onAdd(
                                CoreFactCategory.CAST,
                                CoreFactDraft(CoreFactCategory.CAST, name = c.name, role = c.role, relation = c.relation),
                            )
                        },
                    )
                }
            }
            else -> CoreEmptyRow("暂未收录配角档案，人物出场后会自动归档或点右上角手动添加")
        }
    }
}

@Composable
internal fun CoreCluesTabSection(
    theater: TheaterResponse,
    view: CoreDossierView,
    projection: CoreDossierProjection,
    actions: CoreTabActionHandlers,
) {
    val baseline = view.state is CoreDossierState.BaselineFallback
    val canEdit = view.canEdit
    val heroine = theater.heroineName.ifBlank { theater.project.name }

    CoreSectionHeaderRow(
        title = "伏笔回响",
        canAdd = canEdit,
        addLabel = "记录伏笔",
        onAdd = { actions.onAdd(CoreFactCategory.ECHO, null) },
    )
    GroupedInsetSection {
        val baselineEchoes = if (baseline) theater.moment?.echoes.orEmpty() else emptyList()
        when {
            !baseline && projection.echoes.isNotEmpty() -> {
                projection.echoes.forEachIndexed { index, fact ->
                    if (index > 0) GroupedInsetDivider(startInset = 52.dp)
                    val v = fact.value
                    CoreCheckableRow(
                        title = v?.title.orEmpty(),
                        subtitle = v?.detail?.takeIf { it.isNotBlank() },
                        resolved = fact.resolved,
                        locked = fact.event.factKey in projection.manualLocked,
                        canEdit = canEdit,
                        onToggle = { actions.onToggleResolve(fact) },
                        onEdit = { actions.onEdit(fact) },
                    )
                }
            }
            baseline && baselineEchoes.isNotEmpty() -> {
                baselineEchoes.forEachIndexed { index, e ->
                    if (index > 0) GroupedInsetDivider(startInset = 16.dp)
                    val body = e.detail.ifBlank { e.promptHint }
                    CoreBaselineRow(
                        title = if (e.resolved) "✓ ${e.title}" else e.title,
                        subtitle = body.takeIf { it.isNotBlank() },
                        canEdit = canEdit,
                    ) {
                        actions.onAdd(CoreFactCategory.ECHO, CoreFactDraft(CoreFactCategory.ECHO, title = e.title, detail = body))
                    }
                }
            }
            else -> CoreEmptyRow("暂无伏笔回响，关键悬念会自动记录或点右上角添加")
        }
    }

    CoreSectionHeaderRow(
        title = "信息差视界",
        canAdd = canEdit,
        addLabel = "添加信息差",
        onAdd = { actions.onAdd(CoreFactCategory.KNOWLEDGE, CoreFactDraft(CoreFactCategory.KNOWLEDGE, actor = heroine)) },
    )
    GroupedInsetSection {
        val baselineKnow = if (baseline) theater.moment?.knowledge else null
        when {
            !baseline && projection.knowledge.isNotEmpty() -> {
                projection.knowledge.forEachIndexed { index, fact ->
                    if (index > 0) GroupedInsetDivider(startInset = 16.dp)
                    val v = fact.value
                    CoreKnowledgeRow(
                        actor = v?.actor.orEmpty(),
                        blindSpot = v?.kind == "BLIND_SPOT",
                        text = v?.text.orEmpty(),
                        locked = fact.event.factKey in projection.manualLocked,
                        canEdit = canEdit,
                        onClick = { actions.onEdit(fact) },
                    )
                }
            }
            baseline && baselineKnow != null -> {
                val rows = buildList {
                    val hName = baselineKnow.heroineName.ifBlank { heroine }
                    baselineKnow.heroineKnown.forEach { add(Triple(hName, false, it)) }
                    baselineKnow.heroineBlindSpots.forEach { add(Triple(hName, true, it)) }
                    baselineKnow.actors.forEach { a ->
                        a.knownSummary.forEach { add(Triple(a.name, false, it)) }
                        a.blindSpots.forEach { add(Triple(a.name, true, it)) }
                    }
                }
                if (rows.isEmpty()) {
                    CoreEmptyRow("暂未记录角色信息差")
                } else {
                    rows.forEachIndexed { index, (actor, blind, text) ->
                        if (index > 0) GroupedInsetDivider(startInset = 16.dp)
                        CoreKnowledgeRow(
                            actor = actor,
                            blindSpot = blind,
                            text = text,
                            locked = false,
                            canEdit = canEdit,
                            onClick = {
                                val kind = if (blind) "BLIND_SPOT" else "KNOWN"
                                actions.onAdd(
                                    CoreFactCategory.KNOWLEDGE,
                                    CoreFactDraft(CoreFactCategory.KNOWLEDGE, actor = actor, kind = kind, text = text),
                                )
                            },
                        )
                    }
                }
            }
            else -> CoreEmptyRow("暂未记录角色已知或未知的秘密")
        }
    }
}
