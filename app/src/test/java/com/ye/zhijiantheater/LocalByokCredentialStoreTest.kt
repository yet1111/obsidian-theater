package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.vault.*
import com.ye.zhijiantheater.data.relay.ByokRecoveryAction
import java.util.UUID
import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalByokCredentialStoreTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun corruptEnvelopeAndUnreadableStoreReportLocalKeyRecovery() = runBlocking {
        val vault = standaloneTestVault(temp, ChapterDao())
        val file = temp.root.walkTopDown().single { it.name == "keys" }
        val original = file.readText()
        for (corrupted in listOf(original.replace("https://relay.invalid", "https://changed.invalid"), "{")) {
            file.writeText(corrupted)
            val result = vault.testLocalRelay("fixture")
            assertFalse(result.ok)
            assertEquals("本机密钥库无法解密", result.diagnostic?.title)
            assertEquals(ByokRecoveryAction.REPASTE_KEY, result.diagnostic?.action)
        }
    }

    @Test fun editingDestinationRebindsKeyAndPatchingPreservesCiphertext() = runBlocking {
        val file = temp.root.resolve("relays.json")
        val codec = VaultAesGcmCodec(object : VaultSecretKeyProvider {
            private val key = KeyGenerator.getInstance("AES").generateKey()
            override fun getOrCreateAesKey() = key
            override fun deleteKey() = Unit
        })
        val store = VaultRelayCredentialStore(file, codec, Json)
        val key = UUID.randomUUID().toString()
        suspend fun save(owner: String, id: String?, url: String, secret: String?) =
            store.upsertLocalProfile(owner, id, "我的接口", "openai", url, secret, "chat", listOf("chat"), "auto", null, null, true)
        val owner = "local:a"
        val missing = runCatching { save(owner, null, "https://one.example", "") }.exceptionOrNull()
        assertEquals("请重新输入 API Key", missing?.message)
        if (BuildConfig.PUBLIC_EDITION) {
            assertTrue(runCatching { save(owner, null, "http://one.example", key) }.isFailure)
            assertFalse(file.exists())
        }
        val profile = save(owner, null, "https://one.example", key)
        assertTrue(profile.id.matches(Regex("local_relay_[0-9a-f]{12}")))
        assertEquals("••••" + key.takeLast(4), profile.apiKeyMasked)
        fun envelope() = Json.parseToJsonElement(file.readText()).jsonArray.first().jsonObject.getValue("envelope")
        val first = envelope()
        save(owner, profile.id, "https://ONE.example:443/v1", null)
        assertNotEquals(first, envelope())
        assertTrue(key == store.decryptApiKey(profile.id, owner))
        val saved = file.readText()
        val destinations = listOf("https://two.example", "https://one.example:8443") +
            if (BuildConfig.PUBLIC_EDITION) emptyList() else listOf("http://one.example")
        for (destination in destinations) {
            val rejected = runCatching { save(owner, profile.id, destination, null) }.exceptionOrNull()
            assertTrue(rejected is IllegalArgumentException)
            assertEquals("更换接口地址后请重新输入 API Key", rejected?.message)
            assertEquals(saved, file.readText())
        }
        val replacement = UUID.randomUUID().toString()
        save(owner, profile.id, "https://two.example", replacement)
        assertTrue(replacement == store.decryptApiKey(profile.id, owner))
        val rebound = envelope()
        val patched = store.patchLocalProfile(owner, profile.id, "low", "anthropic")
        assertEquals("anthropic", patched?.protocol)
        assertEquals("low", patched?.reasoningEffort)
        assertEquals(rebound, envelope())
        assertTrue(replacement == store.decryptApiKey(profile.id, owner))
        val other = "local:b"
        store.saveExportedCredentials(listOf(com.ye.zhijiantheater.data.model.ExportedRelayCredential(
            id = profile.id, name = "other", baseUrl = "https://other.example", apiKey = key,
            protocol = "openai", models = emptyList(), defaultModel = "chat", reasoningEffort = "auto", enabled = true)), other)
        assertFalse(file.readText().contains(key))
        val original = file.readText()
        file.writeText(original.replace("https://two.example", "https://tampered.example"))
        val failure = runCatching { save(owner, profile.id, "https://tampered.example/v2", "") }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertEquals("请重新输入 API Key", failure?.message)
        file.writeText(original)
        store.deleteCredential(profile.id, owner)
        assertNull(store.decryptApiKey(profile.id, owner))
        assertTrue(key == store.decryptApiKey(profile.id, other))
    }
}
