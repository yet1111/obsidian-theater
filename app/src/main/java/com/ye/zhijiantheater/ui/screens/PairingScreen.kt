package com.ye.zhijiantheater.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ye.zhijiantheater.util.TheaterLogRedactor
import com.ye.zhijiantheater.data.workspace.AppEdition
import com.ye.zhijiantheater.ui.designsystem.glass.GlassPill
import com.ye.zhijiantheater.ui.designsystem.glass.GlassSheetTitle
import com.ye.zhijiantheater.ui.designsystem.glass.TheaterOpticalSheet
import com.ye.zhijiantheater.ui.designsystem.glass.theaterOutlinedTextFieldColors
import com.ye.zhijiantheater.ui.PairingDraft
import com.ye.zhijiantheater.ui.PairingFormLogic
import com.ye.zhijiantheater.ui.ConnectionState
import com.ye.zhijiantheater.ui.RelayState
import com.ye.zhijiantheater.ui.screens.pairing.PairingAction
import com.ye.zhijiantheater.ui.screens.pairing.PairingRelayCard
import com.ye.zhijiantheater.ui.screens.pairing.PairingTopBar
import com.ye.zhijiantheater.ui.screens.pairing.PairingTransportCards
import com.ye.zhijiantheater.ui.components.relay.RelayModelsTabContent
import com.ye.zhijiantheater.ui.components.relay.RelayAction
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.designsystem.glass.pressScale
import com.ye.zhijiantheater.ui.theme.theaterOpticalGlass

