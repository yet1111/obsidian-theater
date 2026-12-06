package com.ye.zhijiantheater.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.ui.components.topbar.TbFloatingSearchBar
import com.ye.zhijiantheater.ui.components.topbar.TbWaterlineHairline
import com.ye.zhijiantheater.ui.components.topbar.TheaterTopBarState
import com.ye.zhijiantheater.ui.components.topbar.TopBarAction
import com.ye.zhijiantheater.ui.designsystem.glass.AccessibleGlassIconButton
import com.ye.zhijiantheater.ui.designsystem.glass.FloatingGlassToolCapsule
import com.ye.zhijiantheater.ui.designsystem.glass.LiquidGlassEdgeFade
import com.ye.zhijiantheater.ui.designsystem.glass.LiquidGlassVariant
import com.ye.zhijiantheater.ui.designsystem.glass.liquidGlassSurface
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterFonts

/**
 * 阅读页悬浮 Liquid Glass 顶栏：
 * - 实时硬件毛玻璃（有底图用 CLEAR 滚边渐隐，无底图用 REGULAR）；
 * - 去除与「本书菜单」重复的珍藏入口，收敛为单胶囊「档案 + 菜单」，全部按钮满足 >= 44-48dp 无障碍热区。
 */
@Composable
fun FloatingTheaterTopBar(
    state: TheaterTopBarState,
    onAction: (TopBarAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalTheaterPalette.current
    val hasBg = state.hasBg
    val variant = if (hasBg) LiquidGlassVariant.CLEAR else LiquidGlassVariant.REGULAR
    val topBackdrop = when {
        state.isSearchActive -> Modifier.liquidGlassSurface(
            shape = RectangleShape,
            variant = LiquidGlassVariant.REGULAR,
            edgeFade = LiquidGlassEdgeFade.TOP_TO_BOTTOM,
            borderWidth = 0.dp,
        )
        hasBg -> Modifier.background(
            Brush.verticalGradient(
                0f to palette.backdropVeil(if (palette.isDark) 0.62f else 0.50f),
                0.58f to palette.backdropVeil(if (palette.isDark) 0.30f else 0.22f),
                1f to Color.Transparent,
            ),
        )
        else -> Modifier.background(
            Brush.verticalGradient(0f to palette.bgAlpha(0.84f), 0.72f to palette.bgAlpha(0.42f), 1f to Color.Transparent),
        )
    }

    Column(modifier = modifier.fillMaxWidth().then(topBackdrop)) {
        if (state.isSearchActive) {
            TbFloatingSearchBar(
                state.searchQuery, state.searchMatchCount, state.searchMatchCursor,
                { onAction(TopBarAction.SearchQueryChanged(it)) }, { onAction(TopBarAction.PrevSearchMatch) },
                { onAction(TopBarAction.NextSearchMatch) }, { onAction(TopBarAction.CloseSearch) },
            )
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(44.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .liquidGlassSurface(shape = CircleShape, variant = variant, borderWidth = 0.5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        AccessibleGlassIconButton(
                            icon = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回书架",
                            onClick = { onAction(TopBarAction.Back) },
                            iconSize = 20.dp,
                            touchSize = 44.dp,
                            visualSize = 36.dp,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                val titleClick = Modifier.pressScale(
                    onClick = { onAction(TopBarAction.OpenDossier) },
                    pressedScale = 0.985f,
                )
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    val titleContainer = if (hasBg) {
                        titleClick
                            .liquidGlassSurface(shape = CircleShape, variant = variant, borderWidth = 0.5.dp)
                            .padding(horizontal = 14.dp, vertical = 5.dp)
                    } else {
                        titleClick
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                    }
                    Column(modifier = titleContainer) {
                        Text(
                            text = state.bookTitle,
                            style = TextStyle(
                                color = palette.ink,
                                fontFamily = TheaterFonts.serif,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontStyle = FontStyle.Normal,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val subtitle = listOfNotNull(
                            state.stageShort.takeIf(String::isNotBlank),
                            state.turns?.let { "第 $it 轮" },
                        ).joinToString(" · ").ifBlank { state.storyDate }
                        if (subtitle.isNotBlank()) {
                            Text(
                                text = subtitle,
                                style = TextStyle(
                                    color = palette.muted,
                                    fontSize = 11.5.sp,
                                    fontStyle = FontStyle.Normal,
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                FloatingGlassToolCapsule {
                    AccessibleGlassIconButton(
                        icon = Icons.Rounded.AutoStories,
                        contentDescription = "本书档案",
                        onClick = { onAction(TopBarAction.OpenDossier) },
                        iconSize = 19.dp,
                        touchSize = 42.dp,
                        visualSize = 34.dp,
                    )
                    AccessibleGlassIconButton(
                        icon = Icons.Rounded.MoreHoriz,
                        contentDescription = "本书菜单",
                        onClick = { onAction(TopBarAction.OpenBookMenu) },
                        iconSize = 20.dp,
                        touchSize = 42.dp,
                        visualSize = 34.dp,
                    )
                }
            }
        }
        TbWaterlineHairline(state.waterlineRatio, state.waterlineLevel, Modifier.padding(horizontal = 18.dp))
    }
}
