package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.model.ExportedRelayCredential
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.network.GatewayIdentityLogic
import com.ye.zhijiantheater.data.relay.ByokProviderCatalog
import com.ye.zhijiantheater.data.relay.DirectRelayProtocol
import com.ye.zhijiantheater.data.relay.DirectSystemPromptMode
import com.ye.zhijiantheater.data.relay.ResolvedRelayCredential
import com.ye.zhijiantheater.data.workspace.AppEdition
import java.util.UUID
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class VaultRelayCredentialStore(
    private val storeFile: File,
    private val codec: VaultAesGcmCodec,
    private val json: Json,
) {
    @Serializable
    private data class StoredCredential(val profile: RelayProfile, val envelope: String, val gatewayId: String = "")

    suspend fun saveExportedCredentials(list: List<ExportedRelayCredential>, gatewayId: String = "") = locked {
        if (list.isEmpty()) return@locked
        val entries = readEntries().associateBy { it.gatewayId to it.profile.id }.toMutableMap()
        for (credential in list) {
            require(credential.id.isNotBlank() && credential.apiKey.isNotBlank()) { "Missing credential ID or key" }
            val profile = RelayProfile(
                id = credential.id,
                name = credential.name,
                protocol = credential.protocol,
                baseUrl = credential.baseUrl,
                apiKeyMasked = mask(credential.apiKey),
                hasApiKey = true,
                defaultModel = credential.defaultModel,
                models = credential.models,
                reasoningEffort = credential.reasoningEffort,
                temperature = credential.temperature,
                maxTokens = credential.maxTokens,
                enabled = credential.enabled,
                systemPromptMode = DirectSystemPromptMode.fromWireOrDefault(credential.systemPromptMode).wire,
            )
            entries[gatewayId to profile.id] = StoredCredential(profile, codec.encrypt(credential.apiKey, aad(gatewayId, profile)), gatewayId)
        }
        writeEntries(entries.values.toList())
    }

    suspend fun upsertLocalProfile(ownerKey: String, id: String?, name: String, protocol: String, baseUrl: String,
        apiKey: String?, defaultModel: String, models: List<String>, reasoningEffort: String, temperature: Double?,
        maxTokens: Int?, enabled: Boolean,
        systemPromptMode: String = DirectSystemPromptMode.SYSTEM.wire): RelayProfile = locked {
        require(ownerKey.isNotBlank() && name.isNotBlank()) { "请填写工作区和接口名称" }
        val url = ByokProviderCatalog.validateBaseUrl(baseUrl, AppEdition.requireHttpsRelay).getOrThrow()
        val wire = DirectRelayProtocol.fromWire(protocol).wire
        val entries = readEntries().toMutableList()
        val old = id?.let { requested ->
            requireNotNull(entries.find { it.gatewayId == ownerKey && it.profile.id == requested }) { "找不到此接口配置" }
        }
        val key = apiKey?.takeUnless(String::isBlank) ?: old?.let {
            require(GatewayIdentityLogic.sameOrigin(it.profile.baseUrl, url)) {
                "更换接口地址后请重新输入 API Key"
            }
            try {
                codec.decrypt(it.envelope, aad(ownerKey, it.profile)).takeUnless(String::isBlank)
            } catch (invalid: VaultCryptoException) {
                null
            }
        } ?: throw IllegalArgumentException("请重新输入 API Key")
        val profileId = old?.profile?.id ?: "local_relay_" + UUID.randomUUID().toString().replace("-", "").take(12)
        val sysMode = DirectSystemPromptMode.fromWireOrDefault(systemPromptMode).wire
        val profile = (old?.profile ?: RelayProfile(id = profileId)).copy(name = name.trim(), protocol = wire, baseUrl = url,
            apiKeyMasked = mask(key), hasApiKey = true, defaultModel = defaultModel, models = models,
            reasoningEffort = reasoningEffort, temperature = temperature, maxTokens = maxTokens, enabled = enabled,
            systemPromptMode = sysMode)
        val next = StoredCredential(profile, codec.encrypt(key, aad(ownerKey, profile)), ownerKey)
        if (old == null) entries.add(next) else entries[entries.indexOf(old)] = next
        writeEntries(entries)
        profile
    }

    suspend fun patchLocalProfile(ownerKey: String, id: String, reasoningEffort: String? = null,
        protocol: String? = null, systemPromptMode: String? = null): RelayProfile? = locked {
        require(ownerKey.isNotBlank())
        val entries = readEntries().toMutableList()
        val index = entries.indexOfFirst { it.gatewayId == ownerKey && it.profile.id == id }
        if (index < 0) return@locked null
        val old = entries[index]
        val profile = old.profile.copy(reasoningEffort = reasoningEffort ?: old.profile.reasoningEffort,
            protocol = protocol?.let { DirectRelayProtocol.fromWire(it).wire } ?: old.profile.protocol,
            systemPromptMode = systemPromptMode?.let { DirectSystemPromptMode.fromWireOrDefault(it).wire }
                ?: old.profile.systemPromptMode)
        entries[index] = old.copy(profile = profile)
        writeEntries(entries)
        profile
    }

    internal suspend fun resolveLocalCredential(ownerKey: String, id: String): ResolvedRelayCredential? = locked {
        readEntries().find { it.gatewayId == ownerKey && it.profile.id == id }?.let {
            ResolvedRelayCredential(it.profile, codec.decrypt(it.envelope, aad(ownerKey, it.profile)))
        }
    }

    private fun mask(key: String) = if (key.length > 8) "••••" + key.takeLast(4) else "••••"

    suspend fun listMaskedProfiles(gatewayId: String = ""): List<RelayProfile> = locked {
        readEntries().filter { it.gatewayId == gatewayId }.map { it.profile }
    }

    suspend fun decryptApiKey(profileId: String, gatewayId: String = ""): String? = locked {
        readEntries().firstOrNull { it.gatewayId == gatewayId && it.profile.id == profileId }?.let {
            codec.decrypt(it.envelope, aad(gatewayId, it.profile))
        }
    }

    suspend fun deleteCredential(profileId: String, gatewayId: String = "") = locked {
        val entries = readEntries()
        val retained = entries.filterNot { it.gatewayId == gatewayId && it.profile.id == profileId }
        if (retained.size != entries.size) writeEntries(retained)
    }

    suspend fun clearAll() = locked {
        Files.deleteIfExists(temporaryFile.toPath())
        Files.deleteIfExists(storeFile.toPath())
        Unit
    }

    suspend fun count(gatewayId: String = ""): Int = locked { readEntries().count { it.gatewayId == gatewayId } }

    private fun aad(gatewayId: String, profile: RelayProfile) =
        "zhijian.vault.relay.v1:$gatewayId:${profile.id}:${profile.baseUrl}".toByteArray(Charsets.UTF_8)

    private val temporaryFile get() = File(storeFile.absoluteFile.parentFile, "." + storeFile.name + ".tmp")

    private fun readEntries(): List<StoredCredential> =
        if (Files.notExists(storeFile.toPath())) emptyList() else try {
            json.decodeFromString(storeFile.readText())
        } catch (invalid: IllegalArgumentException) {
            throw IOException("Invalid credential store")
        }

    private fun writeEntries(entries: List<StoredCredential>) {
        val tmp = temporaryFile
        Files.createDirectories(tmp.toPath().parent)
        Files.deleteIfExists(tmp.toPath())
        Files.createFile(tmp.toPath())
        try {
            if (!tmp.setReadable(false, false) || !tmp.setReadable(true, true) ||
                !tmp.setWritable(false, false) || !tmp.setWritable(true, true)
            ) throw IOException("Unable to restrict credential file permissions")
            FileOutputStream(tmp).use { stream ->
                stream.write(json.encodeToString(entries).toByteArray(Charsets.UTF_8))
                stream.fd.sync()
            }
            try {
                Files.move(tmp.toPath(), storeFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (e: AtomicMoveNotSupportedException) {
                if (!tmp.renameTo(storeFile)) throw IOException("Unable to replace credential file", e)
            }
        } finally {
            Files.deleteIfExists(tmp.toPath())
        }
    }

    private suspend fun <T> locked(block: () -> T): T = withContext(Dispatchers.IO) { mutex.withLock { block() } }

    private companion object {
        // Reopening the same store in this process must share the read-modify-write lock.
        val mutex = Mutex()
    }
}
