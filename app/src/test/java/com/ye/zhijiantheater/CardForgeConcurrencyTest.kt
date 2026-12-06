package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.cardforge.CardForgeEngine
import com.ye.zhijiantheater.data.cardforge.ForgeCardCommitter
import com.ye.zhijiantheater.data.cardforge.ForgeImageExecutor
import com.ye.zhijiantheater.data.cardforge.ForgeTextExecutor
import com.ye.zhijiantheater.data.cardimport.CardImageRole
import com.ye.zhijiantheater.data.cardimport.CardImageSanitizer
import com.ye.zhijiantheater.data.cardimport.CardImportLimits
import com.ye.zhijiantheater.data.cardimport.CardImportPreview
import com.ye.zhijiantheater.data.local.ConnectionConfig
import com.ye.zhijiantheater.data.local.VaultNovelEntity
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.ui.ByokWizardSessionTracker
import com.ye.zhijiantheater.ui.CardForgeBusyTask
import com.ye.zhijiantheater.ui.CardForgeController
import com.ye.zhijiantheater.ui.CardForgeStep
import com.ye.zhijiantheater.ui.ConnectionState
import com.ye.zhijiantheater.ui.ReaderState
import com.ye.zhijiantheater.ui.RelayState
import com.ye.zhijiantheater.ui.SheetStackLogic
import com.ye.zhijiantheater.ui.SheetState
import com.ye.zhijiantheater.ui.TheaterUiState
import com.ye.zhijiantheater.ui.applySavedByokProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class CardForgeConcurrencyTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val relays = listOf(
        RelayProfile(id = "p1", name = "主力站", enabled = true, defaultModel = "claude-sonnet", models = listOf("claude-sonnet")),
    )

    @Test
    fun cancelledImageSanitizerCannotUnlockInFlightCommitOrCauseDuplicateCommit() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val enteredSlowSanitize = CountDownLatch(1)
        val releaseSlowSanitize = CountDownLatch(1)
        val oldSanitizeExited = CountDownLatch(1)
        val commitEntered = CompletableDeferred<Unit>()
        val releaseCommit = CompletableDeferred<Unit>()
        val commitCount = AtomicInteger(0)
        var blockNextSanitize = false

        val sanitizer = object : CardImageSanitizer {
            override fun sanitize(source: File, output: File, role: CardImageRole, limits: CardImportLimits) {
                if (blockNextSanitize) {
                    try {
                        enteredSlowSanitize.countDown()
                        releaseSlowSanitize.await(3, TimeUnit.SECONDS)
                        output.writeBytes(source.readBytes())
                    } finally {
                        oldSanitizeExited.countDown()
                    }
                    return
                }
                output.writeBytes(source.readBytes())
            }
        }
        val engine = CardForgeEngine(
            stagingRoot = tempFolder.newFolder("forge-p1-1"),
            textExecutor = StaticTextExecutor(storyCardJson("故事A", "许知宁")),
            imageExecutor = ForgeImageExecutor { _, _, _ -> byteArrayOf(7, 8, 9) },
            committer = object : ForgeCardCommitter {
                override suspend fun commit(preview: CardImportPreview, ownerKey: String, selectedGreetingIndex: Int): VaultNovelEntity {
                    commitCount.incrementAndGet()
                    commitEntered.complete(Unit)
                    releaseCommit.await()
                    return novelEntity("b1", preview.card.bookTitle)
                }
            },
            onCommitted = {},
            sanitizer = sanitizer,
        )
        val controller = newController(scope, engine)
        try {
            controller.updateBrief { it.copy(premise = "故事A灵感") }
            controller.generateCard(useOutline = false)
            awaitIdle(controller)
            controller.generateImage(CardImageRole.COVER)
            awaitIdle(controller)

            blockNextSanitize = true
            controller.generateImage(CardImageRole.AVATAR)
            assertTrue(enteredSlowSanitize.await(3, TimeUnit.SECONDS))

            controller.cancelActiveTask()
            assertNull(controller.uiState.value.busyTask)

            controller.commit(openImmediately = true)
            withTimeout(3_000) { commitEntered.await() }
            assertEquals(CardForgeBusyTask.COMMIT, controller.uiState.value.busyTask)

            releaseSlowSanitize.countDown()
            assertTrue(oldSanitizeExited.await(3, TimeUnit.SECONDS))
            assertEquals(CardForgeBusyTask.COMMIT, controller.uiState.value.busyTask)

            controller.commit(openImmediately = true)
            releaseCommit.complete(Unit)
            awaitIdle(controller)
            assertEquals(1, commitCount.get())
        } finally {
            releaseSlowSanitize.countDown()
            releaseCommit.complete(Unit)
            scope.cancel()
        }
    }

    @Test
    fun clearDuringInFlightCommitPreservesAssetsUntilCommitFinishesAndSilencesUiCallbacks() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val beforeRead = CompletableDeferred<Unit>()
        val proceedCommit = CompletableDeferred<Unit>()
        val commitFinished = CompletableDeferred<Unit>()
        var committedAssetCount = 0
        var uiCallbacksAfterClear = 0
        var clearTriggered = false

        val stagingRoot = tempFolder.newFolder("forge-p1-2")
        val engine = CardForgeEngine(
            stagingRoot = stagingRoot,
            textExecutor = StaticTextExecutor(storyCardJson("故事A", "许知宁")),
            imageExecutor = ForgeImageExecutor { _, _, _ -> byteArrayOf(11, 22, 33) },
            committer = object : ForgeCardCommitter {
                override suspend fun commit(preview: CardImportPreview, ownerKey: String, selectedGreetingIndex: Int): VaultNovelEntity {
                    committedAssetCount = preview.assets.count { it.sanitized.exists() }
                    commitFinished.complete(Unit)
                    return novelEntity("b2", preview.card.bookTitle)
                }
            },
            onCommitted = {},
            sanitizer = SimpleCopySanitizer,
        )
        val controller = CardForgeController(
            scope = scope,
            engine = engine,
            currentState = { defaultState() },
            resolveOwnerKey = { "local-owner" },
            ensureLocalForCommit = {
                beforeRead.complete(Unit)
                proceedCommit.await()
                "local-owner"
            },
            openSheet = { if (clearTriggered) uiCallbacksAfterClear++ },
            onBookCommitted = { if (clearTriggered) uiCallbacksAfterClear++ },
            toast = { if (clearTriggered) uiCallbacksAfterClear++ },
            openInputStream = { null },
            refreshImageRelay = {},
        )
        try {
            controller.updateBrief { it.copy(premise = "故事A灵感") }
            controller.generateCard(useOutline = false)
            awaitIdle(controller)
            controller.generateImage(CardImageRole.COVER)
            awaitIdle(controller)

            val sessionDir = controller.uiState.value.sessionStagingDir
            val coverFile = controller.uiState.value.assets[CardImageRole.COVER]?.sanitized
            assertNotNull(sessionDir)
            assertTrue(coverFile?.exists() == true)

            controller.commit(openImmediately = true)
            withTimeout(3_000) { beforeRead.await() }

            clearTriggered = true
            controller.clear()
            assertTrue("clear() must not delete cover file before in-flight commit reads it", coverFile?.exists() == true)

            proceedCommit.complete(Unit)
            withTimeout(3_000) { commitFinished.await() }
            Thread.sleep(100)

            assertEquals(2, committedAssetCount)
            assertEquals(0, uiCallbacksAfterClear)
            assertFalse("session dir should be cleaned after commit finishes", sessionDir?.exists() == true)
        } finally {
            proceedCommit.complete(Unit)
            scope.cancel()
        }
    }

    @Test
    fun freshStoryGenerationClearsStaleOutlineAndAssetsWhileRevisionAndFailureKeepThem() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var failNext = false
        var outlineCalls = 0
        var activeTitle = "故事A"
        val receivedUserPrompts = mutableListOf<String>()

        val textExecutor = object : ForgeTextExecutor {
            override suspend fun complete(
                ownerKey: String,
                modelSelection: String,
                systemPrompt: String,
                userPrompt: String,
                maxTokens: Int,
                reasoningEffort: String?,
            ): String {
                receivedUserPrompts += userPrompt
                if (failNext) throw IOException("模拟网络失败")
                return if (systemPrompt.contains("拟一份可供玩家确认或修改的大纲")) {
                    outlineCalls++
                    if (outlineCalls == 1) storyOutlineJson("故事A", listOf("旧标签一", "旧标签二"))
                    else storyOutlineJson("故事A", listOf("新标签甲", "新标签乙"))
                } else {
                    storyCardJson(activeTitle, if (activeTitle == "故事A") "许知宁" else "林砚舟")
                }
            }
        }
        val engine = CardForgeEngine(
            stagingRoot = tempFolder.newFolder("forge-p1-3"),
            textExecutor = textExecutor,
            imageExecutor = ForgeImageExecutor { _, _, _ -> byteArrayOf(3, 4, 5) },
            committer = object : ForgeCardCommitter {
                override suspend fun commit(preview: CardImportPreview, ownerKey: String, selectedGreetingIndex: Int): VaultNovelEntity =
                    novelEntity("b3", preview.card.bookTitle)
            },
            onCommitted = {},
            sanitizer = SimpleCopySanitizer,
        )
        val controller = newController(scope, engine)
        try {
            controller.updateBrief { it.copy(premise = "故事A灵感") }
            controller.generateOutline()
            awaitIdle(controller)
            val rev1 = controller.uiState.value.outlineRevision
            controller.updateOutline { it.copy(tagline = "手动微调不改外部版本") }
            assertEquals(rev1, controller.uiState.value.outlineRevision)

            controller.generateOutline("换两个同等数量的标签")
            awaitIdle(controller)
            assertEquals(rev1 + 1L, controller.uiState.value.outlineRevision)
            assertEquals(listOf("新标签甲", "新标签乙"), controller.uiState.value.outline?.tags)

            controller.generateCard(useOutline = true)
            awaitIdle(controller)
            controller.generateImage(CardImageRole.COVER)
            awaitIdle(controller)
            assertEquals(2, controller.uiState.value.assets.size)

            controller.goToStep(CardForgeStep.BRIEF)
            controller.updateBrief { it.copy(premise = "全新故事B") }
            failNext = true
            controller.generateCard(useOutline = false)
            awaitIdle(controller)
            assertNotNull(controller.uiState.value.outline)
            assertEquals(2, controller.uiState.value.assets.size)
            assertEquals("故事A", controller.uiState.value.draft?.bookTitle)

            failNext = false
            activeTitle = "故事B"
            controller.generateCard(useOutline = false)
            awaitIdle(controller)
            assertNull(controller.uiState.value.outline)
            assertTrue(controller.uiState.value.assets.isEmpty())
            assertEquals("故事B", controller.uiState.value.draft?.bookTitle)

            controller.generateImage(CardImageRole.COVER)
            awaitIdle(controller)
            val storyBCover = controller.uiState.value.assets[CardImageRole.COVER]?.sanitized
            assertTrue(storyBCover?.exists() == true)

            receivedUserPrompts.clear()
            controller.generateCard(useOutline = false, revisionNote = "语气更松弛些")
            awaitIdle(controller)
            assertFalse(receivedUserPrompts.last().contains("\"outline\""))
            assertEquals(storyBCover, controller.uiState.value.assets[CardImageRole.COVER]?.sanitized)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun byokSaveFromCardForgeReturnsToForgeWithoutOverwritingGlobalModel() = runBlocking {
        val state = MutableStateFlow(
            TheaterUiState(
                connection = ConnectionState(config = ConnectionConfig(selectedModel = "relay:p1:claude-sonnet")),
                relay = RelayState(relays = relays),
                reader = SheetStackLogic.open(SheetStackLogic.open(ReaderState(), SheetState.CardForge), SheetState.ByokWizard),
            ),
        )
        val newProfile = RelayProfile(id = "p2", name = "新通道", enabled = true, defaultModel = "gpt-5", models = listOf("gpt-5"))
        var boundModel: String? = null
        var closedAll = false
        var wizardClosed = false
        var savedCallback = false

        applySavedByokProvider(
            state = state,
            fromCardForge = SheetStackLogic.isLaunchedFromCardForge(state.value.reader),
            wizardStillForeground = true,
            saved = newProfile,
            profiles = relays + newProfile,
            bindGlobalModel = { boundModel = it },
            closeByokWizard = { wizardClosed = true },
            closeSheet = { closedAll = true },
            showToast = {},
            onSaved = { savedCallback = true },
        )

        assertNull(boundModel)
        assertFalse(closedAll)
        assertTrue(wizardClosed)
        assertTrue(savedCallback)
        assertEquals(SheetState.CardForge, state.value.reader.sheet)
        assertTrue(state.value.reader.sheetBackStack.isEmpty())
        assertEquals("relay:p1:claude-sonnet", state.value.connection.config.selectedModel)
        assertEquals(2, state.value.relay.relays.size)
    }

    @Test
    fun byokSaveAfterUserAlreadyReturnedToForgeDoesNotCloseCardForge() = runBlocking {
        val openedWizard = SheetStackLogic.open(SheetStackLogic.open(ReaderState(), SheetState.CardForge), SheetState.ByokWizard)
        val fromCardForge = SheetStackLogic.isLaunchedFromCardForge(openedWizard)
        val alreadyBack = SheetStackLogic.back(openedWizard)
        val state = MutableStateFlow(
            TheaterUiState(
                connection = ConnectionState(config = ConnectionConfig(selectedModel = "relay:p1:claude-sonnet")),
                relay = RelayState(relays = relays),
                reader = alreadyBack,
            ),
        )
        val newProfile = RelayProfile(id = "p2", name = "新通道", enabled = true, defaultModel = "gpt-5", models = listOf("gpt-5"))
        var boundModel: String? = null
        var wizardClosed = false

        applySavedByokProvider(
            state = state,
            fromCardForge = fromCardForge,
            wizardStillForeground = state.value.reader.sheet == SheetState.ByokWizard,
            saved = newProfile,
            profiles = relays + newProfile,
            bindGlobalModel = { boundModel = it },
            closeByokWizard = { wizardClosed = true },
            closeSheet = { error("must not close sheet") },
            showToast = {},
            onSaved = {},
        )

        assertNull(boundModel)
        assertFalse(wizardClosed)
        assertEquals(SheetState.CardForge, state.value.reader.sheet)
        assertEquals("relay:p1:claude-sonnet", state.value.connection.config.selectedModel)
        assertEquals(2, state.value.relay.relays.size)
    }

    @Test
    fun byokWizardALateSaveCannotOverwriteWizardBProviderCredential() {
        val tracker = ByokWizardSessionTracker()
        tracker.beginSession()
        val submissionA = tracker.captureSubmission()
        assertNull(submissionA.providerId)

        // User navigates back to CardForge and opens a second wizard B before A finishes saving.
        tracker.endSession()
        tracker.beginSession()

        // A's async save completes late and tries to record its newly created ID.
        assertFalse(tracker.recordSavedIfCurrent(submissionA.token, "relay_A"))
        assertFalse(tracker.isCurrent(submissionA.token))

        // Wizard B submits its own new provider; it must create a separate credential (providerId == null).
        val submissionB = tracker.captureSubmission()
        assertNull(submissionB.providerId)
        assertTrue(tracker.recordSavedIfCurrent(submissionB.token, "relay_B"))
        assertEquals("relay_B", tracker.captureSubmission().providerId)
    }

    @Test
    fun commitCancelledBeforeFirstDispatchStillCleansStagingWhenCleared() = runBlocking {
        val cancelledScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val engine = CardForgeEngine(
            stagingRoot = tempFolder.newFolder("forge-p1-2-pre"),
            textExecutor = StaticTextExecutor(storyCardJson("故事A", "许知宁")),
            imageExecutor = ForgeImageExecutor { _, _, _ -> byteArrayOf(1, 2, 3) },
            committer = object : ForgeCardCommitter {
                override suspend fun commit(preview: CardImportPreview, ownerKey: String, selectedGreetingIndex: Int): VaultNovelEntity =
                    novelEntity("b5", preview.card.bookTitle)
            },
            onCommitted = {},
            sanitizer = SimpleCopySanitizer,
        )
        val controller = newController(cancelledScope, engine)
        controller.updateBrief { it.copy(premise = "故事A灵感") }
        controller.generateCard(useOutline = false)
        awaitIdle(controller)
        controller.generateImage(CardImageRole.COVER)
        awaitIdle(controller)
        val sessionDir = controller.uiState.value.sessionStagingDir
        assertTrue(sessionDir?.exists() == true)

        cancelledScope.cancel()
        controller.commit(openImmediately = false)
        controller.clear()

        val deadline = System.currentTimeMillis() + 3_000
        while (sessionDir?.exists() == true && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
        }
        assertFalse("staging dir must be cleaned even if commit job never started", sessionDir?.exists() == true)
    }

    @Test
    fun localGalleryImportRespectsSyncAvatarToggleWithoutImageRelay() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var nextBytes = byteArrayOf(1, 1, 1)
        val engine = CardForgeEngine(
            stagingRoot = tempFolder.newFolder("forge-p2-3"),
            textExecutor = StaticTextExecutor(storyCardJson("故事C", "林砚舟")),
            imageExecutor = ForgeImageExecutor { _, _, _ -> error("no image relay configured") },
            committer = object : ForgeCardCommitter {
                override suspend fun commit(preview: CardImportPreview, ownerKey: String, selectedGreetingIndex: Int): VaultNovelEntity =
                    novelEntity("b4", preview.card.bookTitle)
            },
            onCommitted = {},
            sanitizer = SimpleCopySanitizer,
        )
        val controller = CardForgeController(
            scope = scope,
            engine = engine,
            currentState = { defaultState() },
            resolveOwnerKey = { "local-owner" },
            ensureLocalForCommit = { "local-owner" },
            openSheet = {},
            onBookCommitted = {},
            toast = {},
            openInputStream = { ByteArrayInputStream(nextBytes) },
            refreshImageRelay = {},
        )
        try {
            controller.updateBrief { it.copy(premise = "故事C") }
            controller.generateCard(useOutline = false)
            awaitIdle(controller)

            controller.setSyncAvatarFromCover(false)
            nextBytes = byteArrayOf(9, 9, 9)
            controller.importImageStream(CardImageRole.AVATAR) { ByteArrayInputStream(nextBytes) }
            awaitIdle(controller)
            val originalAvatarHash = controller.uiState.value.assets[CardImageRole.AVATAR]?.sha256
            assertNotNull(originalAvatarHash)

            nextBytes = byteArrayOf(4, 4, 4)
            controller.importImageStream(CardImageRole.COVER) { ByteArrayInputStream(nextBytes) }
            awaitIdle(controller)
            assertEquals(originalAvatarHash, controller.uiState.value.assets[CardImageRole.AVATAR]?.sha256)
            assertNotNull(controller.uiState.value.assets[CardImageRole.COVER])

            controller.setSyncAvatarFromCover(true)
            nextBytes = byteArrayOf(5, 5, 5)
            controller.importImageStream(CardImageRole.COVER) { ByteArrayInputStream(nextBytes) }
            awaitIdle(controller)
            val syncedAvatarHash = controller.uiState.value.assets[CardImageRole.AVATAR]?.sha256
            assertEquals(controller.uiState.value.assets[CardImageRole.COVER]?.sha256, syncedAvatarHash)
            assertFalse(syncedAvatarHash == originalAvatarHash)
        } finally {
            scope.cancel()
        }
    }

    private suspend fun awaitIdle(controller: CardForgeController) {
        withTimeout(5_000) { controller.uiState.first { !it.isBusy } }
    }

    private fun defaultState() = TheaterUiState(
        connection = ConnectionState(config = ConnectionConfig(selectedModel = "relay:p1:claude-sonnet")),
        relay = RelayState(relays = relays),
    )

    private fun newController(scope: CoroutineScope, engine: CardForgeEngine) = CardForgeController(
        scope = scope,
        engine = engine,
        currentState = { defaultState() },
        resolveOwnerKey = { "local-owner" },
        ensureLocalForCommit = { "local-owner" },
        openSheet = {},
        onBookCommitted = {},
        toast = {},
        openInputStream = { null },
        refreshImageRelay = {},
    )

    private class StaticTextExecutor(private val response: String) : ForgeTextExecutor {
        override suspend fun complete(
            ownerKey: String,
            modelSelection: String,
            systemPrompt: String,
            userPrompt: String,
            maxTokens: Int,
            reasoningEffort: String?,
        ): String = response
    }

    private object SimpleCopySanitizer : CardImageSanitizer {
        override fun sanitize(source: File, output: File, role: CardImageRole, limits: CardImportLimits) {
            output.writeBytes(source.readBytes())
        }
    }

    private fun storyOutlineJson(title: String, tags: List<String>): String = """
        {
          "bookTitle": "$title",
          "heroineName": "许知宁",
          "playerName": "我",
          "tagline": "悬念钩子",
          "settingSummary": "城市舞台",
          "personaCore": "人物底色",
          "challengeDesign": "防线与软化",
          "openingHook": "初遇",
          "tags": [${tags.joinToString(",") { "\"$it\"" }}]
        }
    """.trimIndent()

    private fun storyCardJson(title: String, name: String): String = """
        {
          "bookTitle": "$title",
          "heroineName": "$name",
          "playerName": "我",
          "tagline": "故事简介",
          "tags": ["现代现实"],
          "geminiMd": "# $name\n核心人设正文。",
          "firstGreeting": "开场白一",
          "alternateGreetings": ["开场白二"],
          "loreEntries": [],
          "coverImagePrompt": "封面描述",
          "avatarImagePrompt": "头像描述"
        }
    """.trimIndent()

    private fun novelEntity(id: String, title: String) = VaultNovelEntity(
        bookId = id, legacyProjectId = id, archetype = "classic_dual", name = "许知宁", title = title,
        heroineName = "许知宁", playerName = "我", stage = 1, stageLabel = "开场", version = 1,
        archiveRev = "rev1", archiveFileHashesJson = "{}", geminiMd = "# 许知宁", geminiBytes = 10L,
        geminiSha256 = "sha", bgEnabled = true, coverBgAssetKey = "cover", heroineAvatarAssetKey = "heroine",
        prefsJson = "{}", lastUpdatedMs = 1L,
    )
}
