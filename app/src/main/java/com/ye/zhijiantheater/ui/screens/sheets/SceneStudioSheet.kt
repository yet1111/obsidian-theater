package com.ye.zhijiantheater.ui.screens.sheets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.data.model.ImageRelayStatus
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.model.TheaterPrefChange
import com.ye.zhijiantheater.data.model.TheaterPrefs
import com.ye.zhijiantheater.data.relay.DirectRelayTestResult
import com.ye.zhijiantheater.ui.Async
import com.ye.zhijiantheater.ui.components.ImageRelayDraft
import com.ye.zhijiantheater.ui.components.ImageRelayEditorActions
import com.ye.zhijiantheater.ui.components.ImageRelayEditorCard
import com.ye.zhijiantheater.ui.components.ImageRelayEditorState
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSectionHeader
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSheetScaffold
import com.ye.zhijiantheater.ui.designsystem.glass.theaterOutlinedTextFieldColors
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

data class SceneStudioState(
    val projectId: String,
    val prefs: TheaterPrefs?,
    val imageRelay: ImageRelayStatus?,
    val imageRelayState: Async<Unit>,
    val sceneState: Async<Unit>,
    val sceneError: String?,
    val sceneCustomNote: String,
    val isLocalWorkspace: Boolean = false,
    val testState: Async<DirectRelayTestResult> = Async.Idle,
    val textRelays: List<RelayProfile> = emptyList(),
)

data class SceneStudioAction(
    val saveImageRelay: (ImageRelayDraft, () -> Unit) -> Unit,
    val testImageRelay: ((ImageRelayDraft) -> Unit)? = null,
    val clearImageRelay: (() -> Unit)? = null,
    val clearImageRelayTest: () -> Unit = {},
    val applyTheaterPref: (TheaterPrefChange) -> Unit,
    val updateSceneCustomNote: (String) -> Unit,
    val generateScene: () -> Unit,
)

@Composable
internal fun SceneStudioSheetContent(state: SceneStudioState, actions: SceneStudioAction) {
    val palette = LocalTheaterPalette.current
    val prefs = state.prefs ?: return
    val imgRelay = state.imageRelay ?: ImageRelayStatus()

    GlassSheetScaffold(title = "剧照工坊 · 画这一幕", modifier = Modifier.imePadding()) {
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (state.isLocalWorkspace) {
                "自动结合当前剧情、角色头像参考图直连生图接口绘制剧照，密钥仅存于本机加密区。"
            } else {
                "自动结合当前手机/中转剧情、穿搭光影与角色立绘参考生成电影感剧照。"
            },
            color = palette.muted,
            fontSize = 12.sp,
            fontStyle = FontStyle.Normal,
        )
        Spacer(Modifier.height(10.dp))

        ImageRelayEditorCard(
            state = ImageRelayEditorState(
                scopeKey = "${state.projectId}:${state.isLocalWorkspace}",
                status = imgRelay,
                isLocalWorkspace = state.isLocalWorkspace,
                saving = state.imageRelayState.isLoading,
                testState = state.testState,
                textRelays = state.textRelays,
                collapsible = true,
            ),
            actions = ImageRelayEditorActions(
                onSave = actions.saveImageRelay,
                onTest = actions.testImageRelay,
                onClear = actions.clearImageRelay,
                onClearTest = actions.clearImageRelayTest,
            ),
        )
        Spacer(Modifier.height(14.dp))

        SceneGenerationControls(state, actions, prefs)
    }
}

@Composable
private fun SceneGenerationControls(state: SceneStudioState, actions: SceneStudioAction, prefs: TheaterPrefs) {
    val palette = LocalTheaterPalette.current
    val activeStyle = when (prefs.sceneStyle) {
        "anime", "illustration" -> "illustration"
        "soft", "film" -> "film"
        else -> "cinematic"
    }
    val activeFraming = when (prefs.sceneFraming) {
        "solo", "heroine" -> "heroine"
        "ambient", "scenery" -> "scenery"
        else -> "duo"
    }

    GlassSectionHeader("画风")
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("cinematic" to "电影写实", "illustration" to "温暖插画", "film" to "胶片质感").forEach { (id, lbl) ->
            GlassPill(
                label = lbl,
                selected = activeStyle == id,
                onClick = { actions.applyTheaterPref(TheaterPrefChange.SceneStyle(id)) },
                modifier = Modifier.weight(1f),
            )
        }
    }
    Spacer(Modifier.height(12.dp))

    GlassSectionHeader("镜头构图")
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("duo" to "双人同框", "heroine" to "女主特写", "scenery" to "场景空镜").forEach { (id, lbl) ->
            GlassPill(
                label = lbl,
                selected = activeFraming == id,
                onClick = { actions.applyTheaterPref(TheaterPrefChange.SceneFraming(id)) },
                modifier = Modifier.weight(1f),
            )
        }
    }
    Spacer(Modifier.height(12.dp))

    GlassSectionHeader("画幅比例")
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("landscape" to "横屏 3:2", "portrait" to "竖屏 2:3", "square" to "方图 1:1").forEach { (id, lbl) ->
            GlassPill(
                label = lbl,
                selected = prefs.sceneAspect == id,
                onClick = { actions.applyTheaterPref(TheaterPrefChange.SceneAspect(id)) },
                modifier = Modifier.weight(1f),
            )
        }
    }
    Spacer(Modifier.height(12.dp))

    OutlinedTextField(
        value = state.sceneCustomNote,
        onValueChange = actions.updateSceneCustomNote,
        label = { Text("补充画面细节（可选）") },
        placeholder = { Text("例如：窗外飘雪、暖黄台灯、侧脸微笑…", fontSize = 13.sp) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors = theaterOutlinedTextFieldColors(),
        modifier = Modifier.fillMaxWidth(),
    )

    if (!state.sceneError.isNullOrBlank()) {
        Spacer(Modifier.height(10.dp))
        Text(state.sceneError.orEmpty(), color = palette.danger, fontSize = 13.sp, fontStyle = FontStyle.Normal)
    }

    Spacer(Modifier.height(16.dp))
    Button(
        onClick = { actions.generateScene() },
        enabled = !state.sceneState.isLoading,
        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.inkOnAccent),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().height(48.dp),
    ) {
        if (state.sceneState.isLoading) {
            CircularProgressIndicator(color = palette.inkOnAccent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text("正在绘制剧照（约 15–30 秒）…", fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Normal)
        } else {
            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("立即生成这一幕剧照", fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Normal)
        }
    }
    Spacer(Modifier.height(22.dp))
}
