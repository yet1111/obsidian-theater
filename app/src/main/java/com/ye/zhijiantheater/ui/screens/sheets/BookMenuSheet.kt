package com.ye.zhijiantheater.ui.screens.sheets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ye.zhijiantheater.data.workspace.AppEdition
import com.ye.zhijiantheater.ui.BookInteractionLogic
import com.ye.zhijiantheater.ui.ConnectionState
import com.ye.zhijiantheater.ui.SheetState
import com.ye.zhijiantheater.ui.designsystem.glass.GlassHeroCard
import com.ye.zhijiantheater.ui.designsystem.glass.GlassMenuGroup
import com.ye.zhijiantheater.ui.designsystem.glass.GlassMenuRow
import com.ye.zhijiantheater.ui.designsystem.glass.GlassRowDivider
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSectionHeader
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSheetScaffold

internal data class BookMenuActions(
    val open: (SheetState) -> Unit,
    val search: () -> Unit,
    val disguise: () -> Unit,
    val clipboard: () -> Unit,
    val caffeinate: () -> Unit,
    val newSession: () -> Unit,
    val export: () -> Unit,
    val openPersonas: () -> Unit,
)

@Composable
internal fun BookMenuSheet(connection: ConnectionState, actions: BookMenuActions) {
    GlassSheetScaffold("本书菜单", subtitle = "珍藏、章节与随身工具") {
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            GlassHeroCard(
                icon = Icons.Rounded.CollectionsBookmark,
                title = "珍藏室",
                subtitle = "金句本 · 3:4 书摘图 · 剧照画廊 · 卷尾页",
                onClick = { actions.open(BookInteractionLogic.treasury()) },
            )
            Column(modifier = Modifier.fillMaxWidth()) {
                GlassSectionHeader("章节与手稿")
                GlassMenuGroup {
                    GlassMenuRow(Icons.Rounded.AddCircleOutline, "封卷 / 开新局", "保留旧卷，选择续写或空白开局", actions.newSession)
                    GlassRowDivider()
                    GlassMenuRow(Icons.Rounded.IosShare, "导出本卷手稿", "将当前章节保存为 Markdown", actions.export)
                    GlassRowDivider()
                    GlassMenuRow(Icons.Rounded.Bookmarks, "章节管理", "切换、改名或归档", { actions.open(SheetState.Sessions) })
                }
            }
            Column(modifier = Modifier.fillMaxWidth()) {
                GlassSectionHeader("阅读与随身工具")
                GlassMenuGroup {
                    GlassMenuRow(Icons.Rounded.Badge, "本书身份面具", "切换我的主控人设、称呼与头像", actions.openPersonas)
                    GlassRowDivider()
                    GlassMenuRow(Icons.Rounded.Search, "搜索本书正文", "查找并跳转到当前章节的原文", actions.search)
                    GlassRowDivider()
                    GlassMenuRow(Icons.Rounded.Tune, "本书模型", "查看当前模型与用量", { actions.open(SheetState.Models()) })
                    GlassRowDivider()
                    GlassMenuRow(Icons.Rounded.VisibilityOff, "防社死伪装", "双指下滑随时秒切", actions.disguise)
                }
            }
            if (AppEdition.allowMacGateway && !connection.isLocalWorkspace) {
                MacCompanionGroup(connection.caffeinate.active, actions)
            }
        }
    }
}

@Composable
private fun MacCompanionGroup(caffeinateActive: Boolean, actions: BookMenuActions) {
    Column(modifier = Modifier.fillMaxWidth()) {
        GlassSectionHeader("Mac 协同")
        GlassMenuGroup {
            GlassMenuRow(Icons.Rounded.ContentPaste, "Mac 剪贴板直填", "将最近复制的文字填入输入框", actions.clipboard)
            GlassRowDivider()
            GlassMenuRow(
                icon = Icons.Rounded.Coffee,
                title = "Mac 防休眠",
                subtitle = if (caffeinateActive) "Mac 正保持唤醒，轻点关闭" else "轻点让 Mac 保持唤醒",
                onClick = actions.caffeinate,
                active = caffeinateActive,
                badge = if (caffeinateActive) "已开启" else "未开启",
                chevron = false,
            )
        }
    }
}
