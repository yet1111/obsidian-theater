package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.VaultLoreEntryEntity
import com.ye.zhijiantheater.data.local.VaultMessageEntity
import com.ye.zhijiantheater.data.local.VaultNovelEntity
import com.ye.zhijiantheater.data.local.VaultSessionEntity
import com.ye.zhijiantheater.data.vault.OfflineSessionHealthLogic
import com.ye.zhijiantheater.data.vault.VaultReadModelMapper
import com.ye.zhijiantheater.ui.M2ExperienceLogic
import com.ye.zhijiantheater.ui.screens.reader.READER_DOSSIER_MAX_EXCLUSION_DP
import com.ye.zhijiantheater.ui.screens.reader.ReaderDossierGestureLogic
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase0HardeningTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun offlineTheaterPopulatesHealthAndDrivesWaterlineThresholds() = runBlocking {
        val novel = VaultNovelEntity("book-1", title = "雪夜驿站样本", stage = 1, stopPoint = "雪夜求宿")
        val lore = listOf(
            VaultLoreEntryEntity("book-1", "l1", enabled = true, constant = true, minStage = 1, maxStage = 5, content = "古驿风雪设定".repeat(40)),
        )
        val session = VaultSessionEntity("book-1", "local_1", source = "local", turns = 34, model = "relay:demo:m1")
        val msgs = (1..34).flatMap { idx ->
            listOf(
                VaultMessageEntity("book-1", "local_1", "u$idx", orderIndex = idx * 2 - 2, role = "user", text = "推门走入风雪第 $idx 轮"),
                VaultMessageEntity("book-1", "local_1", "a$idx", orderIndex = idx * 2 - 1, role = "assistant", text = "檐下红灯摇曳，她抬头望你。".repeat(8)),
            )
        } + VaultMessageEntity("book-1", "local_1", "ooc1", orderIndex = 99, role = "assistant", text = "存档成功", isOoc = true)

        val theater = VaultReadModelMapper.toOfflineTheater(
            novel = novel,
            loreEntries = lore,
            sessions = listOf(session),
            requestedSessionId = "local_1",
            requestedSource = "local",
            messagesLoader = { msgs },
            assets = emptyList(),
            json = json,
            limit = 40,
            standaloneMode = true,
        )
        val health = requireNotNull(theater.health)
        assertTrue(health.hasStory)
        assertEquals(34, health.turns)
        assertEquals(34, health.storyTurns)
        assertEquals(35, health.calls)
        assertNull(health.cacheHitRatePct)
        assertTrue(health.totalContextTokens > 0)
        assertEquals("warn", health.advice?.level)

        val waterline = M2ExperienceLogic.computeWaterline(health)
        assertEquals("warm", waterline.level)
        assertEquals(34, waterline.turns)
        assertTrue(waterline.promptHint.isNotBlank())
    }

    @Test
    fun offlineHealthStaysQuietWhenNoStoryMessagesAndTurnsHotAtHighTurnCount() {
        val novel = VaultNovelEntity("book-2", title = "空卷")
        val emptyHealth = OfflineSessionHealthLogic.compute(novel, emptyList(), null, emptyList())
        assertFalse(emptyHealth.hasStory)
        assertEquals(0, emptyHealth.turns)
        assertEquals("info", emptyHealth.advice?.level)
        assertEquals("hidden", M2ExperienceLogic.computeWaterline(emptyHealth).level)

        val hotSession = VaultSessionEntity("book-2", "local_2", source = "local", turns = 42)
        val oneTurn = listOf(VaultMessageEntity("book-2", "local_2", "a1", role = "assistant", text = "长夜未央"))
        val hotHealth = OfflineSessionHealthLogic.compute(novel, emptyList(), hotSession, oneTurn)
        assertEquals("hot", hotHealth.advice?.level)
        assertEquals("hot", M2ExperienceLogic.computeWaterline(hotHealth).level)
        assertNotNull(hotHealth.advice?.text)
    }

    @Test
    fun dossierGestureExclusionRespectsAndroid200DpLimitAndThumbZone() {
        val density = 3.75f
        val width = 1440f
        val height = 3200f
        val rect = ReaderDossierGestureLogic.exclusionRect(width, height, density)
        assertEquals(0f, rect.left, 0f)
        assertTrue(rect.right <= 28f * density + 0.01f)
        assertTrue(rect.height <= READER_DOSSIER_MAX_EXCLUSION_DP * density + 0.01f)
        assertTrue(rect.top > height * 0.35f)
        assertTrue(rect.bottom < height - 60f * density)
        assertFalse(ReaderDossierGestureLogic.isInActiveBand(height * 0.20f, width, height, density))
        assertTrue(ReaderDossierGestureLogic.isInActiveBand(rect.center.y, width, height, density))

        val shortRect = ReaderDossierGestureLogic.exclusionRect(800f, 300f, 2f)
        assertEquals(300f, shortRect.height, 0.01f)
        assertEquals(0f, ReaderDossierGestureLogic.exclusionRect(0f, 300f, 2f).height, 0f)
    }
}
