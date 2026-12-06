package com.ye.zhijiantheater.ui.screens.sheets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.model.SuggestItem
import com.ye.zhijiantheater.ui.Async
import com.ye.zhijiantheater.ui.components.RelayModelFormatLogic
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.theaterOpticalGlass

data class SuggestSheetState(
    val activeModel: String,
    val relays: List<RelayProfile>,
    val suggestions: Async<List<SuggestItem>>,
)

data class SuggestSheetAction(
    val openSuggestSheet: () -> Unit,
    val updateComposerText: (String) -> Unit,
    val closeSheet: () -> Unit,
    val sendMessage: (String) -> Unit,
)

@Composable
internal fun SuggestSheetContent(state: SuggestSheetState, actions: SuggestSheetAction) {
    val palette = LocalTheaterPalette.current
    val activeModel = state.activeModel
    val usingRelay = com.ye.zhijiantheater.ui.components.RelayModelFormatLogic.isRelayModelId(activeModel)
    GlassSheetScaffold(
        title = "灵感推进建议", scrollable = false, modifier = Modifier.heightIn(max = 540.dp),
        headerTrailing = {
            GlassPill(label = "换一批", leadingIcon = Icons.Rounded.Refresh,
                enabled = !state.suggestions.isLoading, onClick = actions.openSuggestSheet)
        },
    ) {

        Text(
            text = if (usingRelay) {
                "当前走第三方中转（${com.ye.zhijiantheater.ui.components.RelayModelFormatLogic.formatPillLabel(activeModel, state.relays)}）· 不消耗反重力官方额度"
            } else {
                "当前走反重力官方通道（切到第三方中转模型后自动改走中转站）"
            },
            color = if (usingRelay) palette.ok else palette.muted,
            fontSize = 11.5.sp,
        )
        Spacer(Modifier.height(8.dp))

        AsyncContent(
            state = state.suggestions,
            isEmpty = { it.isEmpty() },
            onRetry = actions.openSuggestSheet,
            loadingLabel = "正在贴合当前剧情构思三种推进方向…",
            emptyTitle = "暂时没有推进建议",
        ) { suggestions, refreshing, error ->
            Column {
                if (refreshing) GlassInlineBanner("正在刷新建议…", isError = false)
                error?.let { GlassInlineBanner(it, onAction = actions.openSuggestSheet, actionLabel = "重试") }
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 22.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp),
                ) {
                    items(suggestions) { item ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .theaterOpticalGlass(
                                    shape = RoundedCornerShape(16.dp),
                                    fill = palette.cardFill,
                                    borderColor = palette.cardBorder,
                                    topGlint = palette.topGlint,
                                )
                                .padding(14.dp)
                        ) {
                            Text(
                                text = item.label.ifBlank { "建议方向" },
                                color = palette.dialogue,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(item.text, color = palette.ink, fontSize = 14.sp, lineHeight = 22.sp)
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        actions.updateComposerText(item.text)
                                        actions.closeSheet()
                                    },
                                    border = BorderStroke(1.dp, palette.hairline),
                                    shape = CircleShape,
                                    modifier = Modifier.weight(1f),
                                ) { Text("填入修改", color = palette.inkSecondary, fontSize = 12.5.sp) }
                                Button(
                                    onClick = {
                                        actions.closeSheet()
                                        actions.sendMessage(item.text)
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.inkOnAccent),
                                    shape = CircleShape,
                                    modifier = Modifier.weight(1f),
                                ) { Text("直接发送", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold) }
                            }
                        }
                    }
                }
            }
        }
    }
}
