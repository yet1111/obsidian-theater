package com.ye.zhijiantheater.data.relay

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

@Serializable
private data class ModelEvidenceDocument(val version: Int, val capabilities: List<ChannelModelCapability>)

private class RelayCapabilityFiles(private val evidenceFile: File, private val json: Json) {
    private val preferenceFile = File(evidenceFile.parentFile, evidenceFile.name + ".preferences")
    private var savedPreferences = emptyList<ChannelHintPreference>()
    private var savedCapabilities = emptyList<ChannelModelCapability>()

    fun load(): CapabilityStoreDocument {
        val hints = PrivateRelayFile.read(preferenceFile)?.toString(Charsets.UTF_8)
        savedPreferences = hints?.let { json.decodeFromString<List<ChannelHintPreference>>(it) }.orEmpty()
        savedCapabilities = readCapabilities()
        return CapabilityStoreDocument(savedPreferences, savedCapabilities)
    }

    private fun readCapabilities(): List<ChannelModelCapability> {
        val raw = PrivateRelayFile.read(evidenceFile)?.toString(Charsets.UTF_8) ?: return emptyList()
        val root = json.parseToJsonElement(raw) as? JsonObject ?: throw IOException("缓存能力文件格式错误")
        return when ((root["version"] as? JsonPrimitive)?.intOrNull ?: 1) {
            1 -> {
                // Endpoint-only records cannot identify their workspace, profile or case-sensitive model.
                if (root.keys.any { it !in setOf("version", "preferences", "capabilities") }) throw IOException("缓存能力文件格式错误")
                writeCapabilities(emptyList())
                emptyList()
            }
            2 -> json.decodeFromString<ModelEvidenceDocument>(raw).capabilities
            else -> throw IOException("无法识别缓存能力文件版本")
        }
    }

    fun persist(doc: CapabilityStoreDocument) {
        if (savedPreferences != doc.preferences) {
            PrivateRelayFile.replace(preferenceFile, json.encodeToString(doc.preferences).toByteArray(Charsets.UTF_8))
            savedPreferences = doc.preferences
        }
        if (savedCapabilities != doc.capabilities) {
            writeCapabilities(doc.capabilities)
            savedCapabilities = doc.capabilities
        }
    }

    private fun writeCapabilities(records: List<ChannelModelCapability>) {
        val bytes = json.encodeToString(ModelEvidenceDocument(2, records)).toByteArray(Charsets.UTF_8)
        PrivateRelayFile.replace(evidenceFile, bytes)
    }
}

class FileRelayCapabilityStore(file: File, json: Json, clock: () -> Long = System::currentTimeMillis) :
    RelayCapabilityMemory by sharedEngine(file.canonicalFile, json, clock) {
    private companion object {
        val stores = ConcurrentHashMap<File, RelayCapabilityStoreEngine>()
        fun sharedEngine(file: File, json: Json, clock: () -> Long) = stores.computeIfAbsent(file) {
            val files = RelayCapabilityFiles(it, json)
            RelayCapabilityStoreEngine(clock, files::load, files::persist)
        }
    }
}
