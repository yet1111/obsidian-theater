package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.cardimport.CardPostHistoryLogic
import com.ye.zhijiantheater.data.cardimport.CharacterCardExporter
import com.ye.zhijiantheater.data.cardimport.CharacterCardNormalizer
import com.ye.zhijiantheater.data.local.VaultLoreEntryEntity
import com.ye.zhijiantheater.data.local.VaultNovelEntity
import com.ye.zhijiantheater.data.vault.LocalLorebookEngine
import com.ye.zhijiantheater.data.vault.LocalPromptAssembler
import com.ye.zhijiantheater.data.vault.LocalPromptCacheLogic
import com.ye.zhijiantheater.data.vault.SavedBookCardDetail
import com.ye.zhijiantheater.data.vault.SavedCardLoreItem
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StCompatAndExportTest {
    private val json = Json

    @Test
    fun postHistoryInstructionsStayOutOfSystemPrefixAndInjectAtTail() {
        val raw = """
            {
              "spec": "chara_card_v2",
              "spec_version": "2.0",
              "data": {
                "name": "沈瓷",
                "description": "雨夜旧书店店主。",
                "post_history_instructions": "每段结尾保持克制留白，勿替 {{user}} 决定台词。",
                "first_mes": "门铃轻响。"
              }
            }
        """.trimIndent()
        val card = CharacterCardNormalizer.normalize(raw, player = "林栖")
        val (main, tail) = CardPostHistoryLogic.split(card.geminiMd)
        assertTrue(main.contains("雨夜旧书店店主"))
        assertFalse(main.contains("克制留白"))
        assertEquals("每段结尾保持克制留白，勿替 林栖 决定台词。", tail)

        val novel = VaultNovelEntity(
            bookId = "b1",
            title = "雨夜书店",
            heroineName = "沈瓷",
            playerName = "林栖",
            geminiMd = card.geminiMd,
        )
        val assembled = LocalPromptAssembler.assemble(
            novel = novel,
            files = emptyMap(),
            prior = emptyList(),
            message = "我收起雨伞推门进来。",
            recapSnapshot = "",
            matchedLore = emptyList(),
            directorNotes = emptyList(),
            json = json,
        )
        assertFalse(assembled.systemPrompt.contains("克制留白"))
        assertTrue(assembled.turns.last().content.contains("贴底写作约束"))
        assertTrue(assembled.turns.last().content.contains("勿替 林栖 决定台词"))

        val cached = LocalPromptCacheLogic.resolveFreshTurn(
            novel = novel,
            files = emptyMap(),
            currentArchiveRev = "",
            prior = emptyList(),
            currentUserMsgId = "m1",
            userMessage = "我收起雨伞推门进来。",
            recapSnapshot = "",
            loreEntries = emptyList(),
            legacyLastHitTurns = emptyMap(),
            directorNotes = emptyList(),
            requestedLayoutMode = "system",
            sessionSnapshot = null,
            turnSnapshots = emptyList(),
            json = json,
        )
        assertFalse(cached.systemPrompt.contains("克制留白"))
        assertTrue(cached.renderedUserText.contains("勿替 林栖 决定台词"))
    }

    @Test
    fun recursiveLorebookScanTriggersSecondHopEntriesWithinLimit() {
        val e1 = VaultLoreEntryEntity(
            bookId = "b1",
            entryId = "lore_1",
            title = "青铜钥匙",
            priority = 10,
            maxStage = 99,
            keywordsJson = json.encodeToString(listOf("钥匙")),
            content = "这把钥匙能打开钟楼暗室。",
        )
        val e2 = VaultLoreEntryEntity(
            bookId = "b1",
            entryId = "lore_2",
            title = "钟楼暗室",
            priority = 8,
            maxStage = 99,
            keywordsJson = json.encodeToString(listOf("钟楼暗室")),
            content = "暗室墙上刻着十年前的密约。",
        )
        val e3 = VaultLoreEntryEntity(
            bookId = "b1",
            entryId = "lore_3",
            title = "十年前密约",
            priority = 5,
            maxStage = 99,
            keywordsJson = json.encodeToString(listOf("密约")),
            content = "超深第三跳内容。",
        )
        val twoHop = LocalLorebookEngine.match(
            entries = listOf(e1, e2, e3),
            queryTexts = listOf("我摸出兜里的钥匙"),
            currentStage = 1,
            currentTurn = 3,
            lastHitTurns = emptyMap(),
            json = json,
            maxRecursionDepth = 2,
        )
        assertEquals(listOf("lore_1", "lore_2"), twoHop.map { it.entryId })

        val oneHopOnly = LocalLorebookEngine.match(
            entries = listOf(e1, e2, e3),
            queryTexts = listOf("我摸出兜里的钥匙"),
            currentStage = 1,
            currentTurn = 3,
            lastHitTurns = emptyMap(),
            json = json,
            maxRecursionDepth = 1,
        )
        assertEquals(listOf("lore_1"), oneHopOnly.map { it.entryId })
    }

    @Test
    fun exportV2CardJsonRoundTripsCleanlyThroughNormalizer() {
        val packedGemini = CardPostHistoryLogic.pack("冷静克制的古典琴师。", "保持现代现实主义文风。")
        val detail = SavedBookCardDetail(
            projectId = "book_export_1",
            title = "松风听雨",
            heroineName = "许清和",
            playerName = "我",
            sourceLabel = "指尖剧场原创",
            tags = listOf("都市", "慢热"),
            geminiMd = packedGemini,
            loreEntries = listOf(
                SavedCardLoreItem(
                    title = "老琴房",
                    category = "location",
                    keywords = listOf("琴房", "古琴"),
                    content = "巷尾二楼朝北的木窗房间。",
                    enabled = true,
                ),
            ),
            openingGreeting = "窗外雨声渐密，她抬眼看你。",
            alternateGreetings = listOf("窗外雨声渐密，她抬眼看你。", "琴弦微颤，茶香刚散。"),
            canRename = true,
        )
        assertEquals("松风_听雨_v2.json", CharacterCardExporter.suggestedFilename("松风/听雨"))
        val exported = CharacterCardExporter.buildV2CardJson(detail)
        val imported = CharacterCardNormalizer.normalize(exported, player = "我")
        assertEquals("许清和", imported.name)
        assertEquals("窗外雨声渐密，她抬眼看你。", imported.firstGreeting)
        assertEquals(listOf("琴弦微颤，茶香刚散。"), imported.alternateGreetings)
        assertEquals(listOf("都市", "慢热"), imported.tags)
        assertEquals(1, imported.lore.size)
        assertEquals("老琴房", imported.lore.single().entry.title)
        val (main, tail) = CardPostHistoryLogic.split(imported.geminiMd)
        assertTrue(main.contains("冷静克制的古典琴师"))
        assertEquals("保持现代现实主义文风。", tail)
    }
}
