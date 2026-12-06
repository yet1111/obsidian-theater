package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.backup.BackupArchive
import com.ye.zhijiantheater.data.backup.BackupKdf
import com.ye.zhijiantheater.data.backup.BackupKdfProfile
import com.ye.zhijiantheater.data.backup.RoomBackupStore
import com.ye.zhijiantheater.data.backup.VaultBackupManager
import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.relay.DirectRelayClient
import com.ye.zhijiantheater.data.vault.*
import com.ye.zhijiantheater.data.workspace.AppEdition
import com.ye.zhijiantheater.data.workspace.Workspace
import com.ye.zhijiantheater.data.workspace.WorkspaceHolder
import com.ye.zhijiantheater.ui.screens.home.MemoryModelSummaryLogic
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

internal class CoreMemoryDossierAndModelTest : LocalPromptReplayFixture() {

    @Test fun formLogicValidatesAllSixCategoriesAndProjectsSortedFacts() {
        val stop = CoreMemoryFormLogic.buildPayload(CoreFactDraft(CoreFactCategory.STOP_POINT, text = "  雨夜码头告别  "))
        assertTrue(stop is CoreFormCheck.Valid)
        assertEquals("雨夜码头告别", (stop as CoreFormCheck.Valid).payload.text)

        assertTrue(CoreMemoryFormLogic.buildPayload(CoreFactDraft(CoreFactCategory.STOP_POINT, text = "   ")) is CoreFormCheck.Invalid)
        assertTrue(CoreMemoryFormLogic.buildPayload(CoreFactDraft(CoreFactCategory.CAST, name = "")) is CoreFormCheck.Invalid)
        assertTrue(CoreMemoryFormLogic.buildPayload(CoreFactDraft(CoreFactCategory.ECHO, title = "x".repeat(40))) is CoreFormCheck.Invalid)

        val cast = CoreMemoryFormLogic.buildPayload(
            CoreFactDraft(CoreFactCategory.CAST, name = "林叔", role = "老船工", relation = "暗中照拂"),
        )
        assertTrue(cast is CoreFormCheck.Valid)
        assertEquals("林叔", (cast as CoreFormCheck.Valid).payload.name)

        val know = CoreMemoryFormLogic.buildPayload(
            CoreFactDraft(CoreFactCategory.KNOWLEDGE, actor = "沈舟", kind = "BLIND_SPOT", text = "不知信已被藏起"),
        )
        assertTrue(know is CoreFormCheck.Valid)
        assertEquals("BLIND_SPOT", (know as CoreFormCheck.Valid).payload.kind)

        val e1 = sampleEvent("e1", 1, CoreFactCategory.ARRANGEMENT, "arr:111111111111", CoreEventOp.UPSERT)
        val e2 = sampleEvent("e2", 2, CoreFactCategory.ARRANGEMENT, "arr:222222222222", CoreEventOp.RESOLVE)
        val e3 = sampleEvent("e3", 3, CoreFactCategory.ARRANGEMENT, "arr:333333333333", CoreEventOp.REMOVE)
        val snap = CoreMemorySnapshot(
            facts = mapOf(
                e1.factKey to CoreFact(e1, CoreEventPayload(text = "进行中约定"), resolved = false, removed = false),
                e2.factKey to CoreFact(e2, CoreEventPayload(text = "已兑现约定"), resolved = true, removed = false),
                e3.factKey to CoreFact(e3, null, resolved = false, removed = true),
            ),
            versions = mapOf(e1.factKey to 1L, e2.factKey to 2L, e3.factKey to 3L),
            manualLocked = setOf(e1.factKey),
        )
        val projected = CoreMemoryFormLogic.project(snap)
        assertEquals(listOf("arr:111111111111", "arr:222222222222"), projected.arrangements.map { it.event.factKey })
        assertEquals(setOf("arr:111111111111"), projected.manualLocked)
    }

