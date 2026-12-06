package com.ye.zhijiantheater

import com.ye.zhijiantheater.ui.components.composer.ComposerAction
import com.ye.zhijiantheater.ui.components.composer.ComposerDockState
import com.ye.zhijiantheater.ui.components.topbar.TheaterTopBarState
import com.ye.zhijiantheater.ui.components.topbar.TopBarAction
import com.ye.zhijiantheater.data.model.ModelOption
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.model.RelayTestResponse
import com.ye.zhijiantheater.data.model.RelayUpsertResponse
import com.ye.zhijiantheater.ui.Async
import com.ye.zhijiantheater.ui.RelayState
import com.ye.zhijiantheater.ui.TheaterController
import com.ye.zhijiantheater.ui.confirmSystemPromptMode
import com.ye.zhijiantheater.ui.withSystemPromptMode
import com.ye.zhijiantheater.ui.components.formatCompactModelLabel
import com.ye.zhijiantheater.ui.components.models.gmpBuildFamilies
import com.ye.zhijiantheater.ui.components.models.gmpMatches
import com.ye.zhijiantheater.ui.components.models.gmpParse
import com.ye.zhijiantheater.ui.components.models.gmpSplit
import com.ye.zhijiantheater.data.relay.RelayCacheHintPref
import com.ye.zhijiantheater.ui.components.relay.RelayAction
import com.ye.zhijiantheater.ui.components.relay.RelayCacheDiagnosticsController
import com.ye.zhijiantheater.ui.components.relay.RelayDraft
import com.ye.zhijiantheater.ui.components.relay.RelaySystemModeController
import com.ye.zhijiantheater.ui.components.relay.dispatchTo
import com.ye.zhijiantheater.ui.screens.pairing.PairingAction
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

class Phase3ContractsTest {
    private fun composer() = ComposerDockState(
        isStreaming = false,
        suggestLoading = false,
        showActionDock = false,
        hasBg = true,
        activeModelLabel = "当前模型",
    )

    private fun topBar() = TheaterTopBarState(
        heroineName = "林雪",
        heroineAvatarUrl = "/portrait/heroine",
        playerAvatarUrl = "/portrait/player",
        stageShort = "S3 · 重逢",
        storyDate = "2026-11-30",
        hasBg = true,
    )

    @Test fun composerDefaultsKeepOptionalToolsInactive() {
        val state = composer()
        assertEquals(0, state.activeDirectorNoteCount)
        assertEquals(0, state.totalLoreCount)
        assertFalse(state.isFocusMode)
        assertTrue(state.customActionPhrases.isEmpty())
    }

    @Test fun composerCopyPreservesModelAndPhraseOrderAcrossStreamingChanges() {
        val idle = composer().copy(
            activeDirectorNoteCount = 2,
            totalLoreCount = 7,
            customActionPhrases = listOf("抬头", "轻声说", "停顿"),
        )
        val streaming = idle.copy(isStreaming = true, showActionDock = false)
        assertFalse(idle.isStreaming)
        assertTrue(streaming.isStreaming)
        assertEquals(idle.activeModelLabel, streaming.activeModelLabel)
        assertEquals(idle.customActionPhrases, streaming.customActionPhrases)
        assertEquals(2, streaming.activeDirectorNoteCount)
        assertEquals(7, streaming.totalLoreCount)
    }

    @Test fun textAndPhraseActionsPreserveImePayloadWithoutTrimming() {
        val text = "  “你好”\n（抬头）🙂  "
        val typing = ComposerAction.TextChanged(text)
        assertEquals(text, typing.text)
        assertEquals(typing, ComposerAction.TextChanged(text))
        assertNotEquals(typing, ComposerAction.TextChanged(text.trim()))
        val phrase = "  轻声说  "
        assertEquals(phrase, ComposerAction.AddCustomPhrase(phrase).phrase)
        assertEquals(phrase, ComposerAction.RemoveCustomPhrase(phrase).phrase)
        assertNotEquals(ComposerAction.AddCustomPhrase(phrase), ComposerAction.RemoveCustomPhrase(phrase))
    }

