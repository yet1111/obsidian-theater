package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.cardimport.CardImageRole
import com.ye.zhijiantheater.data.cardimport.CardImportDestination
import com.ye.zhijiantheater.data.cardimport.CardImportPreview
import com.ye.zhijiantheater.data.cardimport.ImportedCardAsset
import com.ye.zhijiantheater.data.cardimport.ImportedCharacterCard
import com.ye.zhijiantheater.data.cardimport.ImportedLoreItem
import com.ye.zhijiantheater.data.cardimport.MacCardImportLogic
import com.ye.zhijiantheater.data.local.VaultLoreEntryEntity
import com.ye.zhijiantheater.data.network.TransportMode
import com.ye.zhijiantheater.data.relay.DirectImageLogic
import com.ye.zhijiantheater.data.relay.ExtractedImagePayload
import java.util.Base64
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MacCardImportLogicTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun resolveDestinationKeepsMacOnlineAndFallsBackWhenOfflineOrPublic() {
        assertEquals(
            CardImportDestination.MAC_ONLINE,
            MacCardImportLogic.resolveDestination(true, false, TransportMode.USB),
        )
        assertEquals(
            CardImportDestination.MAC_ONLINE,
            MacCardImportLogic.resolveDestination(true, false, TransportMode.WIFI),
        )
        assertEquals(
            CardImportDestination.LOCAL_OFFLINE_FALLBACK,
            MacCardImportLogic.resolveDestination(true, false, TransportMode.OFFLINE),
        )
        assertEquals(
            CardImportDestination.LOCAL_ONLY,
            MacCardImportLogic.resolveDestination(true, true, TransportMode.WIFI),
        )
        assertEquals(
            CardImportDestination.LOCAL_ONLY,
            MacCardImportLogic.resolveDestination(false, false, TransportMode.WIFI),
        )
    }

    @Test
    fun buildImportPayloadEncodesSelectedGreetingLoreAndSanitizedImages() {
        val stage = folder.newFolder("stage")
        val coverFile = stage.resolve("cover.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val avatarFile = stage.resolve("avatar.jpg").apply { writeBytes(byteArrayOf(5, 6, 7, 8)) }
        val lore = listOf(
            ImportedLoreItem(
                VaultLoreEntryEntity(
                    bookId = "",
                    entryId = "e1",
                    title = "旧书铺",
                    category = "background",
                    priority = 60,
                    minStage = 0,
                    maxStage = 7,
                    keywordsJson = """["书铺",{"text":"巷口"}]""",
                    content = "巷口老书店。",
                    enabled = true,
                    constant = false,
                ),
            ),
            ImportedLoreItem(
                VaultLoreEntryEntity(
                    bookId = "",
                    entryId = "e2",
                    title = "禁用条目",
                    content = "不导出",
                    enabled = false,
                ),
            ),
        )
        val card = ImportedCharacterCard(
            name = "沈知晚",
            player = "陈屿",
            specVersion = "3.0",
            fingerprint = "fp1",
            creator = "ye",
            tags = listOf("都市"),
            extensionsSummaryJson = "[]",
            geminiMd = "# 沈知晚\n设定正文",
            firstGreeting = "第一句开场",
            alternateGreetings = listOf("第二句开场"),
            lore = lore,
            files = emptyMap(),
            archiveRev = "rev1",
            assetUris = emptyMap(),
            warnings = emptyList(),
            bookTitle = "晚风书屋",
        )
        val preview = CardImportPreview(
            card = card,
            sourceFormat = "png",
            assets = listOf(
                ImportedCardAsset(CardImageRole.COVER, coverFile, "sha_c"),
                ImportedCardAsset(CardImageRole.AVATAR, avatarFile, "sha_a"),
            ),
            staging = stage,
        )
        preview.use {
            val payload = MacCardImportLogic.buildImportPayload(it, selectedGreetingIndex = 1)
            assertEquals("晚风书屋", payload["title"]?.jsonPrimitive?.content)
            assertEquals("沈知晚", payload["heroineName"]?.jsonPrimitive?.content)
            assertEquals("陈屿", payload["playerName"]?.jsonPrimitive?.content)
            assertEquals("第二句开场", payload["openingGreeting"]?.jsonPrimitive?.content)
            val loreArr = payload["lore"]?.jsonArray
            assertEquals(1, loreArr?.size)
            val kws = loreArr?.first()?.jsonObject?.get("keywords")?.jsonArray?.map { k -> k.jsonPrimitive.content }
            assertEquals(listOf("书铺", "巷口"), kws)
            assertArrayEquals(
                byteArrayOf(1, 2, 3, 4),
                Base64.getDecoder().decode(payload["coverBase64"]?.jsonPrimitive?.content),
            )
            assertArrayEquals(
                byteArrayOf(5, 6, 7, 8),
                Base64.getDecoder().decode(payload["avatarBase64"]?.jsonPrimitive?.content),
            )
        }
    }

    @Test
    fun decodeBoundedBase64NormalizesUrlSafeAndUnpaddedPayloads() {
        val raw = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0xFB.toByte(), 0xFF.toByte(), 0xFE.toByte())
        val urlSafeUnpadded = Base64.getUrlEncoder().withoutPadding().encodeToString(raw)
        val res = DirectImageLogic.decodeBoundedBase64("data:image/png;base64,$urlSafeUnpadded")
        assertTrue(res.isSuccess)
        val payload = res.getOrThrow() as ExtractedImagePayload.InlineBytes
        assertArrayEquals(raw, payload.bytes)
    }
}