    @Test fun dossierViewDistinguishesEmptyEditableBaselineExplicitEmptyAndStaleManual() = runBlocking {
        val owner = Workspace.Local("u1").ownerKey
        val holder = WorkspaceHolder(Workspace.Local("u1"))
        val books = ChapterDao("book_phys", owner)
        books.upsertNovel(VaultNovelEntity(bookId = "book_phys", legacyProjectId = "legacy_proj", name = "测试"))
        val episodes = MemoryEpisodeDao()
        val coreDao = MemoryCoreDao()
        val replay = MemoryPromptReplayDao()
        val store = CoreMemoryStore(coreDao, books, episodes, replay, VaultTransactionRunner.DIRECT, holder, SessionExecutionGate())

        val emptySession = VaultSessionEntity("book_phys", "s1", "local", headMsgId = "")
        books.upsertSession(emptySession)
        val emptyView = store.dossierView(owner, "legacy_proj", "s1")
        assertEquals("book_phys", emptyView.scope.bookId)
        assertTrue(emptyView.state is CoreDossierState.BaselineFallback)
        assertTrue(emptyView.emptySession)
        assertFalse(emptyView.canEdit)

        val greeting = VaultMessageEntity("book_phys", "s1", "g1", 0, "", "assistant", "开场雨夜", kind = CARD_GREETING_KIND)
        books.nodes.add(greeting)
        books.upsertSession(emptySession.copy(headMsgId = "g1"))
        val baselineView = store.dossierView(owner, "legacy_proj", "s1")
        assertTrue(baselineView.state is CoreDossierState.BaselineFallback)
        assertFalse(baselineView.emptySession)
        assertTrue(baselineView.canEdit)

        val ctx = store.editContext(SessionScopeKey(owner, "book_phys", "s1"), "stop_point")
        store.edit(ctx, CoreFactCategory.STOP_POINT, CoreEventOp.UPSERT, CoreEventPayload(text = "旧书店门前"))
        val liveView = store.dossierView(owner, "legacy_proj", "s1")
        assertTrue(liveView.state is CoreDossierState.Live)

        val ctx2 = store.editContext(SessionScopeKey(owner, "book_phys", "s1"), "stop_point")
        store.edit(ctx2, CoreFactCategory.STOP_POINT, CoreEventOp.REMOVE, null)
        val explicitEmpty = store.dossierView(owner, "legacy_proj", "s1")
        assertTrue(explicitEmpty.state is CoreDossierState.Live)
        assertTrue(CoreMemoryFormLogic.project((explicitEmpty.state as CoreDossierState.Live).snapshot).isEmpty)

        coreDao.insert(
            listOf(
                VaultCoreEventEntity(
                    owner, "book_phys", "s1", "stale_m", "g1", null, null, "0".repeat(64), 99, 0,
                    CoreFactCategory.RELATION, "relation", CoreEventOp.UPSERT, CoreEventOrigin.MANUAL, CoreEventStatus.STALE,
                    Json.encodeToString(CoreEventPayload(text = "修订前手工记录")), 1, 1,
                ),
            ),
        )
        val withStale = store.dossierView(owner, "legacy_proj", "s1")
        assertEquals(1, withStale.staleManualItems.size)
        assertEquals("修订前手工记录", withStale.staleManualItems.single().payload.text)

        val current = requireNotNull(books.findSession("book_phys", "s1"))
        books.upsertSession(current.copy(archived = true))
        val archivedView = store.dossierView(owner, "legacy_proj", "s1")
        assertFalse(archivedView.canEdit)
        assertTrue(archivedView.archived)

        books.upsertSession(current.copy(archived = false, headMsgId = "missing_head"))
        val corruptedView = store.dossierView(owner, "legacy_proj", "s1")
        assertTrue(corruptedView.state is CoreDossierState.InvalidBranch)
        assertFalse(corruptedView.canEdit)
    }