@Composable
fun PairingScreen(
    connection: ConnectionState,
    relay: RelayState,
    isLoading: Boolean,
    errorMessage: String?,
    backLabel: String?,
    onPairingAction: (PairingAction) -> Unit,
    onRelayAction: (RelayAction) -> Unit,
) {
    val palette = LocalTheaterPalette.current
    var draft by rememberPairingDraft(connection)
    val changeUrl: (String) -> Unit = { url ->
        draft = PairingFormLogic.changeUrl(connection.config, draft, url)
    }
    var showRelaySheet by rememberSaveable { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(palette.bgTop, palette.bg, palette.bgBottom)
                )
            )
            .drawBehind {
                if (size.minDimension > 0f) {
                    drawRect(
                        Brush.radialGradient(
                            colors = listOf(palette.accent.copy(alpha = 0.157f), Color.Transparent),
                            center = Offset(size.width * 0.5f, size.height * 0.16f),
                            radius = size.maxDimension * 0.52f,
                        )
                    )
                }
            }
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (backLabel != null) {
                PairingTopBar(
                    backLabel = backLabel,
                    onBack = { onPairingAction(PairingAction.Back) },
                )
            }

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = maxHeight)
                        .padding(
                            start = 24.dp,
                            end = 24.dp,
                            top = if (backLabel != null) 12.dp else 28.dp,
                            bottom = 28.dp,
                        ),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    PairingHeading()

                    PairingTransportCards(connection, changeUrl) {
                        onPairingAction(PairingAction.ReprobeUsb)
                    }
                    Spacer(Modifier.height(18.dp))

                    PairingForm(draft.url, draft.key, changeUrl, { draft = draft.withManualKey(it) }, errorMessage, isLoading) {
                        onPairingAction(PairingAction.Connect(draft.url, draft.key, draft.keyFromSavedConfig))
                    }
                    if (connection.config.accessKey.isBlank() && AppEdition.allowMacGateway)
                        GlassPill("暂不配对，先本地体验",
                            { onPairingAction(PairingAction.EnterLocal) }, enabled = !isLoading)


                    if (backLabel != null && connection.config.accessKey.isNotBlank()) {
                        Spacer(Modifier.height(14.dp))
                        PairingRelayCard(relay, connection.config.selectedModel) {
                            onRelayAction(RelayAction.Refresh)
                            showRelaySheet = true
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "首次配对后自动记住 USB 与加密 Wi-Fi 地址，拔线后自动无缝切到同一局域网 HTTPS。",
                        color = palette.muted,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                }
            }
        }

        if (showRelaySheet) {
            TheaterOpticalSheet(
                onDismiss = {
                    showRelaySheet = false
                    onRelayAction(RelayAction.ClearTest)
                },
            ) {
                Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.82f)) {
                    GlassSheetTitle(
                        title = "第三方 API 中转站",
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                    )
                    Spacer(Modifier.height(6.dp))
                    RelayModelsTabContent(
                        state = relay,
                        selectedModelId = connection.config.selectedModel,
                        onAction = { action ->
                            onRelayAction(action)
                            if (action is RelayAction.SelectModel) showRelaySheet = false
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun rememberPairingDraft(connection: ConnectionState): MutableState<PairingDraft> {
    val config = connection.config
    val url = connection.pendingPairUrl ?: config.primaryUrl.ifBlank { "http://127.0.0.1:8788" }
    val pending = connection.pendingPairKey
    val source = remember(url, config.primaryUrl, config.lanUrl, config.gatewayId, config.accessKey, pending, connection.pairingRevision) {
        listOf(url, config.primaryUrl, config.lanUrl, config.gatewayId, connection.pairingRevision.toString(),
            TheaterLogRedactor.fingerprint(config.accessKey), pending?.let(TheaterLogRedactor::fingerprint).orEmpty())
    }
    val initial = PairingFormLogic.initialDraft(config, url, pending)
    // Save the edited address and key together. Validate the source on Activity restoration,
    // falling back to the fresh initial draft so mutableStateSaver never holds a null value.
    val saver = listSaver<PairingDraft, String>(
        save = { PairingFormLogic.encodeSavedDraft(source, it) },
        restore = { values -> PairingFormLogic.restoreSavedDraft(source, values, initial) },
    )
    return rememberSaveable(source, stateSaver = saver) {
        mutableStateOf(initial)
    }
}

@Composable
private fun PairingForm(
    urlInput: String,
    keyInput: String,
    onUrlChange: (String) -> Unit,
    onKeyChange: (String) -> Unit,
    errorMessage: String?,
    isLoading: Boolean,
    connect: () -> Unit,
) {
    val palette = LocalTheaterPalette.current
    var showKey by rememberSaveable { mutableStateOf(false) }
    // Main Optical Glass Form Card
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .theaterOpticalGlass(
                shape = RoundedCornerShape(24.dp),
                fill = palette.surface.copy(alpha = 0.722f),
                borderColor = palette.cardBorder,
                topGlint = palette.topGlint,
                glintInset = 20.dp,
            )
            .padding(20.dp),
    ) {
        Column {
            OutlinedTextField(
                value = urlInput,
                onValueChange = onUrlChange,
                label = { Text("Mac 网关地址") },
                placeholder = { Text("http://127.0.0.1:8788 或局域网地址") },
                leadingIcon = { Icon(Icons.Rounded.Link, contentDescription = null, tint = palette.accent) },
                singleLine = true,
                colors = theaterOutlinedTextFieldColors(),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(14.dp))

            OutlinedTextField(
                value = keyInput,
                onValueChange = onKeyChange,
                label = { Text("网关访问密钥（Access Key）") },
                placeholder = { Text("粘贴伴侣网关密钥") },
                leadingIcon = { Icon(Icons.Rounded.Key, contentDescription = null, tint = palette.accent) },
                trailingIcon = {
                    Text(
                        text = if (showKey) "隐藏" else "显示",
                        color = palette.dialogue,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .pressScale(onClick = { showKey = !showKey })
                            .clip(CircleShape)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                },
                singleLine = true,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                colors = theaterOutlinedTextFieldColors(),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            if (!errorMessage.isNullOrBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = errorMessage,
                    color = palette.danger,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
            }

            Spacer(Modifier.height(18.dp))

            Button(
                onClick = connect,
                enabled = !isLoading && PairingFormLogic.canSubmit(urlInput, keyInput),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = palette.inkOnAccent,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        color = palette.inkOnAccent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("正在校验连接…", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                } else {
                    Text("连接并进入书架", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                }
            }
        }
    }
}

@Composable
private fun PairingHeading() {
    val palette = LocalTheaterPalette.current
    // Optical Glass Emblem
    Box(
        modifier = Modifier
            .size(72.dp)
            .theaterOpticalGlass(
                shape = RoundedCornerShape(22.dp),
                fill = palette.accent.copy(alpha = 0.188f),
                borderColor = palette.cardBorderActive,
                topGlint = palette.topGlint,
                glintInset = 14.dp,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.AutoAwesome,
            contentDescription = null,
            tint = palette.dialogue,
            modifier = Modifier.size(34.dp),
        )
    }

    Spacer(Modifier.height(18.dp))
    Text(
        text = "指尖剧场",
        color = palette.ink,
        fontSize = 28.sp,
        fontWeight = FontWeight.SemiBold,
        fontStyle = FontStyle.Normal,
        letterSpacing = 1.6.sp,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        text = "直连 Mac 端 Antigravity 互动小说剧场",
        color = palette.inkSecondary,
        fontSize = 13.5.sp,
        fontStyle = FontStyle.Normal,
    )

    Spacer(Modifier.height(26.dp))
}
