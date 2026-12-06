package com.ye.zhijiantheater.ui.screens.lorebook

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.LoreCardItem
import com.ye.zhijiantheater.data.model.LoreEntryDetailResponse
import com.ye.zhijiantheater.ui.Async
import com.ye.zhijiantheater.ui.components.MarkdownDocumentBody
import com.ye.zhijiantheater.ui.designsystem.glass.*
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.theaterOpticalGlass

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LorebookDetailView(
    state: LorebookDetailState,
    summaryCard: LoreCardItem?,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onTogglePin: () -> Unit,
    onToast: (String) -> Unit,
) {
    val palette = LocalTheaterPalette.current
    val clipboard = LocalClipboardManager.current
    fun belongsHere(detail: LoreEntryDetailResponse): Boolean =
        detail.id == state.selectedCardId && (detail.projectId.isBlank() || detail.projectId == state.projectId)
    val currentDetail: Async<LoreEntryDetailResponse> = when (val value = state.detail) {
        Async.Idle -> Async.Loading()
        is Async.Loading -> Async.Loading(value.previous?.takeIf(::belongsHere))
        is Async.Error -> Async.Error(value.message, value.previous?.takeIf(::belongsHere))
        is Async.Success -> if (belongsHere(value.data)) value else Async.Loading()
    }
    val isPinned = state.selectedCardId != null && state.selectedCardId in state.pinnedCardIds

    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassPill(leadingIcon = Icons.AutoMirrored.Rounded.ArrowBack, label = "返回世界书", selected = false, onClick = onBack)
            Spacer(Modifier.weight(1f))
            Text(
                text = "原生世界书 · 只读",
                color = palette.muted,
                fontSize = 11.5.sp,
                fontStyle = FontStyle.Normal,
            )
        }

        Spacer(Modifier.height(12.dp))

        AsyncContent(
            state = currentDetail,
            modifier = Modifier.weight(1f, fill = false),
            onRetry = onRetry,
            loadingLabel = "正在载入世界书正文…",
        ) { detail, refreshing, error ->
            Column {
                if (refreshing) GlassInlineBanner("正在刷新世界书正文…", isError = false)
                error?.let { GlassInlineBanner(it, actionLabel = "重新载入", onAction = onRetry) }
                val isGuard = detail.category.equals("guard", ignoreCase = true)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LoreDetailMetadata(detail, summaryCard, isGuard)

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .theaterOpticalGlass(
                                shape = RoundedCornerShape(18.dp),
                                fill = palette.cardFill,
                                borderColor = palette.cardBorder,
                                topGlint = palette.topGlint,
                                glintInset = 14.dp,
                            )
                            .padding(16.dp),
                    ) {
                        SelectionContainer {
                            MarkdownDocumentBody(markdown = detail.content)
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider(thickness = 0.6.dp, color = palette.hairline)
                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = onTogglePin,
                        enabled = summaryCard != null,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isPinned) palette.cardFillActive else palette.accent,
                            contentColor = if (isPinned) palette.dialogue else LoreInkOnAmber,
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PushPin,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (isPinned) "取消下轮点名" else "下轮点名重点参考",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontStyle = FontStyle.Normal,
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(detail.content))
                            onToast("已复制世界书全文")
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.ink),
                        modifier = Modifier.heightIn(min = 44.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "复制全文",
                            tint = palette.inkSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "复制",
                            color = palette.ink,
                            fontSize = 13.sp,
                            fontStyle = FontStyle.Normal,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LoreDetailMetadata(detail: LoreEntryDetailResponse, summaryCard: LoreCardItem?, isGuard: Boolean) {
    val palette = LocalTheaterPalette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .theaterOpticalGlass(
                shape = RoundedCornerShape(18.dp),
                fill = palette.cardFill,
                borderColor = palette.cardBorder,
                topGlint = palette.topGlint,
                glintInset = 14.dp,
            )
            .padding(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = detail.title.ifBlank { summaryCard?.title ?: detail.id },
                color = palette.ink,
                fontSize = 16.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Normal,
                lineHeight = 23.sp,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                GlassBadge(text = if (isGuard) "防线规则" else "世界背景", tint = if (isGuard) palette.hot else palette.dialogue)
                GlassBadge(text = "S${detail.minStage}–S${detail.maxStage}", tint = palette.inkSecondary)
                GlassBadge(text = "优先级 ${detail.priority}", tint = palette.inkSecondary)
                GlassBadge(text = formatLoreSize(detail.sizeBytes), tint = palette.muted)
            }
        }
    }

    if (detail.reminder.isNotBlank()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .theaterOpticalGlass(
                    shape = RoundedCornerShape(14.dp),
                    fill = palette.cardFillActive,
                    borderColor = palette.cardBorderActive,
                    topGlint = palette.topGlint,
                    glintInset = 12.dp,
                )
                .padding(12.dp),
        ) {
            Text(
                text = "触发提醒 · ${detail.reminder}",
                color = palette.dialogue,
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
                fontStyle = FontStyle.Normal,
            )
        }
    }

    if (detail.keywords.isNotEmpty() || detail.regexCount > 0) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "触发关键词" + if (detail.regexCount > 0) "（另含 ${detail.regexCount} 条正则规则）" else "",
                color = palette.muted,
                fontSize = 11.5.sp,
                fontStyle = FontStyle.Normal,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                detail.keywords.forEach { kw ->
                    GlassBadge(text = kw)
                }
            }
        }
    }
}
