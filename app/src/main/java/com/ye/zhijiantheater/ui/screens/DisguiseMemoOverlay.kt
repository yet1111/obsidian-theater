package com.ye.zhijiantheater.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.ye.zhijiantheater.ui.theme.TheaterUiColors
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun DisguiseMemoOverlay(
    onRestore: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TheaterUiColors.memoBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 14.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = { onRestore() })
                    }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text("本周日程与读书清单", color = TheaterUiColors.memoHeading, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text("更新于 2 分钟前 · 本地随手记", color = TheaterUiColors.memoMuted, fontSize = 12.sp)
                }
                Text("随手记", color = TheaterUiColors.memoAccent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
            HorizontalDivider(color = TheaterUiColors.memoDivider)
            Spacer(Modifier.height(16.dp))

            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                MemoBlock(
                    "1. 本周日程提醒",
                    "• 周三下午三点整理月度材料与差旅报销单据，提前确认发票抬头。\n• 周五晚顺路取干洗外套，补买燕麦奶、手冲滤纸与常备维C。",
                )
                MemoBlock(
                    "2. 近期阅读与观影摘记",
                    "• 《冬牧场》：写寒冷与迁徙里的平淡耐心，后半本适合睡前翻两章。\n• 周末抽空重看一遍《海街日记》，把书桌上积灰的两本散文集归位。",
                )
                MemoBlock(
                    "3. 待办清单",
                    "• 给阳台绿植换土浇透水，清理旧快递箱。\n• 整理手机相册里的旅行照片，挑几张洗成明信片。\n• 预约下周常规体检并核对早起空腹注意事项。",
                )
            }
        }
    }
}

@Composable
private fun MemoBlock(title: String, body: String) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = TheaterUiColors.memoSurface,
        border = BorderStroke(1.dp, TheaterUiColors.memoBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(title, color = TheaterUiColors.memoTitle, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Text(body, color = TheaterUiColors.memoBody, fontSize = 13.sp, lineHeight = 20.sp)
        }
    }
}
