package com.ye.zhijiantheater.ui.screens.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.ui.LocalImageRelayController
import com.ye.zhijiantheater.ui.components.ImageRelayEditorActions
import com.ye.zhijiantheater.ui.components.ImageRelayEditorCard
import com.ye.zhijiantheater.ui.components.ImageRelayEditorState
import com.ye.zhijiantheater.ui.designsystem.glass.glassCardSurface
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

@Composable
internal fun ImageRelayConfigPage(
    scopeKey: String,
    textRelays: List<RelayProfile>,
    controller: LocalImageRelayController,
) {
    val palette = LocalTheaterPalette.current
    val status by controller.status.collectAsStateWithLifecycle()
    val saving by controller.saving.collectAsStateWithLifecycle()
    val testState by controller.testState.collectAsStateWithLifecycle()

    LaunchedEffect(scopeKey) {
        controller.refresh()
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .glassCardSurface(shape = RoundedCornerShape(18.dp), glintInset = 16.dp)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "本机直连生图接口",
                color = palette.ink,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                fontStyle = FontStyle.Normal,
            )
            Text(
                text = "配置你自己的 OpenAI 兼容、硅基流动或 Google Gemini 生图 API 后，即可在阅读页「画这一幕」、消息长按与珍藏剧照册中直接绘制并保存剧照；密钥通过系统 Keystore 加密，仅留在你的手机里。",
                color = palette.inkSecondary,
                fontSize = 13.sp,
                fontStyle = FontStyle.Normal,
            )
        }

        ImageRelayEditorCard(
            state = ImageRelayEditorState(
                scopeKey = scopeKey,
                status = status,
                isLocalWorkspace = true,
                saving = saving,
                testState = testState,
                textRelays = textRelays,
                collapsible = false,
            ),
            actions = ImageRelayEditorActions(
                onSave = { draft, onDone -> controller.save(draft, onDone) },
                onTest = { draft -> controller.test(draft) },
                onClear = { controller.clear() },
                onClearTest = controller::clearTest,
            ),
        )
    }
}
