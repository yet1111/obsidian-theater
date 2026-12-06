package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.cardforge.CardForgeEngine
import com.ye.zhijiantheater.data.cardforge.CardForgePresets
import com.ye.zhijiantheater.data.cardforge.CardForgePromptLogic
import com.ye.zhijiantheater.data.cardforge.ForgeBrief
import com.ye.zhijiantheater.data.cardforge.ForgeCardCommitter
import com.ye.zhijiantheater.data.cardforge.ForgeCardDraft
import com.ye.zhijiantheater.data.cardforge.ForgeChallengeLevel
import com.ye.zhijiantheater.data.cardforge.ForgeCharacterGender
import com.ye.zhijiantheater.data.cardforge.ForgeImageExecutor
import com.ye.zhijiantheater.data.cardforge.ForgeLoreDraft
import com.ye.zhijiantheater.data.cardforge.ForgeNarrativeTone
import com.ye.zhijiantheater.data.cardforge.ForgeTextExecutor
import com.ye.zhijiantheater.data.cardimport.CardImageRole
import com.ye.zhijiantheater.data.cardimport.CardImageSanitizer
import com.ye.zhijiantheater.data.cardimport.CardImportLimits
import com.ye.zhijiantheater.data.cardimport.CardImportPreview
import com.ye.zhijiantheater.data.local.ConnectionConfig
import com.ye.zhijiantheater.data.local.VaultNovelEntity
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.ui.CardForgeController
import com.ye.zhijiantheater.ui.CardForgeLogic
import com.ye.zhijiantheater.ui.CardForgeStep
import com.ye.zhijiantheater.ui.CardForgeUiState
import com.ye.zhijiantheater.ui.ConnectionState
import com.ye.zhijiantheater.ui.ReaderState
import com.ye.zhijiantheater.ui.RelayState
import com.ye.zhijiantheater.ui.SheetStackLogic
import com.ye.zhijiantheater.ui.SheetState
import com.ye.zhijiantheater.ui.TheaterUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import java.io.File
import java.io.IOException

class CardForgeUiLogicTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val relays = listOf(
        RelayProfile(
            id = "p1",
            name = "主力站",
            enabled = true,
            defaultModel = "claude-sonnet",
            models = listOf("claude-sonnet", "gpt-5"),
        ),
        RelayProfile(
            id = "p2",
            name = "备选站",
            enabled = true,
            defaultModel = "gemini-pro",
            models = listOf("gemini-pro"),
        ),
        RelayProfile(
            id = "p3",
            name = "已停用",
            enabled = false,
            defaultModel = "disabled-model",
            models = listOf("disabled-model"),
        ),
    )

    @Test
    fun resolveActiveModelPrefersValidOverrideAndFallsBackToGlobal() {
        val global = "relay:p1:claude-sonnet"
        val defaultPick = CardForgeLogic.resolveActiveModel(null, global, relays)
        assertEquals(global, defaultPick?.id)

        val overridePick = CardForgeLogic.resolveActiveModel("relay:p2:gemini-pro", global, relays)
        assertEquals("relay:p2:gemini-pro", overridePick?.id)
        assertEquals("gemini-pro", CardForgeLogic.formatModelBadge(overridePick))

        val disabledOverride = CardForgeLogic.resolveActiveModel("relay:p3:disabled-model", global, relays)
        assertEquals(global, disabledOverride?.id)

        assertNull(CardForgeLogic.resolveActiveModel(null, global, relays.filter { !it.enabled }))
    }

    @Test
    fun applyPresetPreservesPlayerPersonaAndSetsGenderToneAndChallenge() {
        val preset = CardForgePresets.items[1]
        val initial = ForgeBrief(
            premise = "旧灵感",
            heroineName = "旧角色",
            playerName = "阿明",
            playerPersona = "自由摄影师，话少但观察细致",
            settingStage = "旧舞台",
            challenge = ForgeChallengeLevel.GENTLE,
            tone = ForgeNarrativeTone.ANCIENT_POETIC,
        )
        val applied = CardForgeLogic.applyPreset(initial, preset)
        assertEquals(preset.premise, applied.premise)
        assertEquals(preset.challenge, applied.challenge)
        assertEquals(preset.tone, applied.tone)
        assertEquals(preset.gender, applied.characterGender)
        assertEquals("阿明", applied.playerName)
        assertEquals("自由摄影师，话少但观察细致", applied.playerPersona)
        assertEquals("", applied.heroineName)
        assertEquals("", applied.settingStage)

        val playerPreset = CardForgePresets.playerPresets[2]
        val withPlayer = CardForgeLogic.applyPlayerPreset(applied, playerPreset)
        assertEquals(preset.premise, withPlayer.premise)
        assertEquals(playerPreset.persona, withPlayer.playerPersona)

        val prompt = CardForgePromptLogic.buildOutlinePrompts(
            withPlayer.copy(characterGender = ForgeCharacterGender.MALE),
        )
        assertTrue("主角为男性" in prompt.systemPrompt)
        assertTrue(playerPreset.persona in prompt.userPrompt)
    }

    @Test
    fun updateGreetingAndLoreEditsWorkWithoutDroppingExistingKeywords() {
        val draft = sampleDraft()
        val editedGreeting = CardForgeLogic.updateGreetingText(draft, 1, "新版备选开场")
        assertEquals("主开场白", editedGreeting.firstGreeting)
        assertEquals(listOf("新版备选开场"), editedGreeting.alternateGreetings)

        val currentLore = editedGreeting.loreEntries.first()
        val editedLore = CardForgeLogic.updateLoreEntry(
            draft = editedGreeting,
            updated = currentLore.copy(
                title = "旧饭盒的秘密",
                keywords = CardForgeLogic.parseKeywordsInput("旧饭盒，夜班、保鲜盒"),
                content = "更新后的设定",
                enabled = false,
            ),
        )
        val item = editedLore.loreEntries.first()
        assertEquals("旧饭盒的秘密", item.title)
        assertEquals(listOf("旧饭盒", "夜班", "保鲜盒"), item.keywords)
        assertEquals("更新后的设定", item.content)
        assertFalse(item.enabled)

        val emptyKeywordsFallback = CardForgeLogic.updateLoreEntry(
            draft = editedLore,
            updated = item.copy(keywords = emptyList(), content = "正文", enabled = true),
        )
        assertEquals(listOf("旧饭盒", "夜班", "保鲜盒"), emptyKeywordsFallback.loreEntries.first().keywords)
    }

    @Test
    fun resolvePickedImageTargetValidatesSavedRoleAndDraftIdentity() {
        assertEquals(CardImageRole.AVATAR, CardForgeLogic.resolvePickedImageTarget("AVATAR", "draft-1", "draft-1"))
        assertEquals(CardImageRole.COVER, CardForgeLogic.resolvePickedImageTarget("COVER", "draft-1", "draft-1"))
        assertNull(CardForgeLogic.resolvePickedImageTarget("AVATAR", "draft-1", "draft-2"))
        assertNull(CardForgeLogic.resolvePickedImageTarget("AVATAR", "draft-1", null))
        assertNull(CardForgeLogic.resolvePickedImageTarget("UNKNOWN", "draft-1", "draft-1"))
        assertNull(CardForgeLogic.resolvePickedImageTarget(null, "draft-1", "draft-1"))
    }

    @Test
    fun cardForgeSheetNestsByokWizardAndReturnsToForgeOnBack() {
        val openedForge = SheetStackLogic.open(ReaderState(), SheetState.CardForge)
        assertEquals(SheetState.CardForge, openedForge.sheet)

        val openedWizard = SheetStackLogic.open(openedForge, SheetState.ByokWizard)
        assertEquals(SheetState.ByokWizard, openedWizard.sheet)
        assertEquals(listOf(SheetState.CardForge), openedWizard.sheetBackStack)
        assertTrue(SheetStackLogic.isLaunchedFromCardForge(openedWizard))

        val returned = SheetStackLogic.back(openedWizard)
        assertEquals(SheetState.CardForge, returned.sheet)
        assertTrue(returned.sheetBackStack.isEmpty())
    }

    @Test
    fun controllerFlowsOutlineCardCoverSyncAndRetryableCommit() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val recordedModels = mutableListOf<String>()
        var failFirstCommit = true
        var committedBookId: String? = null
        var openedSheet: SheetState = SheetState.None
        val toasts = mutableListOf<String>()

        try {
            val engine = CardForgeEngine(
                stagingRoot = tempFolder.newFolder("card-forge"),
                textExecutor = NamedTextExecutor { model, system ->
                    recordedModels += model
                    if (system.contains("拟一份可供玩家确认或修改的大纲")) sampleOutlineJson() else sampleCardJson()
                },
                imageExecutor = ForgeImageExecutor { _, _, _ -> byteArrayOf(1, 2, 3, 4) },
                committer = NamedCommitter { preview, selectedGreeting ->
                    if (failFirstCommit) {
                        failFirstCommit = false
                        throw IOException("模拟落库失败")
                    }
                    assertEquals(1, selectedGreeting)
                    assertEquals(2, preview.assets.size)
                    sampleNovelEntity(preview.card.bookTitle)
                },
                onCommitted = {},
                sanitizer = CopySanitizer,
            )
            val appState = TheaterUiState(
                connection = ConnectionState(config = ConnectionConfig(selectedModel = "relay:p1:claude-sonnet")),
                relay = RelayState(relays = relays),
            )
            val controller = CardForgeController(
                scope = scope,
                engine = engine,
                currentState = { appState },
                resolveOwnerKey = { "local-owner" },
                ensureLocalForCommit = { "local-owner" },
                openSheet = { openedSheet = it },
                onBookCommitted = { committedBookId = it },
                toast = { toasts += it },
                openInputStream = { null },
                refreshImageRelay = {},
            )

            suspend fun awaitIdle() {
                withTimeout(5_000) { controller.uiState.first { !it.isBusy } }
            }

            controller.open()
            assertEquals(SheetState.CardForge, openedSheet)
            controller.selectModelOverride("relay:p2:gemini-pro")
            controller.applyPreset(CardForgePresets.items.first())

            controller.generateOutline()
            awaitIdle()
            assertEquals(CardForgeStep.OUTLINE, controller.uiState.value.step)
            assertEquals(1L, controller.uiState.value.outlineRevision)
            assertNotNull(controller.uiState.value.outline)
            assertEquals("relay:p2:gemini-pro", recordedModels.last())
            assertEquals("relay:p1:claude-sonnet", appState.connection.config.selectedModel)

            controller.generateCard(useOutline = true)
            awaitIdle()
            assertEquals(CardForgeStep.PREVIEW, controller.uiState.value.step)
            assertNotNull(controller.uiState.value.draft)

            controller.generateImage(CardImageRole.COVER)
            awaitIdle()
            val assetsAfterCover = controller.uiState.value.assets
            assertTrue(CardImageRole.COVER in assetsAfterCover)
            assertTrue(CardImageRole.AVATAR in assetsAfterCover)
            val coverFile = assetsAfterCover[CardImageRole.COVER]?.sanitized
            assertNotNull(coverFile)
            assertTrue(coverFile?.exists() == true)

            controller.selectGreeting(1)
            controller.commit(openImmediately = true)
            awaitIdle()
            assertEquals("模拟落库失败", controller.uiState.value.errorMessage)
            assertEquals(CardForgeStep.PREVIEW, controller.uiState.value.step)
            assertTrue(coverFile?.exists() == true)

            controller.commit(openImmediately = true)
            awaitIdle()
            assertEquals("card_test_1", committedBookId)
            assertEquals(SheetState.None, openedSheet)
            assertEquals(CardForgeStep.BRIEF, controller.uiState.value.step)
            assertNull(controller.uiState.value.draft)
            assertEquals("relay:p2:gemini-pro", controller.uiState.value.overrideModelId)
            assertTrue(toasts.any { it.contains("空出来的半格") })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun resetSessionClearsDraftAndMaintainsModelPreference() {
        val state = CardForgeUiState(
            step = CardForgeStep.PREVIEW,
            brief = ForgeBrief(premise = "测试灵感"),
            draft = sampleDraft(),
        )
        assertTrue(CardForgeLogic.shouldConfirmReset(state))
        assertTrue(CardForgeLogic.canCommit(state))
        assertEquals(setOf(CardForgeStep.BRIEF, CardForgeStep.PREVIEW), CardForgeLogic.unlockedSteps(state))

        val hugePersonaDraft = sampleDraft().copy(
            playerPersona = "甲".repeat(16_384),
            firstGreeting = "{{user_persona}}".repeat(400),
        )
        assertNotNull(CardForgeLogic.playerIdentityValidationError(hugePersonaDraft))
        assertFalse(CardForgeLogic.canCommit(state.copy(draft = hugePersonaDraft)))
        val safePreview = CardForgeLogic.renderGreetingPreview(hugePersonaDraft.firstGreeting, hugePersonaDraft)
        assertTrue(safePreview.toByteArray(Charsets.UTF_8).size <= 16 * 1024)

        val repeatedPlaceholderDraft = sampleDraft().copy(
            playerPersona = "夜班修表匠".repeat(100),
            firstGreeting = "{{user_persona}}".repeat(200),
        )
        val boundedPreview = CardForgeLogic.renderGreetingPreview(repeatedPlaceholderDraft.firstGreeting, repeatedPlaceholderDraft)
        assertTrue(boundedPreview.toByteArray(Charsets.UTF_8).size <= 16 * 1024)
        assertNotNull(CardForgeLogic.draftCommitValidationError(repeatedPlaceholderDraft))
        assertFalse(CardForgeLogic.canCommit(state.copy(draft = repeatedPlaceholderDraft)))
    }

    @Test
    fun commitValidationUsesNormalizedGreetingBytesIncludingUnselectedAlternates() {
        val byteLimit = 48 * 1024
        val lastLine = "😀" + "a".repeat(byteLimit - 8)
        assertEquals(byteLimit, "风\n$lastLine".toByteArray(Charsets.UTF_8).size)
        val rawBody = " \t\r\n风\r\n$lastLine"
        val exact = "$rawBody\r\n\t "
        val over = "${rawBody}x\r\n\t "

        val base = sampleDraft()
        val state = CardForgeUiState(step = CardForgeStep.PREVIEW, selectedGreetingIndex = 0)
        for (index in listOf(0, 1)) {
            val valid = CardForgeLogic.updateGreetingText(base, index, exact)
            assertNull("greeting[$index]", CardForgeLogic.draftCommitValidationError(valid))
            assertTrue("greeting[$index]", CardForgeLogic.canCommit(state.copy(draft = valid)))

            val invalid = CardForgeLogic.updateGreetingText(base, index, over)
            assertNotNull("greeting[$index]", CardForgeLogic.draftCommitValidationError(invalid))
            assertFalse("greeting[$index]", CardForgeLogic.canCommit(state.copy(draft = invalid)))
        }
    }

    private class NamedTextExecutor(
        private val reply: suspend (String, String) -> String,
    ) : ForgeTextExecutor {
        override suspend fun complete(
            ownerKey: String,
            modelSelection: String,
            systemPrompt: String,
            userPrompt: String,
            maxTokens: Int,
            reasoningEffort: String?,
        ): String = reply(modelSelection, systemPrompt)
    }

    private class NamedCommitter(
        private val commitBlock: suspend (CardImportPreview, Int) -> VaultNovelEntity,
    ) : ForgeCardCommitter {
        override suspend fun commit(
            preview: CardImportPreview,
            ownerKey: String,
            selectedGreetingIndex: Int,
        ): VaultNovelEntity = commitBlock(preview, selectedGreetingIndex)
    }

    private object CopySanitizer : CardImageSanitizer {
        override fun sanitize(source: File, output: File, role: CardImageRole, limits: CardImportLimits) {
            output.writeBytes(source.readBytes())
        }
    }

    private fun sampleDraft() = ForgeCardDraft(
        draftId = "draft-1",
        bookTitle = "空出来的半格",
        heroineName = "许知宁",
        playerName = "我",
        tagline = "合租冰箱除霜夜",
        tags = listOf("现代现实", "慢热"),
        geminiMd = "# 许知宁\n核心设定正文",
        firstGreeting = "主开场白",
        alternateGreetings = listOf("备选开场白"),
        loreEntries = listOf(
            ForgeLoreDraft(
                id = "lore_0",
                title = "旧饭盒",
                category = "物件",
                keywords = listOf("旧饭盒", "除霜"),
                content = "盒盖上的日期",
            ),
        ),
        coverImagePrompt = "厨房暖光，年轻女检验员在冰箱前整理玻璃饭盒",
        avatarImagePrompt = "自然侧光肖像，黑发微卷",
    )

    private fun sampleOutlineJson(): String = """
        {
          "bookTitle": "空出来的半格",
          "heroineName": "许知宁",
          "playerName": "我",
          "tagline": "除霜夜里一只没对清账的旧饭盒",
          "settingSummary": "老小区合租厨房，夜班归来",
          "personaCore": "清醒干练，对邻居温和，对越界有边界",
          "challengeDesign": "不接受敷衍，对分寸感有正向反馈",
          "openingHook": "她扣住你手里要扔的旧饭盒",
          "tags": ["现代现实", "慢热"]
        }
    """.trimIndent()

    private fun sampleCardJson(): String = """
        {
          "bookTitle": "空出来的半格",
          "heroineName": "许知宁",
          "playerName": "我",
          "tagline": "除霜夜里一只没对清账的旧饭盒",
          "tags": ["现代现实", "慢热"],
          "geminiMd": "# 许知宁\n现代现实主义双人互动小说设定。",
          "firstGreeting": "主开场白正文",
          "alternateGreetings": ["备选开场白正文"],
          "loreEntries": [
            {
              "id": "lore_0",
              "title": "旧饭盒",
              "category": "物件",
              "keywords": ["旧饭盒", "除霜"],
              "content": "盒盖背面贴着去年冬天的日期标签。"
            }
          ],
          "coverImagePrompt": "厨房夜灯，年轻女子站在敞开的冰箱旁",
          "avatarImagePrompt": "温和侧光半身肖像，神色冷静"
        }
    """.trimIndent()

    private fun sampleNovelEntity(title: String) = VaultNovelEntity(
        bookId = "card_test_1",
        legacyProjectId = "card_test_1",
        archetype = "classic_dual",
        name = "许知宁",
        title = title,
        heroineName = "许知宁",
        playerName = "我",
        stage = 1,
        stageLabel = "开场",
        version = 1,
        archiveRev = "rev1",
        archiveFileHashesJson = "{}",
        geminiMd = "# 许知宁",
        geminiBytes = 10L,
        geminiSha256 = "sha",
        bgEnabled = true,
        coverBgAssetKey = "cover",
        heroineAvatarAssetKey = "heroine",
        prefsJson = "{}",
        lastUpdatedMs = 1L,
    )

    @Test
    fun interviewLogicAndModelFilterSupportQaFlow() {
        val relays = listOf(
            RelayProfile(id = "r1", name = "主力站", defaultModel = "gemini-4-neon", models = listOf("claude-sonnet-4"), enabled = true),
            RelayProfile(id = "r2", name = "备用站", defaultModel = "deepseek-chat", enabled = true),
            RelayProfile(id = "r3", name = "停用站", defaultModel = "gpt-4o", enabled = false),
        )
        assertEquals(2, CardForgeLogic.filterRelaysByQuery(relays, "").size)
        val byModel = CardForgeLogic.filterRelaysByQuery(relays, "sonnet")
        assertEquals(listOf("r1"), byModel.map { it.id })
        assertEquals(listOf("claude-sonnet-4"), byModel.single().models)
        val byStation = CardForgeLogic.filterRelaysByQuery(relays, "备用")
        assertEquals(listOf("r2"), byStation.map { it.id })

        val opt = com.ye.zhijiantheater.data.model.ModelOption("relay:r1:gemini-4-neon", "主力站 · gemini-4-neon")
        assertEquals("主力站" to "gemini-4-neon", CardForgeLogic.formatModelStationAndName(opt))
        assertEquals("" to "尚未配置可用模型", CardForgeLogic.formatModelStationAndName(null))

        val reply = com.ye.zhijiantheater.data.cardforge.ForgeInterviewTurnResult(
            reply = "很有画面感，我们再定一下你们的初始张力。",
            briefPatch = com.ye.zhijiantheater.data.cardforge.ForgeBriefPatch(
                heroineName = "沈砚",
                settingStage = "江南修书局",
                playerPersona = "归国建筑测绘师",
            ),
            readyToForge = true,
            readinessHint = "核心人设已齐，可随时出卡",
        )
        val merged = CardForgeLogic.mergeInterviewTurn(CardForgeUiState(), "想写古建修复师雨夜重逢", reply, 1L)
        assertEquals(2, merged.interviewMessages.size)
        assertTrue(merged.interviewReady)
        assertEquals("沈砚", merged.brief.heroineName)
        assertEquals("想写古建修复师雨夜重逢", merged.brief.premise)
        assertTrue(CardForgeLogic.canGenerateFromBrief(ForgeBrief(), opt, busy = false, merged.interviewMessages))
        assertTrue(CardForgeLogic.shouldConfirmReset(merged))
        assertTrue(CardForgeLogic.briefPills(merged.brief).any { it.contains("沈砚") })
    }
}
