package com.ye.zhijiantheater.ui.screens.sheets

import com.ye.zhijiantheater.data.relay.*

data class ByokWizardDraft(val presetId: String = "", val baseUrl: String = "", val protocol: String = "openai",
    val model: String = "", val effort: String = "auto", val temperature: String = "", val maxTokens: String = "") {
    val preset get() = ByokProviderCatalog.presets.find { it.id == presetId }
}
data class ByokPasteResult(val draft: ByokWizardDraft, val candidates: List<String> = emptyList(), val error: String? = null)

object ByokWizardLogic {
    fun select(id: String): ByokWizardDraft {
        val preset = ByokProviderCatalog.presets.first { it.id == id }
        return ByokWizardDraft(id, preset.defaultBaseUrl, preset.protocol.wire, preset.recommendedModels.firstOrNull().orEmpty())
    }
    fun paste(draft: ByokWizardDraft, key: String): ByokPasteResult = when (val found = ByokProviderCatalog.detectFromKey(key)) {
        is KeyDetectionResult.Matched -> ByokPasteResult(if (draft.presetId == found.presetId) draft else select(found.presetId))
        is KeyDetectionResult.Ambiguous -> if (draft.presetId in found.candidateIds) ByokPasteResult(draft)
            else ByokPasteResult(ByokWizardDraft(), candidates = found.candidateIds)
        is KeyDetectionResult.Invalid -> ByokPasteResult(draft, error = found.reason)
        KeyDetectionResult.Empty -> ByokPasteResult(draft, error = "剪贴板里没有密钥")
    }

    fun allowManual(result: DirectRelayTestResult?) = result?.diagnostic?.allowManualModelSave == true
    fun canSave(draft: ByokWizardDraft, result: DirectRelayTestResult?, requireHttps: Boolean) =
        draft.preset != null && isDirectRelayModelId(draft.model.trim()) && (result?.ok == true || allowManual(result)) &&
            ByokProviderCatalog.validateBaseUrl(draft.baseUrl, requireHttps).isSuccess &&
            (draft.temperature.isBlank() || draft.temperature.toDoubleOrNull()?.let { it in 0.0..2.0 } == true) &&
            (draft.maxTokens.isBlank() || draft.maxTokens.toIntOrNull()?.let { it in 256..65536 } == true)
}