    @Test fun composerCommandsRemainDistinctAtTheDispatchBoundary() {
        val commands = listOf(
            ComposerAction.Send, ComposerAction.Cancel, ComposerAction.ToggleDock,
            ComposerAction.OpenModels, ComposerAction.OpenDirectorNotes, ComposerAction.OpenLorebook,
            ComposerAction.ToggleFocusMode, ComposerAction.OpenSuggest, ComposerAction.TogglePeek,
            ComposerAction.OpenRehearse, ComposerAction.OpenSceneStudio, ComposerAction.InsertDirectorNote,
            ComposerAction.DirectContinue, ComposerAction.QuickSave, ComposerAction.OpenNewSession,
            ComposerAction.RewriteLastTurn, ComposerAction.OpenTreasury,
        )
        assertEquals(17, commands.toSet().size)
    }

    @Test fun topBarDefaultsDoNotOpenSearchOrShowWaterline() {
        val state = topBar()
        assertNull(state.healthLevel)
        assertFalse(state.isSearchActive)
        assertEquals("", state.searchQuery)
        assertEquals(0, state.searchMatchCount)
        assertEquals(0, state.searchMatchCursor)
        assertEquals(0, state.totalLoreCount)
        assertEquals(0f, state.waterlineRatio, 0f)
        assertEquals("hidden", state.waterlineLevel)
    }

    @Test fun searchAndWaterlineUpdatesPreservePortraitIdentity() {
        val original = topBar()
        val searching = original.copy(
            isSearchActive = true, searchQuery = "重逢", searchMatchCount = 4, searchMatchCursor = 2,
            waterlineRatio = 0.87f, waterlineLevel = "hot", healthLevel = "warn", totalLoreCount = 9,
        )
        assertEquals(original.heroineName, searching.heroineName)
        assertEquals(original.heroineAvatarUrl, searching.heroineAvatarUrl)
        assertEquals(original.playerAvatarUrl, searching.playerAvatarUrl)
        assertEquals(original.stageShort, searching.stageShort)
        assertEquals(original.storyDate, searching.storyDate)
        assertFalse(original.isSearchActive)
        assertEquals(2, searching.searchMatchCursor)
        assertEquals("hot", searching.waterlineLevel)
    }

    @Test fun topBarSearchPayloadAndNavigationIntentsStaySeparate() {
        val query = "  她说：你好？\n"
        assertEquals(query, TopBarAction.SearchQueryChanged(query).query)
        assertEquals(TopBarAction.SearchQueryChanged(query), TopBarAction.SearchQueryChanged(query))
        val navigation = listOf(
            TopBarAction.Back, TopBarAction.OpenDossier, TopBarAction.OpenBookMenu, TopBarAction.CloseSearch,
            TopBarAction.PrevSearchMatch, TopBarAction.NextSearchMatch, TopBarAction.OpenTypography,
        )
        assertEquals(7, navigation.toSet().size)
    }

    private fun relayDraft() = RelayDraft(
        name = "写作中转", protocol = "gemini", baseUrl = "https://relay.example/v1",
        apiKey = null, defaultModel = "model:latest", models = listOf("model:latest", "backup"),
        reasoningEffort = "xhigh", temperature = null, maxTokens = null, enabled = true,
    )

    @Test fun relayDraftPreservesOptionalKeyAndAdvancedSettings() {
        val draft = relayDraft()
        assertNull(draft.id)
        assertNull(draft.apiKey)
        assertNull(draft.temperature)
        assertNull(draft.maxTokens)
        val edited = draft.copy(id = "existing", apiKey = " new-key ", temperature = 0.7, maxTokens = 8192, enabled = false)
        assertEquals(draft.models, edited.models)
        assertEquals(" new-key ", edited.apiKey)
        assertEquals(0.7, requireNotNull(edited.temperature), 0.0)
        assertFalse(edited.enabled)
        assertTrue(draft.enabled)
    }

