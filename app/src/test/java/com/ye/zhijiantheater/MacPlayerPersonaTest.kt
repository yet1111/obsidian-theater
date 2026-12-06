package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.VaultBookPersonaBindingEntity
import com.ye.zhijiantheater.data.local.VaultPlayerPersonaEntity
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.data.persona.BookPersonaBindingMode
import com.ye.zhijiantheater.data.persona.EffectivePersonaSource
import com.ye.zhijiantheater.data.persona.MacPlayerPersonaOverlay
import com.ye.zhijiantheater.data.persona.PlayerPersonaPromptLogic
import com.ye.zhijiantheater.data.persona.PlayerPersonaStore
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MacPlayerPersonaTest {
    private val mask = VaultPlayerPersonaEntity(
        personaId = "p_1",
        ownerKey = "gw_mac_1",
        displayName = "陈屿",
        tagline = "夜班建筑师",
        pronouns = "他",
        personaText = "习惯慢半拍开口，随身带钢笔。",
        avatarSha256 = "a".repeat(64),
        avatarPrompt = "portrait",
        isDefault = true,
        createdAtMs = 1L,
        updatedAtMs = 2L,
    )

    @Test
    fun resolveBindingBookIdAcceptsUnsyncedMacProjectAndRejectsUnknownLocalBook() {
        assertEquals("ca0e3e34932d", PlayerPersonaStore.resolveBindingBookId("gw_mac_1", " ca0e3e34932d ", null))
        assertNull(PlayerPersonaStore.resolveBindingBookId("gw_mac_1", "   ", null))
        assertNull(PlayerPersonaStore.resolveBindingBookId("local:abc", "missing_book", null))
    }

    @Test
    fun resolveForRemoteBookAndOverlayApplySpecificDefaultAndNativeModes() {
        val specificBinding = VaultBookPersonaBindingEntity("ca0e3e34932d", "gw_mac_1", "specific", "p_1", 10L)
        val specific = PlayerPersonaPromptLogic.resolveForRemoteBook(
            fallbackPlayerName = "原主控",
            fallbackAvatarUrl = "/__app_api/image?project=ca0e3e34932d&file=orig.png",
            fallbackAvatarFile = "orig.png",
            binding = specificBinding,
            specific = mask,
            default = null,
        )
        assertEquals(EffectivePersonaSource.BOOK_SPECIFIC, specific.source)
        assertEquals("陈屿", specific.playerName)
        assertTrue(specific.avatarUrl.contains("p_1"))

        val overlaid = MacPlayerPersonaOverlay.applyIdentity(
            TheaterResponse(ok = true, playerName = "原主控", playerAvatarUrl = "/orig.png", playerAvatarFile = "orig.png"),
            specific,
        )
        assertEquals("陈屿", overlaid.playerName)
        assertEquals(specific.avatarUrl, overlaid.playerAvatarUrl)
        assertEquals("", overlaid.playerAvatarFile)

        val wire = MacPlayerPersonaOverlay.buildWirePayload(specific)
        assertEquals("陈屿", wire?.get("displayName")?.jsonPrimitive?.content)
        assertEquals("他", wire?.get("pronouns")?.jsonPrimitive?.content)
        assertEquals("习惯慢半拍开口，随身带钢笔。", wire?.get("personaText")?.jsonPrimitive?.content)

        val nativeBinding = VaultBookPersonaBindingEntity("ca0e3e34932d", "gw_mac_1", BookPersonaBindingMode.BOOK_NATIVE.wire, "", 11L)
        val nativeIdentity = PlayerPersonaPromptLogic.resolveForRemoteBook(
            fallbackPlayerName = "原主控",
            fallbackAvatarUrl = "/orig.png",
            fallbackAvatarFile = "orig.png",
            binding = nativeBinding,
            specific = null,
            default = mask,
        )
        assertEquals(EffectivePersonaSource.BOOK_NATIVE, nativeIdentity.source)
        assertEquals("原主控", nativeIdentity.playerName)
        assertNull(MacPlayerPersonaOverlay.buildWirePayload(nativeIdentity))
    }
}
