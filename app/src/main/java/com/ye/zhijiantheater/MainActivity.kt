package com.ye.zhijiantheater

import com.ye.zhijiantheater.ui.theme.TheaterAtmosphere
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ye.zhijiantheater.service.GenerationMonitorService
import com.ye.zhijiantheater.ui.AppRoute
import com.ye.zhijiantheater.ui.TheaterViewModel
import com.ye.zhijiantheater.ui.TheaterUiState
import androidx.compose.runtime.CompositionLocalProvider
import com.ye.zhijiantheater.ui.components.LocalDisguiseActive
import com.ye.zhijiantheater.ui.components.LocalDisguiseGesture
import com.ye.zhijiantheater.ui.components.rememberProseMotionEnabled
import com.ye.zhijiantheater.ui.components.twoFingerSwipeDownDisguise
import com.ye.zhijiantheater.ui.components.EyecareOverlay
import com.ye.zhijiantheater.ui.components.relay.dispatchTo
import com.ye.zhijiantheater.ui.screens.home.*
import com.ye.zhijiantheater.ui.screens.studyActions
import com.ye.zhijiantheater.ui.screens.diagnosticExportAction
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import com.ye.zhijiantheater.ui.screens.BookshelfScreen
import com.ye.zhijiantheater.ui.screens.DisguiseMemoOverlay
import com.ye.zhijiantheater.data.workspace.AppEdition
import com.ye.zhijiantheater.ui.SheetState
import com.ye.zhijiantheater.ui.screens.PairingScreen
import com.ye.zhijiantheater.ui.screens.pairing.PairingAction
import com.ye.zhijiantheater.ui.screens.TheaterScreen
import com.ye.zhijiantheater.ui.screens.TheaterSheetsHost
import com.ye.zhijiantheater.ui.screens.sheets.CardImportSourceSheet
import com.ye.zhijiantheater.ui.screens.reader.LocalSystemBarDarkOverride
import com.ye.zhijiantheater.ui.theme.BubbleStyle
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette
import com.ye.zhijiantheater.ui.theme.TheaterMotion
import com.ye.zhijiantheater.ui.theme.ZhijianTheaterTheme

class MainActivity : ComponentActivity() {

    private val vm: TheaterViewModel by viewModels()

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* User choice honored gracefully */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        requestHighRefreshRate()

        requestNotificationPermissionIfNeeded()
        vm.initialize()
        if (IntentLaunchLogic.shouldConsume(savedInstanceState != null, intent.flags)) {
            handleIncomingIntent(intent)
        } else {
            clearIncomingIntent(intent)
        }