    @Test fun relayActionsDispatchAllPayloadsAndDeferSavedCallback() {
        val calls = mutableListOf<Pair<String, List<Any?>>>()
        val controller = Proxy.newProxyInstance(
            TheaterController::class.java.classLoader,
            arrayOf(
                TheaterController::class.java,
                RelaySystemModeController::class.java,
                RelayCacheDiagnosticsController::class.java,
            ),
        ) { _, method, args ->
            calls += method.name to (args?.toList() ?: emptyList())
            null
        } as TheaterController
        val profile = RelayProfile(id = "relay-a", protocol = "anthropic")
        val draft = relayDraft().copy(
            id = profile.id, apiKey = "secret", temperature = 0.7, maxTokens = 8192, systemPromptMode = "user_turn",
        )
        var saved = false
        val onSaved = { saved = true }
        val actions = listOf(
            RelayAction.Refresh,
            RelayAction.SelectModel(profile, "upstream:model"),
            RelayAction.UpdateEffort(profile, "high"),
            RelayAction.UpdateProtocol(profile, "gemini"),
            RelayAction.SaveProfile(draft, onSaved),
            RelayAction.DeleteProfile(profile.id),
            RelayAction.TestProfile(null, "openai", "https://test.example", null),
            RelayAction.ClearTest, RelayAction.RefreshCcs,
            RelayAction.ImportCcs(listOf("codex:a", "claude:b")), RelayAction.DeepTestProfile(profile),
            RelayAction.UpdateSystemPromptMode(profile, "user_turn"),
            RelayAction.LoadCacheSnapshot(profile, "gpt-4.1"),
            RelayAction.ProbeCache(profile, "gpt-4.1"),
            RelayAction.UpdateCacheHintPref(profile, "gpt-4.1", RelayCacheHintPref.ENABLED, RelayCacheHintPref.DISABLED),
        )
        actions.forEach { it.dispatchTo(controller) }
        assertEquals(listOf(
            "refreshRelays", "selectRelayModel", "updateRelayEffort", "updateRelayProtocol",
            "saveRelayProfile", "deleteRelayProfile", "testRelayProfile", "clearRelayTestState",
            "refreshCcsChannels", "importCcsChannels", "deepTestRelayProfile", "updateRelaySystemPromptMode",
            "loadRelayCacheSnapshot", "probeRelayCache", "updateRelayCacheHintPref",
        ), calls.map { it.first })
        assertEquals(listOf(profile, "upstream:model"), calls[1].second)
        assertEquals(listOf(profile, "high"), calls[2].second)
        assertEquals(listOf(profile, "gemini"), calls[3].second)
        assertEquals(listOf(
            draft.id, draft.name, draft.protocol, draft.baseUrl, draft.apiKey, draft.defaultModel,
            draft.models, draft.reasoningEffort, draft.temperature, draft.maxTokens, draft.enabled, "user_turn", onSaved,
        ), calls[4].second)
        assertEquals(listOf(profile.id), calls[5].second)
        assertEquals(listOf(null, "openai", "https://test.example", null), calls[6].second)
        assertEquals(listOf(listOf("codex:a", "claude:b")), calls[9].second)
        assertEquals(listOf(profile, null), calls[10].second)
        assertEquals(listOf(profile, "user_turn"), calls[11].second)
        assertEquals(listOf(profile, "gpt-4.1"), calls[12].second)
        assertEquals(listOf(profile, "gpt-4.1"), calls[13].second)
        assertEquals(listOf(profile, "gpt-4.1", RelayCacheHintPref.ENABLED, RelayCacheHintPref.DISABLED), calls[14].second)
        assertFalse(saved)
        @Suppress("UNCHECKED_CAST")
        val callback = calls[4].second.last() as () -> Unit
        callback()
        assertTrue(saved)
    }

