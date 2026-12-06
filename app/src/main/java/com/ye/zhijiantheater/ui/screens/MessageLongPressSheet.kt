package com.ye.zhijiantheater.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.ui.designsystem.glass.SheetActionTone
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterActionSheet
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterSheetAction
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterSheetActionGroup
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterSheetQuickTile
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterSheetTileGrid

private const val PREVIEW_LENGTH = 48
private val previewWhitespace = Regex("[\\s\\p{Z}\\u0085]+")

data class MessageLongPressAction(
    val onDismiss: () -> Unit,
    val onFreeSelect: () -> Unit,
    val onToggleHighlight: () -> Unit,
    val onPinMemory: () -> Unit,
    val onReuseUserMsg: () -> Unit,
    val onDrawScene: (() -> Unit)?,
    val onPostcard: () -> Unit,
    val onQuoteDraft: () -> Unit,
    val onCopied: () -> Unit,
    val isLastStoryUserMsg: Boolean = false,
    val isLastStoryAsstMsg: Boolean = false,
    val onEditLastUserMsg: () -> Unit = {},
    val onSwipeRegenerate: () -> Unit = {},
    val onEditHistoryMsg: (() -> Unit)? = null,
    val onForkFromMsg: (() -> Unit)? = null,
    val onDeleteFromMsg: (() -> Unit)? = null,
    val onSwitchOpening: (() -> Unit)? = null,
)

@Composable
internal fun MessageLongPressSheet(
    msg: TheaterMessage,
    isBookmarked: Boolean,
    actions: MessageLongPressAction,
) {
    val clipboard = LocalClipboardManager.current
    val preview = remember(msg.text) {
        val line = msg.text.replace(previewWhitespace, " ").trim()
        if (line.codePointCount(0, line.length) > PREVIEW_LENGTH) {
            line.substring(0, line.offsetByCodePoints(0, PREVIEW_LENGTH)) + "…"
        } else {
            line
        }
    }

    TheaterActionSheet(
        visible = true,
        title = if (msg.role == "user") "你的发言" else "段落操作",
        subtitle = preview,
        onDismiss = actions.onDismiss,
    ) {
        TheaterSheetTileGrid(
            tiles = listOf(
                TheaterSheetQuickTile(
                    icon = if (isBookmarked) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    label = if (isBookmarked) "已收藏" else "收藏金句",
                    active = isBookmarked,
                    onClick = actions.onToggleHighlight,
                ),
                TheaterSheetQuickTile(Icons.Rounded.PhotoLibrary, "书摘图", onClick = actions.onPostcard),
                TheaterSheetQuickTile(Icons.Rounded.FormatQuote, "引用", onClick = actions.onQuoteDraft),
                TheaterSheetQuickTile(Icons.Rounded.ContentCopy, "复制") {
                    clipboard.setText(AnnotatedString(msg.text))
                    actions.onCopied()
                },
            ),
        )

        val storyActions = buildList {
            if (actions.isLastStoryUserMsg) {
                add(
                    TheaterSheetAction(
                        icon = Icons.Rounded.EditNote,
                        label = "改写重发",
                        subtitle = "修改本轮发言，旧回复保留为备选版本",
                        tone = SheetActionTone.Accent,
                        onClick = actions.onEditLastUserMsg,
                    ),
                )
            }
            if (actions.isLastStoryAsstMsg) {
                add(
                    TheaterSheetAction(
                        icon = Icons.Rounded.Autorenew,
                        label = "再写一版对比",
                        subtitle = "保留当前版本，额外生成一条平行演绎",
                        tone = SheetActionTone.Accent,
                        onClick = actions.onSwipeRegenerate,
                    ),
                )
            }
            actions.onSwitchOpening?.let { switchOpening ->
                add(
                    TheaterSheetAction(
                        icon = Icons.Rounded.SwapHoriz,
                        label = "切换备用开场白",
                        subtitle = "在本书内置的多个开场切入点之间切换",
                        tone = SheetActionTone.Accent,
                        onClick = switchOpening,
                    ),
                )
            }
            actions.onDrawScene?.let { draw ->
                add(
                    TheaterSheetAction(
                        icon = Icons.Rounded.Image,
                        label = "把这一幕画成剧照",
                        subtitle = "带入本段剧情细节进入剧照工坊",
                        onClick = draw,
                    ),
                )
            }
        }
        if (storyActions.isNotEmpty()) {
            TheaterSheetActionGroup(title = "剧情与创作", actions = storyActions)
        }
        val branchActions = buildList {
            actions.onEditHistoryMsg?.let { edit ->
                add(
                    TheaterSheetAction(
                        icon = Icons.Rounded.Edit,
                        label = if (msg.role == "user") "编辑此条发言" else "编辑此段剧情",
                        subtitle = "直接修订本楼层文字，后续续写自动承接",
                        onClick = edit,
                    ),
                )
            }
            actions.onForkFromMsg?.let { fork ->
                add(
                    TheaterSheetAction(
                        icon = Icons.AutoMirrored.Rounded.CallSplit,
                        label = "从此分叉平行新卷",
                        subtitle = "保留原卷不变，从这一幕另起全新分支走向",
                        tone = SheetActionTone.Accent,
                        onClick = fork,
                    ),
                )
            }
            actions.onDeleteFromMsg?.let { delete ->
                add(
                    TheaterSheetAction(
                        icon = Icons.Rounded.DeleteOutline,
                        label = "删除此条及后续",
                        subtitle = "回溯当前章节至此楼层之前（需二次确认）",
                        tone = SheetActionTone.Danger,
                        onClick = delete,
                    ),
                )
            }
        }
        if (branchActions.isNotEmpty()) {
            TheaterSheetActionGroup(title = "历史楼层与分支", actions = branchActions)
        }
        TheaterSheetActionGroup(
            title = "摘录与记忆",
            actions = listOf(
                TheaterSheetAction(
                    icon = Icons.Rounded.PushPin,
                    label = "钉入本小说记忆钉",
                    subtitle = "后续演绎静默牢记这段细节",
                    onClick = actions.onPinMemory,
                ),
                TheaterSheetAction(
                    icon = Icons.Rounded.SelectAll,
                    label = "自由选字复制",
                    subtitle = "拖选任意局部句子精准复制或钉入记忆",
                    onClick = actions.onFreeSelect,
                ),
                TheaterSheetAction(
                    icon = Icons.Rounded.Edit,
                    label = "重用这段文字",
                    subtitle = "填入底部输入框继续修改或追问",
                    onClick = actions.onReuseUserMsg,
                ),
            ),
        )
    }
}
