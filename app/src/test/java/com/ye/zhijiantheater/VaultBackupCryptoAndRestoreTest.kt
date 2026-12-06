package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.TheaterCacheLogic
import com.ye.zhijiantheater.data.backup.*
import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.prologue.LocalPrologueSeeder
import com.ye.zhijiantheater.data.prologue.PrologueCatalog
import com.ye.zhijiantheater.data.prologue.deletedPrologueKey
import com.ye.zhijiantheater.data.prologue.prologueProgressKey
import com.ye.zhijiantheater.data.vault.VaultBlobMutationLock
import com.ye.zhijiantheater.data.vault.VaultBlobStore
import com.ye.zhijiantheater.data.workspace.Workspace
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.Security
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VaultBackupCryptoAndRestoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val mac = Workspace.Mac("secret-gateway")
    private val local = Workspace.Local("reader")
    private val secret = "credential-canary"
    private fun password() = "vault-test".toByteArray()
    private val testKdf = BackupKdf { _, salt, pass, output ->
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(salt)
        digest.digest(pass).copyInto(output)
    }

    private inner class Fixture(root: File, kdf: BackupKdf = testKdf) {
        val dao = MemoryBackupDao()
        val blobs = VaultBlobStore(root.resolve("blobs"))
        val staging = root.resolve("staging")
        var invalidations = 0
        var space = Long.MAX_VALUE
        val manager = VaultBackupManager(dao, blobs, VaultBlobMutationLock(), staging, { invalidations++ }, kdf, { space })

        suspend fun export(workspace: Workspace = mac): ByteArray {
            val output = ByteArrayOutputStream()
            manager.exportBackup(workspace, output, password())
            return output.toByteArray()
        }

        suspend fun seed(owner: Workspace, id: String, title: String = "故事") {
            dao.insertNovel(listOf(VaultNovelEntity(id, title = title)))
            dao.insertStates(listOf(LocalStateEntity("vault.owner.$id", owner.ownerKey, 1)))
        }

        suspend fun richBook(): String {
            val id = "a.b"
            val prefs = """{"layoutMode":"book","apiKey":"$secret"}"""
            val highlights = """[{"id":"h","msgId":"leaf","text":"书签","gatewayId":"${mac.ownerKey}"}]"""
            dao.insertNovel(listOf(VaultNovelEntity(id, title = "故事", prefsJson = prefs, highlightsJson = highlights)))
            dao.insertStates(listOf(LocalStateEntity("vault.owner.$id", mac.ownerKey, 1)))
            val sid = "s:1"
            dao.insertSession(listOf(VaultSessionEntity(id, sid, "desktop", headMsgId = "leaf")))
            val base = VaultMessageEntity(id, sid, "root", text = "根消息", usageJson = """{"total_tokens":12}""")
            dao.insertMessage(listOf(base, base.copy(msgId = "leaf", parentId = "root", kind = "chat", tombstone = true,
                activeVariantId = "v", variantsJson = """[{"id":"v","text":"分支"}]""")))
            dao.insertLoreEntry(listOf(VaultLoreEntryEntity(id, "entry", enabled = false, constant = true,
                secondaryKeysJson = """["门"]""", secondaryMode = "NOT_ALL", caseSensitive = true, useRegex = true)))
            dao.insertCharacterCard(listOf(VaultCharacterCardEntity(id, "png", "3", "f", "作者", "[]", "[]", "[]", 1)))
            dao.insertArchiveSnapshot(listOf(VaultArchiveSnapshotEntity(id, "rev", sourceDevice = mac.ownerKey, envelopeJson = secret)))
            val bytes = ByteArray(CHUNK_BYTES + 91) { (it % 223).toByte() }
            val hash = blobs.writeBlob(bytes.inputStream()).first
            val asset = VaultAssetEntity(id, "cover", fileParam = "图.png", sha256 = hash, mime = "image/png",
                downloadPath = "https://mac.invalid/image?access-key=$secret")
            dao.insertAsset(listOf(asset, asset.copy(assetKey = "missing", sha256 = "0".repeat(64))))
            val draft = VaultTurnDraftEntity(mac.ownerKey, id, sid, "r", "turn", 1, 2, "send", "", "", "root", "u", "a",
                "用户", "未完成", "model", "STREAMING", secret, 123)
            dao.insertTurnDraft(listOf(draft, draft.copy(requestId = "r2", status = "INTERRUPTED"),
                draft.copy(requestId = "r3", status = "COMMITTED"), draft.copy(ownerKey = "foreign")))
            val rawDraft = TheaterCacheLogic.stateKey("draft", id)
            val localRows = listOf(
                "legacy_namespace_owner" to mac.ownerKey, "action_phrases" to """["快进"]""", rawDraft to "\"遗留\"",
                scoped(mac, "draft", id) to "\"续写\"", scoped(local, "draft", id) to "\"他人\"",
                prologueProgressKey(mac.ownerKey, id, sid) to """{"nodeId":"opening"}""", "vault.lore.$id.$sid" to """{"entry":3}""",
                scoped(mac, "colophons", id) to """[{"projectId":"a.b","coverImageUrl":"https://mac.invalid/$secret"}]""",
                scoped(mac, "anchor", id, sid) to """{"anchorMsgId":"leaf"}""",
                TheaterCacheLogic.stateKey("note", id) to "\"便笺\"", scoped(mac, "pins", id) to "[]",
                scoped(mac, "typography", id) to "{}", scoped(mac, "last_exit", id) to "19", scoped(mac, "lore_entries", id) to "[]",
            )
            val blocked = listOf("vault.relays.x", "vault.push.x", "vault.promoted.x", "vault.fork.x",
                scoped(mac, "receipts", id), scoped(mac, "stream_cursor", sid), scoped(mac, "send_notes", id, "r"),
                scoped(mac, "send_options", id, "r"))
            dao.insertStates((localRows + blocked.map { it to secret }).map { LocalStateEntity(it.first, it.second, 1) })
            return hash
        }
    }

    private fun scoped(owner: Workspace, kind: String, vararg ids: String) =
        TheaterCacheLogic.scopedKey(owner.ownerKey, TheaterCacheLogic.stateKey(kind, *ids))

    private suspend fun mustFail(block: suspend () -> Unit): Exception {
        try {
            block()
        } catch (expected: Exception) {
            return expected
        }
        throw AssertionError("Expected operation to fail")
    }

    @Test fun realKdfMatchesBothProfilesRejectsWrongPasswordAndLeavesProvidersAlone() = runBlocking {
        val providers = Security.getProviders().toList()
        val kdf = Argon2idBackupKdf { Long.MAX_VALUE }
        val vectors = mapOf(
            BackupKdfProfile.STANDARD to "abbc7b363e23816c7e771ac90d8bef633f787dbb574c5783968f86cd852b04c6",
            BackupKdfProfile.COMPAT to "6e9ed6234b5a63c95bbc9dfd2c9fd0691335a323c12379047b1951946eeb2bd3",
        )
        val f = Fixture(folder.newFolder(), kdf)
        for ((profile, vector) in vectors) {
            val pass = password()
            val output = ByteArray(32)
            kdf.derive(profile, ByteArray(16) { it.toByte() }, pass, output)
            assertEquals(vector, output.hex())
            output.fill(0)
            assertTrue(pass.all { it == 0.toByte() })
            val stream = ByteArrayOutputStream()
            f.manager.exportBackup(local, stream, password(), profile)
            val bytes = stream.toByteArray()
            assertEquals(profile, f.manager.inspectBackup(bytes.inputStream(), password()).profile)
            mustFail { f.manager.inspectBackup(bytes.inputStream(), "typo".toByteArray()) }
            val low = Argon2idBackupKdf { 0L }
            val rejected = password()
            mustFail { low.derive(profile, ByteArray(16), rejected, ByteArray(32)) }
            assertTrue(rejected.all { it == 0.toByte() })
        }
        assertEquals(providers, Security.getProviders().toList())
        assertTrue(f.staging.list().orEmpty().isEmpty())
    }

    @Test fun externalOwnerRoundTripRemapsAllTablesAndWhitelistedKeys() = runBlocking {
        val f = Fixture(folder.newFolder())
        val hash = f.richBook()
        f.seed(local, "old")
        f.seed(Workspace.Local("another"), "a", "foreign")
        val oldKeys = listOf("vault.lore.old.stale", scoped(local, "draft", "absent"), prologueProgressKey(local.ownerKey, "old", "s"))
        val keep = listOf("vault.lore.a.other", scoped(local, "receipts", "old"), scoped(mac, "draft", "a.b"))
        f.dao.insertStates((oldKeys + keep.take(2)).map { LocalStateEntity(it, "\"content\"", 1) })
        val bytes = f.export()
        val before = f.dao.contents()
        val untouched = RoomBackupStore(f.dao, f.blobs).snapshot(mac)
        val clear = Json.encodeToString(untouched)
        for (token in listOf(secret, mac.ownerKey, "https://", "ownerKey", "gatewayId", "envelopeJson", "downloadPath", "receipts")) {
            assertFalse(token, clear.contains(token))
        }
        assertEquals(11, untouched.states.size)
        assertEquals(1, f.manager.inspectBackup(bytes.inputStream(), password()).bookCount)
        assertEquals(before, f.dao.contents())
        assertEquals(0, f.invalidations)
        val existing = f.dao.states(keep)
        f.manager.restoreBackup(local, bytes.inputStream(), password())
        val id = f.dao.ownedNovels(local.ownerKey).single().bookId
        assertNotEquals("a.b", id)
        val restored = f.dao.ownedNovels(local.ownerKey).single()
        assertTrue(restored.highlightsJson.contains("书签"))
        assertEquals("""{"layoutMode":"book"}""", restored.prefsJson)
        assertEquals("local", f.dao.readSession(id).single().source)
        assertEquals(f.dao.readMessage("a.b").map { it.copy(bookId = id) }, f.dao.readMessage(id))
        assertEquals(f.dao.readCharacterCard("a.b").map { it.copy(bookId = id) }, f.dao.readCharacterCard(id))
        assertEquals(f.dao.readLoreEntry("a.b").map { it.copy(bookId = id) }, f.dao.readLoreEntry(id))
        val snapshot = f.dao.readArchiveSnapshot(id).single()
        assertEquals("android", snapshot.sourceDevice)
        assertEquals("", snapshot.envelopeJson)
        val asset = f.dao.readAsset(id).single()
        assertTrue(asset.localReady && asset.sha256 == hash && asset.downloadPath.startsWith("/__app_api/image?project="))
        val drafts = f.dao.readTurnDraft(id, local.ownerKey)
        assertEquals(2, drafts.size)
        assertTrue(drafts.all { it.status == "INTERRUPTED" && it.partialText == "未完成" })
        assertEquals("\"续写\"", f.dao.states(listOf(scoped(local, "draft", id))).single().json)
        assertEquals("\"便笺\"", f.dao.states(listOf(scoped(local, "note", id))).single().json)
        val rebound = listOf("vault.lore.$id.s:1", prologueProgressKey(local.ownerKey, id, "s:1"),
            scoped(local, "anchor", id, "s:1"), scoped(local, "action_phrases"))
        assertEquals(rebound.toSet(), f.dao.states(rebound).map { it.stateKey }.toSet())
        assertTrue(f.dao.states(oldKeys).isEmpty())
        assertEquals(existing, f.dao.states(keep))
        assertEquals(untouched, RoomBackupStore(f.dao, f.blobs).snapshot(mac))
        f.manager.restoreBackup(local, bytes.inputStream(), password())
        assertEquals(id, f.dao.ownedNovels(local.ownerKey).single().bookId)
        assertEquals(2, f.invalidations)
        assertTrue(f.staging.list().orEmpty().isEmpty())
    }

    @Test fun stagingPublicationAndBeforeCommitFailuresKeepTargetAndCredentialsIntact() = runBlocking {
        val source = Fixture(folder.newFolder())
        val hash = source.richBook()
        val bytes = source.export()
        val target = Fixture(folder.newFolder())
        target.seed(local, "old")
        target.dao.insertStates(listOf(LocalStateEntity("vault.relays.keep", secret, 1)))
        val before = target.dao.contents()
        target.manager.inspectBackup(bytes.inputStream(), password())
        assertFalse(target.blobs.hasBlob(hash))
        mustFail { target.manager.restoreBackup(mac, bytes.inputStream(), password()) }
        target.space = 0
        mustFail { target.manager.restoreBackup(local, bytes.inputStream(), password()) }
        assertEquals(0, target.dao.transactions)
        assertFalse(target.blobs.hasBlob(hash))
        target.space = Long.MAX_VALUE
        val blobRoot = folder.newFolder()
        val unwritable = VaultBlobStore(blobRoot.resolve("file").apply { writeText("occupied") })
        val rejected = VaultBackupManager(target.dao, unwritable, VaultBlobMutationLock(), target.staging, { fail() }, testKdf)
        mustFail { rejected.restoreBackup(local, bytes.inputStream(), password()) }
        assertEquals(0, target.dao.transactions)
        var inside = false
        mustFail {
            target.manager.restoreBackup(local, bytes.inputStream(), password()) {
                inside = target.dao.ownedNovels(local.ownerKey).single().bookId == "a.b"
                error("before commit")
            }
        }
        assertTrue(inside)
        assertEquals(before, target.dao.contents())
        assertEquals(0, target.invalidations)
        target.manager.restoreBackup(local, bytes.inputStream(), password())
        assertEquals(1, target.invalidations)
        assertTrue(target.staging.list().orEmpty().isEmpty())
    }

    @Test fun alteredHeaderRecordOrderTagsTruncationAndTrailingBytesNeverEnterTransaction() = runBlocking {
        val f = Fixture(folder.newFolder())
        f.richBook()
        val bytes = f.export()
        val frames = mutableListOf<IntRange>()
        var offset = 52
        while (offset < bytes.size) {
            val length = ByteBuffer.wrap(bytes, offset + 5, 4).int
            frames += offset until offset + 9 + length
            offset += 9 + length
        }
        fun flipped(at: Int) = bytes.clone().also { it[at] = (it[at].toInt() xor 1).toByte() }
        val before = f.dao.contents()
        val faults = mutableListOf(bytes + 7.toByte(), bytes.copyOf(bytes.size - 1), bytes.copyOf(frames.last().first))
        for (at in listOf(0, 9, 10, 11, 12, 28, 44)) faults += flipped(at)
        for (frame in frames) {
            faults += flipped(frame.first + 3)
            faults += flipped(frame.first + 4)
            faults += flipped(frame.first + 8)
            faults += flipped(frame.last)
        }
        val chunks = frames.filter { bytes[it.first + 4].toInt() == RecordType.BLOB_CHUNK.id }
        val first = chunks.first()
        val last = chunks.last()
        faults += bytes.copyOfRange(0, first.first) + bytes.sliceArray(last) + bytes.sliceArray(first) +
            bytes.copyOfRange(last.last + 1, bytes.size)
        faults += bytes.copyOfRange(0, first.first) + bytes.copyOfRange(first.last + 1, bytes.size)
        for (bad in faults) {
            val pass = password()
            mustFail { f.manager.restoreBackup(local, bad.inputStream(), pass) }
            assertTrue(pass.all { it == 0.toByte() })
        }
        assertEquals(0, f.dao.transactions)
        assertEquals(before, f.dao.contents())
        assertTrue(f.staging.list().orEmpty().isEmpty())
    }

    private suspend fun encodeFault(
        payload: BackupPayload, blobBytes: ByteArray, editManifest: (BackupManifest) -> BackupManifest = { it },
        editPayload: (String) -> String = { it }, endCount: Int? = null, metaMismatch: Boolean = false,
    ): ByteArray {
        val header = BackupHeader.create(BackupKdfProfile.COMPAT)
        val raw = editPayload(Json.encodeToString(payload)).toByteArray()
        val blobs = payload.books.flatMap { it.assets }.map { BackupBlob(it.sha256, it.sizeBytes, it.mime) }.distinct()
        val manifest = editManifest(BackupManifest(header.bundleId, 1, 1, payload.books.size, blobs.size,
            MessageDigest.getInstance("SHA-256").digest(raw).hex(), raw.size.toLong(), blobs))
        val output = ByteArrayOutputStream()
        val stream = DataOutputStream(output)
        stream.write(header.bytes)
        header.withKey(password(), testKdf) { records ->
            records.write(stream, RecordType.MANIFEST, Json.encodeToString(manifest).toByteArray())
            records.write(stream, RecordType.PAYLOAD_CHUNK, raw)
            for (blob in manifest.blobs) {
                val meta = if (metaMismatch) blob.copy(mime = "changed") else blob
                records.write(stream, RecordType.BLOB_META, Json.encodeToString(meta).toByteArray())
                var pos = 0
                while (pos < blobBytes.size) {
                    val end = minOf(pos + CHUNK_BYTES, blobBytes.size)
                    records.write(stream, RecordType.BLOB_CHUNK, blobBytes.copyOfRange(pos, end))
                    pos = end
                }
            }
            if (endCount == null) records.end(stream)
            else records.write(stream, RecordType.END_OF_ARCHIVE, ByteBuffer.allocate(4).putInt(endCount).array())
        }
        return output.toByteArray()
    }

    @Test fun authenticatedButInconsistentManifestBlobOrMessageTreeFailsDuringStaging() = runBlocking {
        val source = Fixture(folder.newFolder())
        val hash = source.richBook()
        val blob = requireNotNull(source.blobs.resolveBlobFile(hash)).readBytes()
        val payload = RoomBackupStore(source.dao, source.blobs).snapshot(mac)
        val f = Fixture(folder.newFolder())
        val book = payload.books.single()
        val root = book.messages.first()
        val leaf = book.messages.last()
        val invalid = listOf(
            book.copy(messages = listOf(root, leaf, leaf)),
            book.copy(messages = listOf(root, leaf.copy(parentId = "absent"))),
            book.copy(messages = listOf(root.copy(parentId = leaf.msgId), leaf)),
            book.copy(messages = listOf(root)),
            book.copy(messages = listOf(root, leaf.copy(sessionId = "foreign"))),
            book.copy(sessions = book.sessions + book.sessions),
            book.copy(lore = book.lore + book.lore),
            book.copy(assets = book.assets + book.assets),
            book.copy(drafts = book.drafts + book.drafts),
            book.copy(snapshots = book.snapshots + book.snapshots),
        )
        for (bad in invalid) {
            val bytes = encodeFault(payload.copy(books = listOf(bad)), blob)
            mustFail { f.manager.restoreBackup(local, bytes.inputStream(), password()) }
        }
        val edits = listOf<(BackupManifest) -> BackupManifest>(
            { it.copy(payloadBytes = it.payloadBytes + 1) }, { it.copy(payloadSha256 = "0".repeat(64)) },
            { it.copy(bundleId = "foreign") }, { it.copy(formatVersion = 2) },
            { it.copy(bookCount = 0) }, { it.copy(blobCount = 0) }, { it.copy(bookCount = MAX_BOOKS + 1) },
            { it.copy(blobs = emptyList(), blobCount = 0) }, { it.copy(blobs = it.blobs + it.blobs, blobCount = 2) },
            { it.copy(blobs = it.blobs.map { b -> b.copy(sizeBytes = b.sizeBytes + 1) }) },
            { it.copy(blobs = it.blobs.map { b -> b.copy(sha256 = "../outside") }) },
            { it.copy(payloadBytes = MAX_PAYLOAD_BYTES + 1) },
        )
        for (edit in edits) {
            val bytes = encodeFault(payload, blob, edit)
            mustFail { f.manager.restoreBackup(local, bytes.inputStream(), password()) }
        }
        val faults = listOf(
            encodeFault(payload, blob.clone().apply { this[0] = 9 }), encodeFault(payload, blob, endCount = 0),
            encodeFault(payload, blob, metaMismatch = true),
            encodeFault(payload, blob, editPayload = { it.replace("\"kind\":\"draft\"", "\"kind\":\"receipts\"") }),
            encodeFault(payload, blob, editPayload = { it.replace("\"novel\":{", "\"novel\":{\"gatewayId\":\"x\",") }),
            encodeFault(payload.copy(states = payload.states + payload.states.first()), blob),
            encodeFault(payload.copy(books = payload.books + book), blob),
        )
        for (bad in faults) mustFail { f.manager.restoreBackup(local, bad.inputStream(), password()) }
        val overBudget = encodeFault(payload, ByteArray(0), editManifest = {
            val declared = List(83) { n -> BackupBlob(n.toString(16).padStart(64, '0'), VaultBlobStore.DEFAULT_MAX_BLOB_BYTES, "") }
            it.copy(blobCount = declared.size, blobs = declared)
        })
        val budgetFailure = mustFail { f.manager.restoreBackup(local, overBudget.inputStream(), password()) }
        assertTrue(budgetFailure is IllegalArgumentException)
        assertFalse(f.blobs.hasBlob(hash))
        assertEquals(0, f.dao.transactions)
        assertEquals(0, f.invalidations)
        assertTrue(f.staging.list().orEmpty().isEmpty())
    }

    @Test fun multiChunkPayloadAndZeroByteBlobRoundTrip() = runBlocking {
        val source = Fixture(folder.newFolder())
        source.seed(mac, "book")
        val text = "字".repeat(CHUNK_BYTES / 2)
        source.dao.insertSession(listOf(VaultSessionEntity("book", "s", headMsgId = "m")))
        source.dao.insertMessage(listOf(VaultMessageEntity("book", "s", "m", text = text)))
        val hash = source.blobs.writeBlob(ByteArray(0).inputStream()).first
        source.dao.insertAsset(listOf(VaultAssetEntity("book", "empty", sha256 = hash)))
        val stream = source.export()
        val target = Fixture(folder.newFolder())
        val summary = target.manager.restoreBackup(local, stream.inputStream(), password())
        assertTrue(summary.payloadBytes > CHUNK_BYTES)
        assertEquals(0L, summary.blobBytes)
        assertTrue(target.blobs.hasBlob(hash))
        assertEquals(text, target.dao.readMessage("book").single().text)
    }

    @Test fun builtInPrologueKeepsPlayableProjectAcrossOwnersAndIgnoresForeignBareKeys() = runBlocking {
        org.junit.Assume.assumeTrue(PrologueCatalog.books.isNotEmpty())
        val f = Fixture(folder.newFolder())
        val other = Workspace.Local("original")
        val project = PrologueCatalog.FLAGSHIP_BOOK_ID
        val physical = "${other.ownerKey}:$project"
        f.seed(mac, project)
        f.dao.insertNovel(listOf(VaultNovelEntity(physical, legacyProjectId = project)))
        f.dao.insertStates(listOf(
            LocalStateEntity("vault.owner.$physical", other.ownerKey, 1),
            LocalStateEntity(prologueProgressKey(other.ownerKey, project, "s"), """{"nodeId":"next"}""", 1),
            LocalStateEntity(TheaterCacheLogic.stateKey("draft", project), "\"private\"", 1),
            LocalStateEntity("legacy_namespace_owner", "another-mac", 1),
        ))
        f.dao.insertSession(listOf(VaultSessionEntity(physical, "s")))
        assertTrue(RoomBackupStore(f.dao, f.blobs).snapshot(mac).states.isEmpty())
        val portable = RoomBackupStore(f.dao, f.blobs).snapshot(other)
        assertFalse(Json.encodeToString(portable).contains(other.ownerKey))
        val bytes = f.export(other)
        f.manager.restoreBackup(local, bytes.inputStream(), password())
        val novel = f.dao.ownedNovels(local.ownerKey).single()
        assertNotEquals(project, novel.bookId)
        assertEquals(project, novel.legacyProjectId)
        val progress = prologueProgressKey(local.ownerKey, project, "s")
        assertEquals("""{"nodeId":"next"}""", f.dao.states(listOf(progress)).single().json)
        assertTrue(f.dao.states(listOf(scoped(local, "draft", project))).isEmpty())
    }

    @Test fun dottedForeignRadarIsIsolatedEvenWhenBookPrimaryKeysDiffer() = runBlocking {
        val source = Fixture(folder.newFolder())
        source.richBook()
        val target = Fixture(folder.newFolder())
        target.seed(mac, "a")
        target.dao.insertSession(listOf(VaultSessionEntity("a", "b.s:1")))
        val foreign = LocalStateEntity("vault.lore.a.b.s:1", """{"foreign":9}""", 1)
        target.dao.insertStates(listOf(foreign))
        target.manager.restoreBackup(local, source.export().inputStream(), password())
        val id = target.dao.ownedNovels(local.ownerKey).single().bookId
        assertNotEquals("a.b", id)
        assertEquals(listOf(foreign), target.dao.states(listOf(foreign.stateKey)))
        assertEquals("""{"entry":3}""", target.dao.states(listOf("vault.lore.$id.s:1")).single().json)
    }

    @Test fun maintenanceLockSerializesCompetingRestoresAcrossManagerInstances() = runBlocking {
        val f = Fixture(folder.newFolder())
        f.seed(mac, "new")
        f.seed(local, "old")
        val bytes = f.export()
        val second = VaultBackupManager(f.dao, f.blobs, VaultBlobMutationLock(), f.staging, { f.invalidations++ }, testKdf)
        val acquired = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = async {
            mustFail {
                f.manager.restoreBackup(local, bytes.inputStream(), password()) {
                    acquired.complete(Unit)
                    release.await()
                    error("rollback")
                }
            }
        }
        acquired.await()
        val competing = async(start = CoroutineStart.UNDISPATCHED) { second.restoreBackup(local, bytes.inputStream(), password()) }
        release.complete(Unit)
        first.await()
        competing.await()
        assertEquals(2, f.dao.transactions)
        assertEquals(1, f.invalidations)
        assertEquals("new", f.dao.ownedNovels(mac.ownerKey).single().bookId)
        assertNotEquals("old", f.dao.ownedNovels(local.ownerKey).single().bookId)
    }

    @Test fun credentialBearingStoryDocumentAndCorruptSourceBlobCannotProduceCompleteArchive() = runBlocking {
        val f = Fixture(folder.newFolder())
        val hash = f.richBook()
        val file = requireNotNull(f.blobs.resolveBlobFile(hash))
        file.writeBytes(byteArrayOf(9, 8, 7))
        val output = ByteArrayOutputStream()
        mustFail { f.manager.exportBackup(mac, output, password()) }
        mustFail { f.manager.inspectBackup(output.toByteArray().inputStream(), password()) }
        val contaminated = """{"access-key":"$secret"}"""
        f.dao.insertArchiveSnapshot(listOf(VaultArchiveSnapshotEntity("a.b", "unsafe",
            filesJson = Json.encodeToString(mapOf("state.json" to contaminated)))))
        val early = ByteArrayOutputStream()
        mustFail { f.manager.exportBackup(mac, early, password()) }
        assertEquals(0, early.size())
        assertTrue(f.staging.list().orEmpty().isEmpty())
    }

    @Test fun unknownKdfRejectedBeforeAllocationAndDerivedKeyClearedOnWriteFailure() = runBlocking {
        var calls = 0
        var allocated = ByteArray(0)
        val f = Fixture(folder.newFolder(), BackupKdf { _, _, _, key ->
            calls++
            key.fill(7)
            allocated = key
        })
        val header = BackupHeader.create(BackupKdfProfile.STANDARD).bytes.apply { this[10] = 99 }
        val pass = password()
        mustFail { f.manager.inspectBackup(header.inputStream(), pass) }
        assertEquals(0, calls)
        assertTrue(pass.all { it == 0.toByte() })
        val sink = object : java.io.OutputStream() {
            override fun write(value: Int) = throw java.io.IOException("sink closed")
        }
        mustFail { f.manager.exportBackup(local, sink, password()) }
        assertEquals(1, calls)
        assertEquals(32, allocated.size)
        assertTrue(allocated.all { it == 0.toByte() })
    }

    @Test fun deletedPrologueSurvivesBackupRestoreAndPreventsReseedingOnCleanOwner() = runBlocking {
        org.junit.Assume.assumeTrue(PrologueCatalog.books.isNotEmpty())
        val f = Fixture(folder.newFolder())
        val source = Workspace.Local("owner-a")
        val clean = Workspace.Local("owner-b")
        val deletedId = PrologueCatalog.FLAGSHIP_BOOK_ID
        f.dao.insertStates(listOf(LocalStateEntity(deletedPrologueKey(source.ownerKey, deletedId), "true", 10)))
        val portable = RoomBackupStore(f.dao, f.blobs).snapshot(source)
        assertTrue(portable.states.any { it.key == BackupStateKey(BackupStateKind.PROLOGUE_DELETED, deletedId) })
        assertFalse(Json.encodeToString(portable).contains(source.ownerKey))

        val archive = f.export(source)
        val target = Fixture(folder.newFolder())
        target.manager.restoreBackup(clean, archive.inputStream(), password())
        val restoredKey = deletedPrologueKey(clean.ownerKey, deletedId)
        assertEquals("true", target.dao.states(listOf(restoredKey)).single().json)

        val seederDao = ChapterDao(gateway = clean.ownerKey)
        target.dao.states(listOf(restoredKey)).forEach { seederDao.stateRows[it.stateKey] = it }
        LocalPrologueSeeder(seederDao, target.blobs, Json).ensureSeeded(clean.ownerKey)
        assertNull(seederDao.findOwnedNovel(deletedId, clean.ownerKey))

        val fresh = Fixture(folder.newFolder())
        val emptyArchive = fresh.export(Workspace.Local("owner-c"))
        target.manager.restoreBackup(clean, emptyArchive.inputStream(), password())
        assertTrue(target.dao.states(listOf(restoredKey)).isEmpty())
    }
}
