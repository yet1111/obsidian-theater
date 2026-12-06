package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.relay.*
import com.ye.zhijiantheater.ui.screens.sheets.*
import org.junit.Assert.*
import org.junit.Test

class ByokWizardLogicTest {
    @Test fun pasteKeepsAnExplicitCompatibleChoiceAndAsksForAmbiguousOrigins() {
        val selected = ByokWizardLogic.select("deepseek")
        assertEquals(selected, ByokWizardLogic.paste(selected, "sk-example").draft)
        val ambiguous = ByokWizardLogic.paste(ByokWizardDraft(), "sk-example")
        assertTrue("deepseek" in ambiguous.candidates && ambiguous.draft.presetId.isEmpty())
        val detected = ByokWizardLogic.paste(selected, "sk-ant-example").draft
        assertEquals(ByokWizardLogic.select("anthropic"), detected)
    }

    @Test fun unsupportedModelListsRequireExplicitModelAndPublicHttps() {
        val draft = ByokWizardLogic.select("custom").copy(baseUrl = "https://example.org")
        for (code in listOf(404, 405, 501, 401)) {
            val result = DirectRelayTestResult(false, diagnostic = ByokErrorTranslator.translateHttp(code, "", ""))
            assertEquals(code != 401, ByokWizardLogic.allowManual(result))
            assertFalse(ByokWizardLogic.canSave(draft, result, true))
            assertFalse(ByokWizardLogic.canSave(draft.copy(model = "模型 昵称"), result, true))
            assertEquals(code != 401, ByokWizardLogic.canSave(draft.copy(model = "story"), result, true))
            assertFalse(ByokWizardLogic.canSave(draft.copy(model = "story", baseUrl = "http://example.org"), result, true))
        }
    }
}
