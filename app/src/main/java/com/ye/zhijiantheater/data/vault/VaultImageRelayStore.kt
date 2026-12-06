package com.ye.zhijiantheater.data.vault

import com.ye.zhijiantheater.data.model.ImageRelayStatus
import com.ye.zhijiantheater.data.network.GatewayIdentityLogic
import com.ye.zhijiantheater.data.relay.DirectImageLogic
import com.ye.zhijiantheater.data.relay.LocalImagePresets
import com.ye.zhijiantheater.data.relay.LocalImageProtocol
import com.ye.zhijiantheater.data.workspace.AppEdition
import com.ye.zhijiantheater.util.TheaterLog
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

data class ResolvedLocalImageRelay(
    val protocol: LocalImageProtocol,
    val baseUrl: String,
    val apiKey: String,
    val model: String,
)

class VaultImageRelayStore(
    private val storeFile: File,
    private val codec: VaultAesGcmCodec,
    private val json: Json,
    private val requireHttps: () -> Boolean = { AppEdition.requireHttpsRelay },
) {
    @Serializable
    private data class StoredImageRelay(
        val ownerKey: String,
        val protocol: String,
        val baseUrl: String,
        val model: String,
        val keyMask: String,
        val envelope: String,
    )

    private fun defaultUnconfiguredStatus() = ImageRelayStatus(
        configured = false,
        baseUrl = "",
        model = LocalImagePresets.defaultModelFor(LocalImageProtocol.OPENAI_IMAGES),
        keyMask = "",
        protocol = LocalImageProtocol.OPENAI_IMAGES.wire,
    )

    suspend fun getPublicStatus(ownerKey: String): ImageRelayStatus = locked {
        val entries = try {
            readEntries()
        } catch (err: IOException) {
            TheaterLog.w("VaultImageRelayStore", "corrupted_store_read_status", err)
            return@locked defaultUnconfiguredStatus()
        }
        val entry = entries.find { it.ownerKey == ownerKey } ?: return@locked defaultUnconfiguredStatus()
        ImageRelayStatus(
            configured = true,
            baseUrl = entry.baseUrl,
            model = entry.model,
            keyMask = entry.keyMask,
            protocol = LocalImageProtocol.fromWire(entry.protocol).wire,
        )
    }

    suspend fun save(
        ownerKey: String,
        protocolWire: String,
        baseUrl: String,
        apiKey: String,
        model: String,
    ): ImageRelayStatus = locked {
        require(ownerKey.isNotBlank()) { "尚未选择工作区" }
        val protocol = LocalImageProtocol.fromWire(protocolWire)
        val cleanUrl = DirectImageLogic.validateImageRelayUrl(baseUrl, requireHttps()).getOrThrow()
        val cleanModel = model.trim().ifBlank { LocalImagePresets.defaultModelFor(protocol) }.take(120)
        val rawKey = apiKey.trim()

        var storeCorrupted = false
        val entries = try {
            readEntries().toMutableList()
        } catch (err: IOException) {
            storeCorrupted = true
            TheaterLog.w("VaultImageRelayStore", "corrupted_store_recover_on_save", err)
            mutableListOf()
        }
        val oldIndex = entries.indexOfFirst { it.ownerKey == ownerKey }
        val old = if (oldIndex >= 0) entries[oldIndex] else null

        val resolvedKey = if (rawKey.isNotEmpty()) {
            rawKey
        } else if (storeCorrupted) {
            throw IllegalArgumentException("生图配置文件已损坏，请重新填写 API Key 保存以重置")
        } else if (old != null) {
            require(GatewayIdentityLogic.sameOrigin(old.baseUrl, cleanUrl)) {
                "生图接口域名已变更，为防密钥误发请重新填写 API Key"
            }
            try {
                codec.decrypt(old.envelope, aad(ownerKey, old.protocol, old.baseUrl)).trim()
            } catch (err: VaultCryptoException) {
                throw IllegalArgumentException("本机安全密钥无法解密原配置，请重新填写 API Key")
            }
        } else {
            throw IllegalArgumentException("请填写有效的生图 API Key")
        }

        require(resolvedKey.length in 8..300 && resolvedKey.all { it.code in 32..126 }) {
            "无效的 API Key（需为 8–300 位纯英文字符）"
        }

        val masked = maskKey(resolvedKey)
        val envelope = codec.encrypt(resolvedKey, aad(ownerKey, protocol.wire, cleanUrl))
        val stored = StoredImageRelay(ownerKey, protocol.wire, cleanUrl, cleanModel, masked, envelope)
        if (oldIndex >= 0) entries[oldIndex] = stored else entries.add(stored)
        writeEntries(entries)
        ImageRelayStatus(
            configured = true,
            baseUrl = cleanUrl,
            model = cleanModel,
            keyMask = masked,
            protocol = protocol.wire,
        )
    }

    internal suspend fun resolve(ownerKey: String): ResolvedLocalImageRelay? = locked {
        val entry = readEntries().find { it.ownerKey == ownerKey } ?: return@locked null
        val key = codec.decrypt(entry.envelope, aad(ownerKey, entry.protocol, entry.baseUrl)).trim()
        if (key.isEmpty()) return@locked null
        ResolvedLocalImageRelay(
            protocol = LocalImageProtocol.fromWire(entry.protocol),
            baseUrl = entry.baseUrl,
            apiKey = key,
            model = entry.model,
        )
    }

    suspend fun clear(ownerKey: String): ImageRelayStatus = locked {
        val entries = try {
            readEntries()
        } catch (err: IOException) {
            TheaterLog.w("VaultImageRelayStore", "corrupted_store_reset_on_clear", err)
            Files.deleteIfExists(temporaryFile.toPath())
            Files.deleteIfExists(storeFile.toPath())
            return@locked defaultUnconfiguredStatus()
        }
        val retained = entries.filterNot { it.ownerKey == ownerKey }
        if (retained.size != entries.size) writeEntries(retained)
        defaultUnconfiguredStatus()
    }

    suspend fun clearAll() = locked {
        Files.deleteIfExists(temporaryFile.toPath())
        Files.deleteIfExists(storeFile.toPath())
        Unit
    }

    private fun aad(ownerKey: String, protocol: String, baseUrl: String): ByteArray =
        "zhijian.vault.image_relay.v1:$ownerKey:$protocol:$baseUrl".toByteArray(Charsets.UTF_8)

    private fun maskKey(key: String): String =
        if (key.length < 16) "****" else "${key.take(4)}…${key.takeLast(4)}"

    private val temporaryFile get() = File(storeFile.absoluteFile.parentFile, "." + storeFile.name + ".tmp")

    private fun readEntries(): List<StoredImageRelay> =
        if (Files.notExists(storeFile.toPath())) emptyList() else try {
            json.decodeFromString(storeFile.readText())
        } catch (invalid: IllegalArgumentException) {
            throw IOException("生图密钥存储文件已损坏")
        }

    private fun writeEntries(entries: List<StoredImageRelay>) {
        val tmp = temporaryFile
        Files.createDirectories(tmp.toPath().parent)
        Files.deleteIfExists(tmp.toPath())
        Files.createFile(tmp.toPath())
        try {
            if (!tmp.setReadable(false, false) || !tmp.setReadable(true, true) ||
                !tmp.setWritable(false, false) || !tmp.setWritable(true, true)
            ) throw IOException("无法收紧生图密钥文件权限")
            FileOutputStream(tmp).use { stream ->
                stream.write(json.encodeToString(entries).toByteArray(Charsets.UTF_8))
                stream.fd.sync()
            }
            try {
                Files.move(
                    tmp.toPath(),
                    storeFile.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (err: AtomicMoveNotSupportedException) {
                if (!tmp.renameTo(storeFile)) throw IOException("无法更新生图密钥文件", err)
            }
        } finally {
            Files.deleteIfExists(tmp.toPath())
        }
    }

    private suspend fun <T> locked(block: () -> T): T = withContext(Dispatchers.IO) { mutex.withLock { block() } }

    private companion object {
        val mutex = Mutex()
    }
}