    @Test fun systemPromptModePatchPreservesProbeAndRequiresConfirmationForTheRequestedId() {
        val profile = RelayProfile(id = "a", protocol = "anthropic", defaultModel = "test-model")
        val other = RelayProfile(id = "b", systemPromptMode = "user_turn")
        val probe = Async.Success(RelayTestResponse(ok = true, latencyMs = 26))
        val state = RelayState(relays = listOf(profile, other), testState = probe)
        val pending = state.withSystemPromptMode(profile.id, "user_turn", busy = true)
        val updated = profile.copy(systemPromptMode = "user_turn")
        assertEquals(state.copy(relays = listOf(updated, other), busy = true), pending)
        for (response in listOf(RelayUpsertResponse(true, updated), RelayUpsertResponse(true, relays = listOf(updated, other)))) {
            assertEquals(pending.copy(busy = false), pending.confirmSystemPromptMode(profile.id, "user_turn", response))
        }
        for (response in listOf(RelayUpsertResponse(true, other), RelayUpsertResponse(true, relays = state.relays))) {
            val failure = assertThrows(IllegalStateException::class.java) {
                pending.confirmSystemPromptMode(profile.id, "user_turn", response)
            }
            assertEquals("当前网关版本未支持切换人设提示位置", failure.message)
        }
        assertEquals(state, pending.withSystemPromptMode(profile.id, profile.systemPromptMode, busy = false))
    }

    @Test fun pairingActionsKeepCredentialsAndNavigationDistinct() {
        val action = PairingAction.Connect(" https://gateway.example/path ", " key\n ")
        assertEquals(" https://gateway.example/path ", action.url)
        assertEquals(" key\n ", action.accessKey)
        assertEquals(action, action.copy())
        assertEquals(3, setOf(action, PairingAction.Back, PairingAction.ReprobeUsb).size)
    }

    @Test fun modelFamiliesGroupTiersDeduplicateIdsAndPreserveOrchestratorVariants() {
        val models = listOf(
            ModelOption("high", "Gemini 4 Neon (High)"), ModelOption("low", "Gemini 4 Neon (Low)"),
            ModelOption("mid", "Gemini 4 Neon (Medium)"), ModelOption("high", "duplicate"),
            ModelOption("o2", "Orchestrator (Carbon)"), ModelOption("o1", "Orchestrator (Neon)"),
        )
        val families = gmpBuildFamilies(models)
        assertEquals(2, families.size)
        assertEquals(listOf("low", "mid", "high"), families.first().variants.map { it.option.id })
        assertEquals(listOf("Neon", "Carbon"), families.last().variants.map { it.cn })
        assertEquals("XHigh", gmpParse("claude-opus-5-5-extra-high").short)
        assertEquals("Claude Opus 5.5", gmpParse("claude-opus-5-5-extra-high").familyName)
        assertEquals("Opus 5.5 · 极高", formatCompactModelLabel("claude-opus-5-5-extra-high"))
    }

    @Test fun recommendedModelsLeadAndOthersFollowStableRankOrder() {
        val families = gmpBuildFamilies(listOf(
            ModelOption("other", "Unknown"), ModelOption("flash", "Gemini Flash"),
            ModelOption("old-opus", "Claude Opus 4"), ModelOption("opus", "Claude Opus 5.5 (High)"),
            ModelOption("old-neon", "Neon 3"), ModelOption("neon", "Gemini 4 Neon (Low)"),
            ModelOption("sonnet", "Claude Sonnet"),
        ))
        val (featured, others) = gmpSplit(families)
        assertEquals(listOf("Gemini 4 Neon", "Claude Opus 5.5"), featured.map { it.name })
        assertEquals(listOf("Neon 3", "Claude Opus 4", "Claude Sonnet", "Gemini Flash", "Unknown"), others.map { it.name })
        assertEquals(families.size, (featured + others).map { it.key }.toSet().size)
        assertTrue(gmpSplit(emptyList()).first.isEmpty())
        assertTrue(gmpSplit(emptyList()).second.isEmpty())
    }

    @Test fun familySearchMatchesNameIdTierAndChineseMetadata() {
        val family = gmpBuildFamilies(listOf(ModelOption("provider/custom-model", "Gemini 4 Neon (Low)"))).single()
        listOf("", "  ", " NEON ", "gemini4neon", "CUSTOM-MODEL", "极速", "叙事主力", "长记忆", "LOW").forEach {
            assertTrue("Expected match for $it", gmpMatches(family, it))
        }
        assertFalse(gmpMatches(family, "does-not-exist"))
        assertTrue(gmpBuildFamilies(emptyList()).isEmpty())
    }
}
