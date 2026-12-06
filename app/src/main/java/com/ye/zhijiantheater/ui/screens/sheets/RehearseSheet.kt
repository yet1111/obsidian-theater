package com.ye.zhijiantheater.ui.screens.sheets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.RehearseResponse
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.ui.Async
import com.ye.zhijiantheater.ui.components.RelayModelFormatLogic
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.theaterOpticalGlass

data class RehearseSheetState(
    val activeModel: String,
    val relays: List<RelayProfile>,
    val rehearsal: Async<RehearseResponse>,
    val initialDraft: String,
)

data class RehearseSheetAction(
    val runRehearse: (String) -> Unit,
    val closeSheet: () -> Unit,
    val sendMessage: (String) -> Unit,
)

@Composable
internal fun RehearseSheetContent(state: RehearseSheetState, actions: RehearseSheetAction) {
    val palette = LocalTheaterPalette.current
    val activeModel = state.activeModel
    val usingRelay = com.ye.zhijiantheater.ui.components.RelayModelFormatLogic.isRelayModelId(activeModel)
    var draft by rememberSaveable { mutableStateOf(state.initialDraft) }

    GlassSheetScaffold(title = "平行世界 · 演前试走", modifier = Modifier.imePadding()) {
        Spacer(Modifier.height(4.dp))
        Text("不写入主线存档，先推演她听完这句话可能会有的第一反应与氛围走向。", color = palette.muted, fontSize = 12.sp)
        Spacer(Modifier.height(3.dp))
        Text(
            text = if (usingRelay) {
                "当前走第三方中转（${com.ye.zhijiantheater.ui.components.RelayModelFormatLogic.formatPillLabel(activeModel, state.relays)}）· 不消耗反重力官方额度"
            } else {
                "当前走反重力官方通道（切到第三方中转模型后自动改走中转站）"
            },
            color = if (usingRelay) palette.ok else palette.muted,
            fontSize = 11.5.sp,
        )
        Spacer(Modifier.height(12.dp))

        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            placeholder = { Text("写一句你想试探的话或动作…", fontSize = 13.5.sp) },
            maxLines = 4,
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = palette.accent,
                unfocusedBorderColor = palette.hairline,
                focusedTextColor = palette.ink,
                unfocusedTextColor = palette.ink,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = { actions.runRehearse(draft) },
            enabled = !state.rehearsal.isLoading && draft.isNotBlank(),
            colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.inkOnAccent),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (state.rehearsal.isLoading) {
                CircularProgressIndicator(color = palette.inkOnAccent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text("正在平行世界推演…")
            } else {
                Text("开始试走推演", fontWeight = FontWeight.SemiBold)
            }
        }

        AsyncContent(
            state = state.rehearsal,
            isEmpty = { !it.ok },
            onRetry = { actions.runRehearse(draft) },
            loadingLabel = "正在平行世界推演…",
            emptyTitle = "暂无试走结果",
        ) { res, refreshing, error ->
            Column {
                if (refreshing) GlassInlineBanner("正在重新推演…", isError = false)
                error?.let { GlassInlineBanner(it, onAction = { actions.runRehearse(draft) }, actionLabel = "重试") }
                Spacer(Modifier.height(14.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .theaterOpticalGlass(
                            shape = RoundedCornerShape(16.dp),
                            fill = palette.cardFill,
                            borderColor = palette.cardBorderActive,
                            topGlint = palette.topGlint,
                        )
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (res.moodShift.isNotBlank()) {
                            GlassBadge(res.moodShift)
                        }
                        if (res.riskLevel.isNotBlank()) {
                            Text("风险：${res.riskLevel}", color = palette.muted, fontSize = 11.5.sp)
                        }
                    }
                    Text(res.reaction, color = palette.ink, fontSize = 14.sp, lineHeight = 22.sp)
                    if (res.direction.isNotBlank()) {
                        Text("后续走向：${res.direction}", color = palette.inkSecondary, fontSize = 12.5.sp)
                    }
                    if (res.riskNote.isNotBlank()) {
                        Text(res.riskNote, color = palette.muted, fontSize = 11.5.sp)
                    }
                    Button(
                        onClick = {
                            actions.closeSheet()
                            actions.sendMessage(draft)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.inkOnAccent),
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("就按这句直接发给主线", fontWeight = FontWeight.SemiBold) }
                }
            }
        }
        Spacer(Modifier.height(22.dp))
    }
}
