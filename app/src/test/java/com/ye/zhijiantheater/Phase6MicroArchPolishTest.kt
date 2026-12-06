package com.ye.zhijiantheater

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.ui.AppRoute
import com.ye.zhijiantheater.data.network.GatewayIdentityLogic
import com.ye.zhijiantheater.data.local.ConnectionConfig
import com.ye.zhijiantheater.ui.PairingDraft
import com.ye.zhijiantheater.ui.PairingFormLogic
import com.ye.zhijiantheater.ui.PairingScreenLogic
import com.ye.zhijiantheater.ui.SessionState
import com.ye.zhijiantheater.ui.TheaterLoadLogic
import com.ye.zhijiantheater.ui.TheaterUiState
import com.ye.zhijiantheater.ui.screens.reader.ReaderScrollLogic
import com.ye.zhijiantheater.ui.screens.reader.advanceReveal
import com.ye.zhijiantheater.ui.screens.reader.interruptibleScroll
import com.ye.zhijiantheater.ui.screens.reader.revealCaughtUp
import com.ye.zhijiantheater.ui.theme.BubbleStyle
import com.ye.zhijiantheater.ui.theme.TheaterAtmosphere
import com.ye.zhijiantheater.ui.theme.buildTheaterPalette
import com.ye.zhijiantheater.ui.theme.theaterColorScheme
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class Phase6MicroArchPolishTest {
    private val root = listOf(File("src/main/java"), File("app/src/main/java"))
        .first { it.isDirectory }.resolve("com/ye/zhijiantheater")

    private fun source(path: String) = root.resolve(path).readText()

    @Test fun pairingTransitionsReleaseInvalidatedLoads() {
        for (route in listOf(AppRoute.BOOKSHELF, AppRoute.THEATER)) {
            val loading = TheaterUiState(route = route, session = SessionState(theater = TheaterResponse()),
                isLoading = true, isRefreshing = true, isLoadingOlder = true)
            val open = PairingScreenLogic.open(loading)
            assertEquals(AppRoute.PAIRING, open.route)
            assertEquals(route, open.pairingReturnRoute)
            assertSame(loading.session, open.session)
            assertFalse(open.isLoading || open.isRefreshing || open.isLoadingOlder)
            assertSame(open, TheaterLoadLogic.finish(open, 1, 2))
            val close = PairingScreenLogic.close(open.copy(isLoading = true, isRefreshing = true, isLoadingOlder = true), route)
            assertEquals(route, close.route)
            assertNull(close.pairingReturnRoute)
            assertFalse(close.isLoading || close.isRefreshing || close.isLoadingOlder)
        }
        val entry = source("ui/TheaterViewModel.kt").substringAfter("override fun openPairingScreen()")
            .substringBefore("override fun closePairingScreen()")
        assertTrue(Regex("""loadSeq\.incrementAndGet\(\)\s*_state\.update\(PairingScreenLogic::open\)""").containsMatchIn(entry))
        assertFalse("openPairingScreen must not send authenticated /relays before pairing", entry.contains("refreshRelays"))
        val relays = source("ui/TheaterViewModel.kt").substringAfter("override fun refreshRelays()")
            .substringBefore("override fun saveRelayProfile")
        assertTrue(relays.contains("AppRoute.PAIRING") && relays.contains("gateway.ping("))
    }

    @Test fun pairingKeysFollowTheirOriginAndExplicitMissingKeysStayEmpty() {
        val a = ConnectionConfig(primaryUrl = "http://localhost:8788", lanUrl = "https://MAC-A", accessKey = "old")
        val b = "https://mac-b"
        val saved = PairingFormLogic.initialDraft(a, a.primaryUrl, null)
        assertEquals(PairingDraft(a.primaryUrl, "old", true), saved)
        assertEquals(PairingDraft(b, ""), PairingFormLogic.initialDraft(a, b, null))
        assertEquals(PairingDraft(b, "from-link"), PairingFormLogic.initialDraft(a, b, "from-link"))
        for (url in listOf(b, a.primaryUrl)) {
            val state = PairingScreenLogic.prefill(TheaterUiState(), url, null)
            val draft = PairingFormLogic.initialDraft(a, url, state.connection.pendingPairKey)
            assertEquals(PairingDraft(url, ""), draft)
            assertFalse(PairingFormLogic.canSubmit(url, draft.key))
        }
        fun move(draft: PairingDraft, url: String) = PairingFormLogic.changeUrl(a, draft, url)
        val manual = saved.withManualKey("manual")
        assertEquals(PairingDraft(b, ""), move(saved, b))
        assertEquals(PairingDraft(a.lanUrl, ""), move(PairingDraft(b, "new-key"), a.lanUrl))
        assertEquals(saved.copy(url = a.lanUrl), move(manual, a.lanUrl))
        assertEquals(saved.copy(url = "${saved.url}/path"), move(saved, "${saved.url}/path"))
        assertEquals(PairingDraft("$b/path", "manual"), move(PairingDraft(b, "manual"), "$b/path"))
        assertFalse(manual.keyFromSavedConfig)
        assertFalse(PairingFormLogic.canSubmit("  ", "manual"))
    }

    @Test fun motionObserverBelongsToTheScreenAndGradientsBelongToTheCache() {
        val motion = source("ui/components/ProseActionMotion.kt")
        val leaf = motion.substringAfter("fun rememberProseMotionEnabled()").substringBefore("@Composable")
        assertTrue(leaf.contains("LocalInspectionMode.current"))
        assertTrue(leaf.contains("LocalResolvedProseMotionEnabled.current"))
        assertFalse(leaf.contains("observeSystemMotionEnabled"))
        val screen = source("ui/screens/TheaterScreen.kt")
        assertEquals(1, Regex("""\bProvideProseActionMotion\(""").findAll(screen).count())
        val uiSources = root.resolve("ui").walkTopDown().filter { it.extension == "kt" }.map { it.readText() }.toList()
        assertEquals(1, uiSources.sumOf { Regex("""\.registerContentObserver\(""").findAll(it).count() })
        assertEquals(2, uiSources.sumOf { Regex("""\bProvideProseActionMotion\(""").findAll(it).count() }) // declaration + root
        assertTrue(motion.contains("resolver.unregisterContentObserver(observer)"))
        val quote = motion.substringAfter("fun QuoteNarrationParagraph(").substringBefore("fun ActionParagraph(")
        assertFalse(quote.contains(".drawBehind"))
        assertTrue(quote.contains(".drawWithCache {"))
        val cache = quote.substringAfter(".drawWithCache {").substringBefore("onDrawBehind {")
        for (kind in listOf("horizontalGradient", "radialGradient", "verticalGradient")) {
            assertTrue(kind, cache.contains("Brush.$kind"))
        }
        assertTrue(quote.contains("onDrawBehind {"))
        assertFalse(quote.substringAfter("onDrawBehind {").contains("Brush."))
    }

    @Test fun jumpWaitsForIdleAndRetriesOnlyOnceAfterAFrame() = runTest {
        var busy = true
        var frames = 0
        var attempts = 0
        suspend fun attempt(successAt: Int, onFrame: () -> Unit = {}): Boolean =
            ReaderScrollLogic.completeJump(4, { busy }, { frames++; onFrame() }) {
                assertEquals(4, it)
                ++attempts == successAt
            }
        assertFalse(attempt(1))
        assertEquals(0, attempts)
        busy = false
        assertTrue(attempt(2))
        assertEquals(1, frames)
        assertEquals(2, attempts)
        attempts = 0
        assertFalse(attempt(3))
        assertEquals(2, attempts)
        attempts = 0
        assertFalse(attempt(2) { busy = true })
        assertEquals(1, attempts)
        assertFalse(ReaderScrollLogic.completeJump(-1, { busy }, {}) { fail(); false })
        busy = false
        assertTrue(ReaderScrollLogic.completeJump(-1, { busy }, {}) { fail(); false })
        val effect = source("ui/screens/reader/ReaderSessionEffects.kt")
        assertTrue(effect.contains("snapshotFlow { scroll.busy }.first"))
        assertTrue(source("ui/screens/reader/ReaderScrollController.kt").contains("dragging || listState.isScrollInProgress"))
    }

    @Test fun completionIntentsAndCoverKeysCarryTheGatewayAcrossWindows() {
        val activity = source("MainActivity.kt").substringAfter("private fun handleIncomingIntent")
        assertTrue(activity.indexOf("val gatewayId = intent.getStringExtra") in 0 until activity.indexOf("clearIncomingIntent(intent)"))
        assertTrue(activity.contains("vm.openNotification(projectId, sessionId, gatewayId)"))
        val vm = source("ui/TheaterViewModel.kt")
        assertTrue(vm.contains("GenerationMonitorService.cancelCompletionNotification(app)"))
        val open = vm.substringAfter("fun openNotification").substringBefore("openNovel(projectId, sessionId)")
        assertTrue(open.contains("GatewayIdentityLogic.acceptsNotification(gatewayId, gateway.pinnedGatewayId.value)"))
        assertTrue(open.contains("showToast(\"该通知已失效或来自另一台 Mac，已忽略\")"))
        assertFalse(GatewayIdentityLogic.acceptsNotification(null, "b"))
        assertFalse(GatewayIdentityLogic.acceptsNotification("", "b"))
        assertTrue(GatewayIdentityLogic.acceptsNotification(null, ""))
        assertTrue(GatewayIdentityLogic.acceptsNotification(" a ", " a "))
        assertTrue(GatewayIdentityLogic.acceptsNotification("a", "a"))
        assertFalse(GatewayIdentityLogic.acceptsNotification("a", "b"))
        assertFalse(GatewayIdentityLogic.acceptsNotification("a", ""))
        val service = source("service/GenerationMonitorService.kt")
        assertTrue(service.contains("putExtra(EXTRA_GATEWAY_ID, gatewayId)"))
        val shelf = source("ui/screens/BookshelfScreen.kt")
        assertTrue(shelf.contains("val gatewayId = state.connection.config.gatewayId"))
        for (prefix in listOf("continue", "novel")) {
            assertTrue(shelf.contains("$prefix:\${gatewayId.length}:\$gatewayId:"))
        }
        assertFalse(source("util/TheaterDocuments.kt").contains("ClipData.newUri"))
    }

    @Test fun disposingTheScrollOwnerStillCancelsThePositionOperation() = runTest {
        val entered = CompletableDeferred<Unit>()
        val owner = launch {
            interruptibleScroll { entered.complete(Unit); awaitCancellation() }
            fail("disposed owner resumed")
        }
        entered.await()
        owner.cancelAndJoin()
        assertTrue(owner.isCancelled)
    }

    @Test fun revealSleepsAtSafeBoundariesAndResumesForNewText() {
        assertTrue(revealCaughtUp("", 0f, 0))
        assertFalse(revealCaughtUp("甲", 0.999f, 0))
        assertEquals(1f, advanceReveal(0.999f, 1, 1f / 120), 0f)
        val split = "甲\uD83D"
        assertTrue(revealCaughtUp(split, 2f, 1))
        assertFalse(revealCaughtUp("甲乙", 2f, 1))
        assertFalse(revealCaughtUp("甲😀", 2f, 1))
        assertTrue(advanceReveal(2f, 3, 1f / 120) in 2.01f..2.5f)
        assertEquals(1f, advanceReveal(3f, 1, 1f / 120), 0f)
        assertTrue(revealCaughtUp("甲😀", 3f, 3))
        val loop = source("ui/screens/reader/StreamingTurnBubble.kt").substringAfter("while (isActive)")
        val idle = loop.substringBefore("withFrameNanos")
        assertTrue(idle.contains("if (revealCaughtUp("))
        assertTrue(Regex("""snapshotFlow\s*\{ latestText.length }.first\s*\{ it != currentLen }\s*prevNanos = 0L\s*continue""")
            .containsMatchIn(idle))
    }

    @Test fun timelineRecordsStreamingOnlyAfterCompositionCommits() {
        val timeline = source("ui/screens/reader/ReaderTimelineList.kt")
        assertTrue(timeline.contains("val wasStreaming = streamTracker[0]"))
        val writes = Regex("""streamTracker\[0]\s*=""")
        assertEquals(1, writes.findAll(timeline).count())
        assertTrue(Regex("""SideEffect\s*\{\s*streamTracker\[0]\s*=\s*data.isStreamingVisibleHere\s*}""").containsMatchIn(timeline))
    }

    @Test fun allMaterialSchemesExplicitlySupplyReadableRoles() {
        fun contrast(a: Color, b: Color): Float {
            val x = a.luminance()
            val y = b.luminance()
            return (maxOf(x, y) + 0.05f) / (minOf(x, y) + 0.05f)
        }
        for (atmosphere in TheaterAtmosphere.entries) for (night in listOf(false, true)) {
            val palette = buildTheaterPalette(BubbleStyle.CRYSTAL, false, night, atmosphere = atmosphere)
            val scheme = theaterColorScheme(palette)
            assertEquals(palette.material.onTertiary, scheme.onTertiary)
            assertEquals(palette.material.errorContainer, scheme.errorContainer)
            assertEquals(palette.material.onErrorContainer, scheme.onErrorContainer)
            assertEquals(palette.material.surfaceBright, scheme.surfaceBright)
            assertEquals(palette.material.surfaceDim, scheme.surfaceDim)
            assertTrue("$atmosphere night=$night tertiary", contrast(scheme.onTertiary, scheme.tertiary) >= 4.5f)
            assertTrue("$atmosphere night=$night error", contrast(scheme.onErrorContainer, scheme.errorContainer) >= 4.5f)
            assertTrue(scheme.surfaceBright.luminance() > scheme.surface.luminance())
            assertTrue(scheme.surfaceDim.luminance() <= scheme.surface.luminance())
        }
    }

    @Test fun coordinatorsServicesAndNetworkNeverCatchThrowable() {
        val broadCatch = Regex("""\bcatch\s*\(\s*\w+\s*:\s*(?:(?:kotlin|java\.lang)\.)?Throwable\s*\)""")
        for (dir in listOf("ui", "service", "data/network")) {
            root.resolve(dir).walkTopDown().filter { it.extension == "kt" }.forEach {
                assertFalse(it.path, broadCatch.containsMatchIn(it.readText()))
            }
        }
    }
}
