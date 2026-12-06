package com.ye.zhijiantheater.ui.components.relay

import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.relay.RelayCacheHintPref
import com.ye.zhijiantheater.ui.TheaterController

/** A complete save payload. A null key preserves the key already held by the gateway. */
data class RelayDraft(
    val id: String? = null,
    val name: String,
    val protocol: String,
    val baseUrl: String,
    val apiKey: String?,
    val defaultModel: String,
    val models: List<String>,
    val reasoningEffort: String,
    val temperature: Double?,
    val maxTokens: Int?,
    val enabled: Boolean,
    val systemPromptMode: String = "system",
)

interface RelaySystemModeController {
    fun updateRelaySystemPromptMode(profile: RelayProfile, mode: String)
}

interface RelayCacheDiagnosticsController {
    fun loadRelayCacheSnapshot(profile: RelayProfile, modelId: String?)
    fun probeRelayCache(profile: RelayProfile, modelId: String?)
    fun updateRelayCacheHintPref(
        profile: RelayProfile,
        modelId: String?,
        stickyRoutingPref: RelayCacheHintPref? = null,
        cacheControlPref: RelayCacheHintPref? = null,
    )
}

sealed interface RelayAction {
    data object Refresh : RelayAction
    data class SelectModel(val profile: RelayProfile, val upstreamModelId: String) : RelayAction
    data class UpdateEffort(val profile: RelayProfile, val effort: String) : RelayAction
    data class UpdateProtocol(val profile: RelayProfile, val protocol: String) : RelayAction
    data class UpdateSystemPromptMode(val profile: RelayProfile, val mode: String) : RelayAction
    data class SaveProfile(val draft: RelayDraft, val onSaved: () -> Unit) : RelayAction
    data class DeleteProfile(val id: String) : RelayAction
    data class TestProfile(val id: String?, val protocol: String, val baseUrl: String, val apiKey: String?) : RelayAction
    data object ClearTest : RelayAction
    data object RefreshCcs : RelayAction
    data class ImportCcs(val ccsRefs: List<String>) : RelayAction
    data class DeepTestProfile(val profile: RelayProfile) : RelayAction
    data class LoadCacheSnapshot(val profile: RelayProfile, val modelId: String?) : RelayAction
    data class ProbeCache(val profile: RelayProfile, val modelId: String?) : RelayAction
    data class UpdateCacheHintPref(
        val profile: RelayProfile,
        val modelId: String?,
        val stickyRoutingPref: RelayCacheHintPref? = null,
        val cacheControlPref: RelayCacheHintPref? = null,
    ) : RelayAction
}

fun RelayAction.dispatchTo(vm: TheaterController) {
    when (this) {
        RelayAction.Refresh -> vm.refreshRelays()
        is RelayAction.SelectModel -> vm.selectRelayModel(profile, upstreamModelId)
        is RelayAction.UpdateEffort -> vm.updateRelayEffort(profile, effort)
        is RelayAction.UpdateProtocol -> vm.updateRelayProtocol(profile, protocol)
        is RelayAction.UpdateSystemPromptMode -> (vm as? RelaySystemModeController)?.updateRelaySystemPromptMode(profile, mode)
        is RelayAction.SaveProfile -> with(draft) {
            vm.saveRelayProfile(
                id, name, protocol, baseUrl, apiKey, defaultModel, models,
                reasoningEffort, temperature, maxTokens, enabled, systemPromptMode, onSaved,
            )
        }
        is RelayAction.DeleteProfile -> vm.deleteRelayProfile(id)
        is RelayAction.TestProfile -> vm.testRelayProfile(id, protocol, baseUrl, apiKey)
        RelayAction.ClearTest -> vm.clearRelayTestState()
        RelayAction.RefreshCcs -> vm.refreshCcsChannels()
        is RelayAction.ImportCcs -> vm.importCcsChannels(ccsRefs)
        is RelayAction.DeepTestProfile -> vm.deepTestRelayProfile(profile)
        is RelayAction.LoadCacheSnapshot ->
            (vm as? RelayCacheDiagnosticsController)?.loadRelayCacheSnapshot(profile, modelId)
        is RelayAction.ProbeCache ->
            (vm as? RelayCacheDiagnosticsController)?.probeRelayCache(profile, modelId)
        is RelayAction.UpdateCacheHintPref ->
            (vm as? RelayCacheDiagnosticsController)?.updateRelayCacheHintPref(
                profile, modelId, stickyRoutingPref, cacheControlPref,
            )
    }
}