    @Test fun dedicatedMemoryModelResolvesSupportedOverrideAndFallsBackSafely() = runBlocking {
        val owner = Workspace.Local("u1").ownerKey
        val holder = WorkspaceHolder(Workspace.Local("u1"))
        val creds = VaultRelayCredentialStore(temp.newFolder().resolve("relay.enc.json"), testCodec(), json)
        val saved = creds.upsertLocalProfile(
            owner, null, "Gemini站", "gemini", "https://example.com",
            secretKey, "gemini-3-pro", listOf("gemini-3-pro", "gemini-2.5-flash"),
            "auto", null, null, true, "system",
        )
        var overrideModel = "relay:${saved.id}:gemini-2.5-flash"
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val engine = EpisodeMemoryEngine(
                MemoryEpisodeDao(), ChapterDao("book1", owner), MemoryPromptReplayDao(),
                VaultTransactionRunner.DIRECT, holder, scope,
                creds, DirectRelayClient(json = json), memoryModelOverride = { overrideModel },
            )

            assertFalse(EpisodeMemoryEngine.supportsProfileModel(saved, "gemini-3-pro"))
            assertTrue(EpisodeMemoryEngine.supportsProfileModel(saved, "gemini-2.5-flash"))

            val (resolved1, used1) = engine.resolveEffectiveModel(owner, "relay:${saved.id}:gemini-3-pro")
            assertEquals("relay:${saved.id}:gemini-2.5-flash", resolved1)
            assertTrue(used1)

            val summary1 = MemoryModelSummaryLogic.summarize(overrideModel, "relay:${saved.id}:gemini-3-pro", listOf(saved))
            assertTrue(summary1.dedicatedActive)
            assertEquals("专用", summary1.badge)

            overrideModel = "relay:${saved.id}:gemini-3-pro"
            val (resolved2, used2) = engine.resolveEffectiveModel(owner, "relay:${saved.id}:gemini-2.5-flash")
            assertEquals("relay:${saved.id}:gemini-2.5-flash", resolved2)
            assertFalse(used2)

            val summary2 = MemoryModelSummaryLogic.summarize("relay:deleted:foo", "relay:${saved.id}:gemini-2.5-flash", listOf(saved))
            assertFalse(summary2.dedicatedActive)
            assertEquals("已回落", summary2.badge)
        } finally {
            scope.cancel()
        }
    }

    @Test fun inspectBackupRejectsCoreV3ArchiveUpfrontOnAuthorEdition() = runBlocking {
        val source = Workspace.Local("src")
        val dao = MemoryBackupDao()
        val cards = MemoryEpisodeDao()
        val core = MemoryCoreDao()
        val blobs = VaultBlobStore(temp.newFolder())
        val store = RoomBackupStore(dao, blobs, episodeDao = cards, coreDao = core)
        val story = episodeStory(1)
        val hashes = EpisodeTree.hashes(story)
        dao.insertNovel(listOf(VaultNovelEntity("book1", momentJson = null)))
        dao.insertStates(listOf(LocalStateEntity("vault.owner.book1", source.ownerKey, 1)))
        dao.insertSession(listOf(VaultSessionEntity("book1", "s", "local", headMsgId = "a1")))
        dao.insertMessage(story)
        core.insert(
            listOf(
                VaultCoreEventEntity(
                    source.ownerKey, "book1", "s", "e1", "a1", null, null, hashes.getValue("a1"), 1, 0,
                    CoreFactCategory.STOP_POINT, "stop_point", CoreEventOp.UPSERT, CoreEventOrigin.MANUAL,
                    CoreEventStatus.ACTIVE, Json.encodeToString(CoreEventPayload(text = "雨夜停点")), 1, 1,
                ),
            ),
        )
        val kdf = BackupKdf { _, salt, password, out ->
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(salt)
            digest.digest(password).copyInto(out)
        }
        val buf = ByteArrayOutputStream()
        BackupArchive(kdf) { Long.MAX_VALUE }.write(
            buf, temp.newFolder(), "pw".toByteArray(), BackupKdfProfile.COMPAT, store.snapshot(source),
        ) { error("no blobs") }

        val enabledManager = VaultBackupManager(
            dao, blobs, VaultBlobMutationLock(), temp.newFolder(), {}, kdf,
            episodeDao = cards, coreDao = core,
        )
        assertTrue(runCatching { enabledManager.inspectBackup(buf.toByteArray().inputStream(), "pw".toByteArray()) }.isSuccess)
        val disabledManager = VaultBackupManager(
            dao, blobs, VaultBlobMutationLock(), temp.newFolder(), {}, kdf,
            episodeDao = cards, coreDao = null,
        )
        assertTrue(runCatching { disabledManager.inspectBackup(buf.toByteArray().inputStream(), "pw".toByteArray()) }.isFailure)
    }

    private fun sampleEvent(
        id: String,
        seq: Long,
        category: CoreFactCategory,
        factKey: String,
        op: CoreEventOp,
    ) = VaultCoreEventEntity(
        "local:u", "b", "s", id, "a1", null, null, "0".repeat(64), seq, 0,
        category, factKey, op, CoreEventOrigin.MANUAL, CoreEventStatus.ACTIVE, null, 1, 1,
    )
}
