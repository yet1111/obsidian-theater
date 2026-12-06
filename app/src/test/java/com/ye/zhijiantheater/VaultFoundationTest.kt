package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.OfflineDb
import com.ye.zhijiantheater.data.model.ExportedRelayCredential
import com.ye.zhijiantheater.data.model.RelayExportClaimResponse
import com.ye.zhijiantheater.data.model.RelayExportPrepareResponse
import com.ye.zhijiantheater.data.model.SyncBundleResponse
import com.ye.zhijiantheater.data.model.SyncManifestResponse
import com.ye.zhijiantheater.data.vault.VaultAesGcmCodec
import com.ye.zhijiantheater.data.vault.VaultBlobIntegrityException
import com.ye.zhijiantheater.data.vault.VaultBlobStats
import com.ye.zhijiantheater.data.vault.VaultBlobStore
import com.ye.zhijiantheater.data.vault.VaultCryptoException
import com.ye.zhijiantheater.data.vault.VaultRelayCredentialStore
import com.ye.zhijiantheater.data.vault.VaultSecretKeyProvider
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VaultFoundationTest {
    @get:Rule val temp = TemporaryFolder()
    private val json = Json { encodeDefaults = true }
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val codec = VaultAesGcmCodec(object : VaultSecretKeyProvider {
        override fun getOrCreateAesKey(): SecretKey = key
        override fun deleteKey() = Unit
    })

    @Test
    fun encryptedEnvelopeRoundTripsUtf8WithFreshIvAndRejectsTampering() {
        val aad = "绑定".toByteArray()
        for (value in listOf("", "密钥🔑", "长".repeat(10000))) {
            val encoded = codec.encrypt(value, aad)
            val bytes = Base64.getDecoder().decode(encoded)
            assertEquals(1, bytes.first().toInt())
            assertEquals(29 + value.toByteArray().size, bytes.size)
            assertEquals(value, codec.decrypt(encoded, aad))
            val second = Base64.getDecoder().decode(codec.encrypt(value, aad))
            assertFalse(bytes.copyOfRange(1, 13).contentEquals(second.copyOfRange(1, 13)))
            val offsets = listOf(0, 1, 13, bytes.lastIndex)
            offsets.forEach { offset ->
                val modified = bytes.clone()
                modified[offset] = (modified[offset].toInt() xor 1).toByte()
                assertThrows(VaultCryptoException::class.java) { codec.decrypt(Base64.getEncoder().encodeToString(modified), aad) }
            }
            assertThrows(VaultCryptoException::class.java) { codec.decrypt(encoded, "其他".toByteArray()) }
        }
        assertEquals("", codec.decrypt(codec.encrypt("")))
        for (invalid in listOf("?", "", Base64.getEncoder().encodeToString(ByteArray(28) { 1 }))) {
            assertThrows(VaultCryptoException::class.java) { codec.decrypt(invalid) }
        }
    }

    private fun credential(id: String) = ExportedRelayCredential(
        id = id, name = id, protocol = "openai", baseUrl = "https://example.invalid",
        apiKey = "sk-test-only-" + id, defaultModel = "test", models = listOf("test"),
        reasoningEffort = "auto", enabled = true,
    )

    @Test
    fun credentialFileIsPrivateAtomicAndBoundToProfileOnReopen() = runBlocking {
        val file = File(temp.root, "vault/relay_secrets.enc.json")
        fun reopen() = VaultRelayCredentialStore(file, codec, json)
        val profiles = listOf(credential("alpha"), credential("bravo"))
        val store = reopen()
        coroutineScope {
            profiles.forEach { launch(Dispatchers.Default) { reopen().saveExportedCredentials(listOf(it)) } }
        }
        val original = file.readText()
        assertFalse(original.contains("sk-test-only"))
        assertFalse(original.contains("\"apiKey\""))
        assertEquals(setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE), Files.getPosixFilePermissions(file.toPath()))
        val restarted = reopen()
        assertEquals(2, restarted.count())
        for (profile in profiles) {
            val masked = restarted.listMaskedProfiles().single { it.id == profile.id }
            assertTrue(masked.hasApiKey)
            assertEquals("••••" + profile.apiKey.takeLast(4), masked.apiKeyMasked)
            assertEquals(profile.apiKey, restarted.decryptApiKey(profile.id))
        }
        val rows = json.parseToJsonElement(original).jsonArray
        val swapped = rows.mapIndexed { index, row ->
            JsonObject(row.jsonObject + ("envelope" to rows[1 - index].jsonObject.getValue("envelope")))
        }
        file.writeText(JsonArray(swapped).toString())
        profiles.forEach {
            assertThrows(VaultCryptoException::class.java) { runBlocking { restarted.decryptApiKey(it.id) } }
        }
        file.writeText(original)
        val replacement = profiles.first().copy(apiKey = "sk-test-only-replaced")
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { store.saveExportedCredentials(listOf(replacement, credential(""))) }
        }
        assertEquals(original, file.readText())
        store.saveExportedCredentials(listOf(replacement))
        assertEquals(replacement.apiKey, restarted.decryptApiKey(replacement.id))
        restarted.deleteCredential(replacement.id)
        assertEquals(1, store.count())
        assertNull(store.decryptApiKey(replacement.id))
        store.clearAll()
        assertEquals(0, reopen().count())
        assertTrue(file.parentFile?.listFiles().orEmpty().isEmpty())
    }

    @Test fun credentialsBindGatewayProfileAndDestination() = runBlocking {
        val file = File(temp.root, "relays.json")
        val store = VaultRelayCredentialStore(file, codec, json)
        val first = credential("shared")
        val second = first.copy(name = "second", apiKey = "test-second-key")
        store.saveExportedCredentials(listOf(first), "gw1")
        store.saveExportedCredentials(listOf(second), "gw2")
        assertEquals(0, store.count())
        assertEquals(1, store.count("gw1"))
        assertEquals(first.apiKey, store.decryptApiKey(first.id, "gw1"))
        assertEquals(second.apiKey, store.decryptApiKey(first.id, "gw2"))
        assertEquals(second.name, store.listMaskedProfiles("gw2").single().name)
        store.deleteCredential(first.id, "gw1")
        assertNull(store.decryptApiKey(first.id, "gw1"))
        assertEquals(second.apiKey, store.decryptApiKey(first.id, "gw2"))

        val row = json.parseToJsonElement(file.readText()).jsonArray.single().jsonObject
        val profile = row.getValue("profile").jsonObject
        val redirected = JsonObject(profile + ("baseUrl" to JsonPrimitive("https://changed.invalid")))
        file.writeText(JsonArray(listOf(JsonObject(row + ("profile" to redirected)))).toString())
        assertThrows(VaultCryptoException::class.java) { runBlocking { store.decryptApiKey(first.id, "gw2") } }

        val legacy = JsonObject(row - "gatewayId" + ("envelope" to JsonPrimitive(
            codec.encrypt(first.apiKey, "zhijian.vault.relay.v1:shared".toByteArray())
        )))
        file.writeText(JsonArray(listOf(legacy)).toString())
        assertEquals(1, store.count())
        assertEquals(first.id, store.listMaskedProfiles().single().id)
        assertNull(store.decryptApiKey(first.id, "gw2"))
        assertThrows(VaultCryptoException::class.java) { runBlocking { store.decryptApiKey(first.id) } }
        Unit
    }

    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun blobsStreamVerifyBeforePublicationAndRejectInvalidPaths() {
        val dir = temp.newFolder("blobs")
        val store = VaultBlobStore(dir)
        val bytes = ByteArray(32769) { it.toByte() }
        val sha = digest(bytes)
        val file = store.writeVerifiedBlob(sha, bytes.inputStream(), bytes.size.toLong())
        assertTrue(store.hasBlob(sha))
        assertEquals(file, store.resolveBlobFile(sha))
        assertArrayEquals(bytes, file.readBytes())
        assertThrows(VaultBlobIntegrityException::class.java) { store.writeVerifiedBlob(sha, byteArrayOf(1).inputStream()) }
        assertThrows(VaultBlobIntegrityException::class.java) { store.writeVerifiedBlob(sha, bytes.inputStream(), 8192) }
        for (bad in listOf("../foo", "a/b", "a\\b", sha.uppercase(), "ab", "", " " + sha, sha + "\n")) {
            assertThrows(VaultBlobIntegrityException::class.java) { store.writeVerifiedBlob(bad, bytes.inputStream()) }
            assertThrows(VaultBlobIntegrityException::class.java) { store.hasBlob(bad) }
            assertThrows(VaultBlobIntegrityException::class.java) { store.resolveBlobFile(bad) }
        }
        assertEquals(listOf(sha), dir.list().orEmpty().toList())
        assertArrayEquals(bytes, file.readBytes())
    }

    @Test
    fun blobGcPreservesReferencesFreshTempsAndUnknownFiles() {
        val dir = temp.newFolder("blobs")
        val store = VaultBlobStore(dir)
        val kept = "保留".toByteArray()
        val sha = digest(kept)
        store.writeVerifiedBlob(sha, kept.inputStream())
        val orphan = digest(byteArrayOf())
        store.writeVerifiedBlob(orphan, byteArrayOf().inputStream(), 0L)
        val fresh = File(dir, ".tmp-active").apply { writeText("x") }
        val stale = File(dir, ".tmp-stale").apply { writeText("y") }
        assertTrue(stale.setLastModified(1L))
        val unknown = File(dir, "notes").apply { writeText("z") }
        assertEquals(VaultBlobStats(2, kept.size.toLong()), store.stats())
        assertEquals(2, store.pruneUnreferenced(setOf(sha)))
        assertEquals(VaultBlobStats(1, kept.size.toLong()), store.stats())
        assertEquals(0, store.pruneUnreferenced(setOf(sha)))
        assertTrue(fresh.exists() && unknown.exists() && store.hasBlob(sha))
        assertFalse(stale.exists() || store.hasBlob(orphan))
    }

    private fun projectFile(path: String) = listOf(File(path), File("..", path)).first { it.isFile }

    @Test
    fun wireModelsReadContractExamplesAndPreserveDeltaSemantics() {
        org.junit.Assume.assumeTrue(listOf(File("docs/contracts/vault_sync_contract_v1.md"), File("..", "docs/contracts/vault_sync_contract_v1.md")).any { it.isFile })
        val contract = projectFile("docs/contracts/vault_sync_contract_v1.md").readText()
        val samples = Regex("(?s)```json\\s*(.*?)\\s*```").findAll(contract).map { it.groupValues[1] }.toList()
        val manifest = json.decodeFromString<SyncManifestResponse>(samples[0])
        val book = manifest.books.single()
        assertEquals("bk_0123456789abcdef", book.bookId)
        assertEquals(17550L, book.geminiBytes)
        assertEquals("heroine.png", book.assets.single().fileParam)
        assertTrue(manifest.relayProfiles.single().hasApiKey)
        assertEquals(manifest, json.decodeFromString<SyncManifestResponse>(json.encodeToString(manifest)))

        val bundle = json.decodeFromString<SyncBundleResponse>(samples[1])
        assertEquals("咖啡", bundle.lore.entries.single().keywords.single())
        assertEquals(listOf("m_11", "m_12"), bundle.archive.history.single().coveredTurnRefs)
        assertEquals("m_01", bundle.sessions.items.single().messages.single().turnId)
        assertTrue(bundle.agents.unchanged)
        assertNull(bundle.agents.content)
        val delta = bundle.copy(archive = bundle.archive.copy(unchanged = true, files = emptyMap()),
            lore = bundle.lore.copy(unchanged = true, incremental = true, entries = emptyList()))
        assertEquals(delta, json.decodeFromString<SyncBundleResponse>(json.encodeToString(delta)))
        val prepare = RelayExportPrepareResponse(true, "test-token", 1796099416000, 60, "EXPORT_RELAY_KEYS_ONCE", manifest.relayProfiles)
        val claim = RelayExportClaimResponse(true, true, 1796099400000, listOf(credential("test")))
        assertEquals(prepare, json.decodeFromString<RelayExportPrepareResponse>(json.encodeToString(prepare)))
        assertEquals(claim, json.decodeFromString<RelayExportClaimResponse>(json.encodeToString(claim)))
    }

    @Test
    fun migrationStatementsMatchAllExportedVaultTablesAndIndices() {
        val path = "schemas/com.ye.zhijiantheater.data.local.OfflineDb/3.json"
        val schema = listOf(File(path), File("app", path)).first { it.isFile }
        val entities = json.parseToJsonElement(schema.readText()).jsonObject.getValue("database")
            .jsonObject.getValue("entities").jsonArray.map { it.jsonObject }
            .filter { it.getValue("tableName").jsonPrimitive.content.startsWith("vault_") }
        assertEquals(setOf("vault_novels", "vault_lore_entries", "vault_sessions", "vault_messages",
            "vault_archive_snapshots", "vault_assets"), entities.map { it.getValue("tableName").jsonPrimitive.content }.toSet())
        val exported = entities.flatMap { entity ->
            val table = entity.getValue("tableName").jsonPrimitive.content
            (listOf(entity) + entity.getValue("indices").jsonArray.map { it.jsonObject }).map {
                it.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table)
            }
        }
        fun normalized(sql: String) = sql.filterNot(Char::isWhitespace)
        assertEquals(15, exported.size)
        assertEquals(exported.map(::normalized).sorted(), OfflineDb.MIGRATION_2_3_STATEMENTS.map(::normalized).sorted())
    }
}
