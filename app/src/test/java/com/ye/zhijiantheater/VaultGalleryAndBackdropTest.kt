package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.cardimport.CardImageSanitizer
import com.ye.zhijiantheater.data.local.VaultAssetEntity
import com.ye.zhijiantheater.data.local.VaultGalleryDao
import com.ye.zhijiantheater.data.local.VaultMessageEntity
import com.ye.zhijiantheater.data.local.VaultNovelEntity
import com.ye.zhijiantheater.data.local.VaultSessionEntity
import com.ye.zhijiantheater.data.vault.VaultBlobMutationLock
import com.ye.zhijiantheater.data.vault.VaultBlobStore
import com.ye.zhijiantheater.data.vault.VaultGalleryStore
import com.ye.zhijiantheater.data.vault.VaultImageTarget
import com.ye.zhijiantheater.data.vault.VaultReadModelMapper
import com.ye.zhijiantheater.ui.GalleryManageController
import com.ye.zhijiantheater.ui.components.BackdropVeilLogic
import java.io.ByteArrayInputStream
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultGalleryAndBackdropTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test fun localGalleryFullLifecycleUpdatesBackdropAvatarsLabelAndCleansOrphanBlobs() = runBlocking {
        val tempRoot = Files.createTempDirectory("gallery-store-test-").toFile()
        try {
            val blobsDir = tempRoot.resolve("blobs")
            val stagingDir = tempRoot.resolve("staging")
            val blobs = VaultBlobStore(blobsDir)
            val dao = FakeVaultGalleryDao(
                owner = "local:default",
                novel = VaultNovelEntity(bookId = "book_1", legacyProjectId = "book_1", title = "夜雨重逢"),
            )
            var invalidations = 0
            val copySanitizer = CardImageSanitizer { src, dst, _, _ -> src.copyTo(dst, overwrite = true) }
            val store = VaultGalleryStore(
                dao = dao,
                blobs = blobs,
                mutationLock = VaultBlobMutationLock(),
                invalidateIndex = { invalidations++ },
                sanitizer = copySanitizer,
            )

            val importedA = store.importImage(
                projectId = "book_1",
                ownerKey = "local:default",
                openStream = { ByteArrayInputStream("fake-jpeg-A".toByteArray()) },
                rawLabel = "窗前\n侧影",
                stagingDir = stagingDir,
            )
            assertTrue(importedA.ok)
            val fileA = requireNotNull(importedA.item?.filename)
            assertEquals("窗前 侧影", importedA.item?.label)
            assertEquals(1, blobs.stats().fileCount)

            val importedB = store.importImage(
                projectId = "book_1",
                ownerKey = "local:default",
                openStream = { ByteArrayInputStream("fake-jpeg-B".toByteArray()) },
                rawLabel = "雨巷背影",
                stagingDir = stagingDir,
            )
            assertTrue(importedB.ok)
            val fileB = requireNotNull(importedB.item?.filename)
            assertEquals(2, blobs.stats().fileCount)

            // Set backdrop, heroine avatar & player avatar
            val bgRes = store.setBackdrop("book_1", "local:default", fileA)
            assertTrue(bgRes.ok && bgRes.bgEnabled)
            assertEquals("gallery:$fileA", dao.novel.coverBgAssetKey)
            assertTrue(dao.novel.bgEnabled)

            val heroRes = store.setRoleAvatar("book_1", "local:default", fileA, isHeroine = true)
            assertTrue(heroRes.ok)
            assertEquals("gallery:$fileA", dao.novel.heroineAvatarAssetKey)

            val playerRes = store.setRoleAvatar("book_1", "local:default", fileB, isHeroine = false)
            assertTrue(playerRes.ok)
            assertEquals("gallery:$fileB", dao.novel.playerAvatarAssetKey)

            // Rename
            assertTrue(store.renameImage("book_1", "local:default", fileA, "  霓虹长夜  "))
            assertEquals("霓虹长夜", dao.findAssetByFileParam("book_1", fileA)?.label)

            // Delete active backdrop + heroine avatar: clears dangling refs and prunes orphan blob
            val delA = store.deleteImages("book_1", "local:default", listOf(VaultImageTarget(fileParam = fileA)))
            assertTrue(delA.ok)
            assertEquals(1, delA.deletedCount)
            assertTrue(delA.clearedBackdrop)
            assertTrue(delA.clearedHeroineAvatar)
            assertFalse(delA.clearedPlayerAvatar)
            assertEquals("", dao.novel.coverBgAssetKey)
            assertFalse(dao.novel.bgEnabled)
            assertEquals("", dao.novel.heroineAvatarAssetKey)
            assertEquals("gallery:$fileB", dao.novel.playerAvatarAssetKey)
            assertEquals(1, blobs.stats().fileCount)
            assertTrue(invalidations >= 5)

            // Regression: deleting a literal "scene:" filename must never wipe unrelated non-scene assets
            val emptyScenePrefixDel = store.deleteImages("book_1", "local:default", listOf(VaultImageTarget(fileParam = "scene:")))
            assertFalse(emptyScenePrefixDel.ok)
            assertNotNull(dao.findAssetByFileParam("book_1", fileB))
            assertEquals(1, blobs.stats().fileCount)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test fun offlineTheaterExposesImportedCardBackgroundAndAvatarInGallery() = runBlocking {
        val novel = VaultNovelEntity(
            bookId = "card_1",
            legacyProjectId = "card_1",
            title = "风雪故人",
            coverBgAssetKey = "background",
            heroineAvatarAssetKey = "avatar",
            bgEnabled = true,
        )
        val assets = listOf(
            VaultAssetEntity(
                bookId = "card_1", assetKey = "background", kind = "background", fileParam = "cover.jpg",
                downloadPath = "/__app_api/image?project=card_1&file=cover.jpg", localReady = true,
            ),
            VaultAssetEntity(
                bookId = "card_1", assetKey = "avatar", kind = "avatar", fileParam = "avatar.jpg",
                downloadPath = "/__app_api/image?project=card_1&file=avatar.jpg", localReady = true,
            ),
        )
        val theater = VaultReadModelMapper.toOfflineTheater(
            novel = novel,
            loreEntries = emptyList(),
            sessions = emptyList(),
            requestedSessionId = null,
            requestedSource = "local",
            messagesLoader = { emptyList() },
            assets = assets,
            json = json,
            limit = 40,
            standaloneMode = true,
        )
        assertEquals(2, theater.gallery.size)
        assertEquals("书封底图", theater.gallery.first { it.filename == "cover.jpg" }.label)
        assertEquals("角色立绘", theater.gallery.first { it.filename == "avatar.jpg" }.label)
        assertEquals("cover.jpg", theater.bgImageFile)
        assertEquals("avatar.jpg", theater.heroineAvatarFile)
    }

    @Test fun imageRefAndOpacityClampingHandleEdgeCases() {
        assertEquals("scene:sc_1234_abcd", GalleryManageController.resolveImageRef(null, "sc_1234_abcd"))
        assertEquals("portrait.png", GalleryManageController.resolveImageRef("portrait.png", null))
        assertEquals("scene:sc_1234_abcd", GalleryManageController.resolveImageRef("portrait.png", "sc_1234_abcd"))
        assertEquals("", GalleryManageController.resolveImageRef(" ", null))

        assertEquals(BackdropVeilLogic.DEFAULT_OPACITY, BackdropVeilLogic.clampOpacity(Float.NaN), 0f)
        assertEquals(BackdropVeilLogic.MIN_OPACITY, BackdropVeilLogic.clampOpacity(-1f), 0f)
        assertEquals(BackdropVeilLogic.MAX_OPACITY, BackdropVeilLogic.clampOpacity(2f), 0f)
        assertNotNull(VaultGalleryStore.sanitizeLabel("a".repeat(120)).takeIf { it.length == 60 })
    }
}

private class FakeVaultGalleryDao(
    private val owner: String,
    var novel: VaultNovelEntity,
) : VaultGalleryDao {
    private val assets = linkedMapOf<String, VaultAssetEntity>()

    override suspend fun findOwnedNovel(projectId: String, owner: String): VaultNovelEntity? =
        novel.takeIf { owner == this.owner && (it.bookId == projectId || it.legacyProjectId == projectId) }

    override suspend fun listAssets(bookId: String): List<VaultAssetEntity> =
        assets.values.filter { it.bookId == bookId }

    override suspend fun findAssetByFileParam(bookId: String, fileParam: String): VaultAssetEntity? =
        assets.values.firstOrNull { it.bookId == bookId && it.fileParam == fileParam }

    override suspend fun findAssetBySceneId(bookId: String, sceneId: String): VaultAssetEntity? =
        assets.values.firstOrNull { it.bookId == bookId && it.sceneId == sceneId }

    override suspend fun upsertAsset(asset: VaultAssetEntity) {
        assets[asset.assetKey] = asset
    }

    override suspend fun updateAssetLabel(bookId: String, assetKey: String, label: String, caption: String): Int {
        val existing = assets[assetKey]?.takeIf { it.bookId == bookId } ?: return 0
        assets[assetKey] = existing.copy(label = label, caption = caption)
        return 1
    }

    override suspend fun deleteAssets(bookId: String, assetKeys: List<String>): Int {
        var count = 0
        for (key in assetKeys) {
            if (assets[key]?.bookId == bookId) {
                assets.remove(key)
                count++
            }
        }
        return count
    }

    override suspend fun updateNovelMedia(
        bookId: String,
        coverBgAssetKey: String,
        bgEnabled: Boolean,
        heroineAvatarAssetKey: String,
        playerAvatarAssetKey: String,
        prefsJson: String,
        updatedAtMs: Long,
    ) {
        if (novel.bookId == bookId) {
            novel = novel.copy(
                coverBgAssetKey = coverBgAssetKey,
                bgEnabled = bgEnabled,
                heroineAvatarAssetKey = heroineAvatarAssetKey,
                playerAvatarAssetKey = playerAvatarAssetKey,
                prefsJson = prefsJson,
                lastUpdatedMs = updatedAtMs,
            )
        }
    }

    override suspend fun referencedHashes(): List<String> = assets.values.map { it.sha256 }.distinct()

    override suspend fun listSessions(bookId: String): List<VaultSessionEntity> = emptyList()

    override suspend fun listMessages(bookId: String, sessionId: String): List<VaultMessageEntity> = emptyList()
}