        renderContent()
    }

    private fun renderContent() {
        setContent {
            val state by vm.state.collectAsStateWithLifecycle()

            // Bind screen wake-lock flag reactively to user preference
            LaunchedEffect(state.connection.config.wakeLock) {
                if (state.connection.config.wakeLock) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            AppBackHandler(state)

            val bubbleStyle = BubbleStyle.fromId(state.session.theater?.prefs?.bubbleStyle)
            val hasBg = state.session.theater?.bgEnabled == true && !state.session.theater?.bgImageUrl.isNullOrBlank()

            ZhijianTheaterTheme(
                bubbleStyle = bubbleStyle,
                hasBg = hasBg,
                nightDim = state.isNightDimEffective,
                storyTimePeriod = state.storyTimePeriod,
                atmosphere = TheaterAtmosphere.fromId(state.connection.config.atmosphereId),
            ) {
                val palette = LocalTheaterPalette.current
                var stageBarDarkOverride by remember { mutableStateOf<Boolean?>(null) }
                val useDarkBars = state.reader.isDisguised || state.reader.lightboxItems.isNotEmpty() ||
                    (stageBarDarkOverride ?: palette.isDark)
                LaunchedEffect(useDarkBars) {
                    val style = if (useDarkBars) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    }
                    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                }
                val gestureEnabled = state.route in setOf(AppRoute.BOOKSHELF, AppRoute.THEATER) &&
                    !state.reader.isDisguised && state.reader.lightboxItems.isEmpty()
                val disguise: (() -> Unit)? = if (gestureEnabled) ({ vm.toggleDisguise(true) }) else null
                CompositionLocalProvider(
                    LocalDisguiseGesture provides disguise,
                    LocalDisguiseActive provides state.reader.isDisguised,
                    LocalSystemBarDarkOverride provides { stageBarDarkOverride = it },
                ) {
                    Box(modifier = Modifier.fillMaxSize().twoFingerSwipeDownDisguise().background(palette.bg)) {
                        RouteContent(state)

                        // Global Warm Eyecare Veil (touch-through)
                        EyecareOverlay(level = state.connection.config.eyecareLevel)

                        // Global Floating Optical Glass Toast
                        AnimatedVisibility(
                            visible = !state.toastMessage.isNullOrBlank() && !state.reader.isDisguised,
                            enter = fadeIn() + slideInVertically { -it / 2 },
                            exit = fadeOut() + slideOutVertically { -it / 2 },
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .statusBarsPadding()
                                .padding(top = 56.dp, start = 24.dp, end = 24.dp),
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = palette.toastBg,
                                shadowElevation = 8.dp,
                            ) {
                                Text(
                                    text = state.toastMessage.orEmpty(),
                                    color = palette.toastInk,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
                                )
                            }
                        }

                        // Instant Boss-Key Disguise Overlay
                        AnimatedVisibility(
                            visible = state.reader.isDisguised,
                            enter = fadeIn(),
                            exit = fadeOut(),
                        ) {
                            DisguiseMemoOverlay(onRestore = { vm.toggleDisguise(false) })
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun RouteContent(state: TheaterUiState) {
        val palette = LocalTheaterPalette.current
        val homeHolder = rememberSaveableStateHolder()
        val motionEnabled = rememberProseMotionEnabled()
        AnimatedContent(
            targetState = state.route,
            transitionSpec = {
                if (!motionEnabled) {
                    fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                } else if (initialState == AppRoute.BOOKSHELF && targetState == AppRoute.THEATER) {
                    (slideInHorizontally(TheaterMotion.transitionSpring()) { it / 6 } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(TheaterMotion.transitionSpring()) { -it / 12 } + fadeOut(tween(140)))
                } else if (initialState == AppRoute.THEATER && targetState == AppRoute.BOOKSHELF) {
                    (slideInHorizontally(TheaterMotion.transitionSpring()) { -it / 12 } + fadeIn(tween(170))) togetherWith
                        (slideOutHorizontally(TheaterMotion.transitionSpring()) { it / 5 } + fadeOut(tween(150)))
                } else {
                    fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                }
            },
            label = "appRouteTransition",
        ) { activeRoute ->
            when (activeRoute) {
                AppRoute.SPLASH -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(palette.bgTop, palette.bg, palette.bgBottom)
                                )
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "指尖剧场",
                                color = palette.ink,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 2.sp,
                            )
                            Spacer(Modifier.height(16.dp))
                            CircularProgressIndicator(color = palette.accent, strokeWidth = 2.2.dp)
                        }
                    }
                }
                AppRoute.PAIRING -> {
                    val backLabel = when (state.pairingReturnRoute) {
                        AppRoute.THEATER -> "返回剧场"
                        AppRoute.BOOKSHELF -> "返回书架"
                        else -> "返回"
                    }
                    PairingScreen(
                        connection = state.connection,
                        relay = state.relay,
                        isLoading = state.isLoading,
                        errorMessage = state.errorMessage,
                        backLabel = backLabel.takeIf { state.canNavigateBackFromPairing },
                        onPairingAction = { action ->
                            when (action) {
                                is PairingAction.Connect -> vm.pairAndConnect(action.url, action.accessKey, action.keyFromSavedConfig)
                                PairingAction.EnterLocal -> vm.enterLocalWorkspace()
                                PairingAction.ReprobeUsb -> vm.probeUsbQuick()
                                PairingAction.Back -> vm.closePairingScreen()
                            }
                        },
                        onRelayAction = { it.dispatchTo(vm) },
                    )
                }
                AppRoute.BOOKSHELF -> {
                    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                        uri?.let(vm.studyVault::inspectCard)
                    }
                    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
                        uri?.let(vm.studyVault::inspectCard)
                    }
                    var showImportSource by rememberSaveable { mutableStateOf(false) }
                    LaunchedEffect(state.reader.isDisguised) {
                        if (state.reader.isDisguised) showImportSource = false
                    }
                    homeHolder.SaveableStateProvider("home") {
                        val session = state.session
                        val reply = session.theater?.takeIf {
                            it.canSend && !it.isGenerating && it.messages.lastOrNull()?.role == "assistant"
                        }
                        BookshelfScreen(
                            HomeState(state.connection, state.relay, state.isLoading, state.errorMessage,
                                state.reader.isDisguised || state.reader.sheet != SheetState.None || showImportSource,
                                state.reader.renderingKeepsake,
                                session.activeStream.takeIf { it.active }?.projectId, reply?.project?.id),
                            HomeActions(
                                openBook = { vm.openNovel(it.id) }, resume = vm::continueLastReading,
                                importCard = { showImportSource = true }, openCardForge = vm.cardForge::open,
                                resolveUrl = vm::resolveImageUrl,
                                toast = vm::showToast, exportCard = vm::exportColophonToAlbum, vault = vm.studyVault,
                                gallery = vm.gallery, imageRelay = vm.imageRelay, playerPersonas = vm.playerPersonas,
                                settings = vm.studyActions(diagnosticExportAction(state.connection.config.gatewayId, vm::showToast)),
                                engine = EngineActions(vm::selectModel, {
                                    vm.refreshRelays()
                                    vm.refreshUsageLedger()
                                    if (AppEdition.allowMacGateway && !state.connection.isLocalWorkspace) vm.refreshQuota(false)
                                }, { it.dispatchTo(vm) }, vm::updateRelayEffort),
                                setAtmosphere = vm::setAtmosphere, setMotion = vm::toggleActionMotion,
                            ),
                        )
                    }
                    CardImportSourceSheet(
                        visible = showImportSource && !state.reader.isDisguised,
                        onDismiss = { showImportSource = false },
                        onPickPhoto = {
                            showImportSource = false
                            val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.SingleMimeType("image/png"))
                            runCatching { photoPicker.launch(request) }
                                .onFailure { vm.showToast("当前系统暂不支持相册选图，请改用本机文件导入") }
                        },
                        onPickFile = {
                            showImportSource = false
                            runCatching { filePicker.launch(arrayOf("*/*")) }
                                .onFailure { vm.showToast("无法打开本机文件选择器") }
                        },
                        onOpenCardForge = {
                            showImportSource = false
                            vm.cardForge.open()
                        },
                    )
                }
                AppRoute.THEATER -> TheaterScreen(state = state, vm = vm)
            }
        }
        if (state.route in setOf(AppRoute.BOOKSHELF, AppRoute.THEATER)) {
            TheaterSheetsHost(state = state, vm = vm)
        }
    }

    @Composable
    private fun AppBackHandler(state: TheaterUiState) {
    // Predictable layered back navigation hierarchy
    BackHandler(
        enabled = state.reader.isDisguised ||
            state.reader.textSelectorMessage != null ||
            state.reader.lightboxItems.isNotEmpty() ||
            state.reader.sheet != SheetState.None ||
            state.reader.isPeekMode ||
            state.reader.isSearchActive ||
            state.reader.showActionDock ||
            state.reader.isFocusMode ||
            state.route == AppRoute.THEATER ||
            (state.route == AppRoute.PAIRING && state.canNavigateBackFromPairing)
    ) {
        when {
            state.reader.isDisguised -> vm.toggleDisguise(false)
            state.reader.textSelectorMessage != null -> vm.closeTextSelector()
            state.reader.lightboxItems.isNotEmpty() -> vm.closeLightbox()
            state.reader.sheet != SheetState.None -> vm.sheetStack.back()
            state.reader.isPeekMode -> vm.togglePeekMode(false)
            state.reader.isSearchActive -> vm.closeSearch()
            state.reader.showActionDock -> vm.closeActionDock()
            state.reader.isFocusMode -> vm.toggleFocusMode(false)
            state.route == AppRoute.PAIRING && state.canNavigateBackFromPairing -> vm.closePairingScreen()
            state.route == AppRoute.THEATER -> vm.goBackToBookshelf()
        }
    }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        ZhijianApp.isAppForeground.set(true)
        vm.onAppResumed()
    }

    override fun onStop() {
        ZhijianApp.isAppForeground.set(false)
        vm.onAppBackgrounded()
        super.onStop()
    }

    private fun handleIncomingIntent(intent: Intent) {
        val data = intent.data
        val projectId = intent.getStringExtra(GenerationMonitorService.EXTRA_PROJECT_ID)
        val sessionId = intent.getStringExtra(GenerationMonitorService.EXTRA_SESSION_ID)
        val gatewayId = intent.getStringExtra(GenerationMonitorService.EXTRA_GATEWAY_ID)
        clearIncomingIntent(intent)
        if (AppEdition.allowMacGateway && data != null && data.scheme == "zhijiantheater" && data.host == "pair") {
            vm.handlePairDeepLink(data.getQueryParameter("url"), data.getQueryParameter("key"))
        } else if (!projectId.isNullOrBlank()) {
            vm.openNotification(projectId, sessionId, gatewayId)
        }
    }

    private fun clearIncomingIntent(intent: Intent) {
        intent.data = null
        intent.removeExtra(GenerationMonitorService.EXTRA_GATEWAY_ID)
        intent.removeExtra(GenerationMonitorService.EXTRA_PROJECT_ID)
        intent.removeExtra(GenerationMonitorService.EXTRA_SESSION_ID)
    }

    private fun requestHighRefreshRate() {
        val currentDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        }
        val active = currentDisplay?.mode ?: return
        val bestMode = IntentLaunchLogic.bestRefreshMode(
            currentDisplay.supportedModes.toList(),
            active.physicalWidth,
            active.physicalHeight,
            dimensions = { it.physicalWidth to it.physicalHeight },
            refreshRate = { it.refreshRate },
        ) ?: return
        window.attributes = window.attributes.apply {
            preferredDisplayModeId = bestMode.modeId
            preferredRefreshRate = bestMode.refreshRate
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
