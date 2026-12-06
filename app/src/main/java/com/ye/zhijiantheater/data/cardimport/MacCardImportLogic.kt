package com.ye.zhijiantheater.data.cardimport

import com.ye.zhijiantheater.data.network.TransportMode
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

enum class CardImportDestination {
    MAC_ONLINE,
    LOCAL_OFFLINE_FALLBACK,
    LOCAL_ONLY,
}

object MacCardImportLogic {
    private val lenientJson = Json { ignoreUnknownKeys = true }

    fun resolveDestination(
        allowMacGateway: Boolean,
        isLocalWorkspace: Boolean,
        transportMode: TransportMode,
    ): CardImportDestination = when {
        !allowMacGateway || isLocalWorkspace -> CardImportDestination.LOCAL_ONLY
        transportMode != TransportMode.OFFLINE -> CardImportDestination.MAC_ONLINE
        else -> CardImportDestination.LOCAL_OFFLINE_FALLBACK
    }

    fun buildImportPayload(
        preview: CardImportPreview,
        selectedGreetingIndex: Int,
    ): JsonObject {
        val card = preview.card
        val greetings = listOf(card.firstGreeting) + card.alternateGreetings
        val greeting = greetings.getOrNull(selectedGreetingIndex)?.trim().orEmpty()
        val cover = preview.assets.firstOrNull { it.role == CardImageRole.COVER }
        val avatar = preview.assets.firstOrNull { it.role == CardImageRole.AVATAR }
        return buildJsonObject {
            put("title", card.bookTitle.ifBlank { card.name })
            put("heroineName", card.name)
            put("playerName", card.player.ifBlank { "我" })
            put("geminiMd", card.geminiMd)
            if (greeting.isNotEmpty()) put("openingGreeting", greeting)
            if (card.lore.isNotEmpty()) {
                put("lore", buildJsonArray {
                    for (item in card.lore) {
                        val entry = item.entry
                        if (!entry.enabled || entry.content.isBlank()) continue
                        add(buildJsonObject {
                            put("id", entry.entryId)
                            put("title", entry.title)
                            put("content", entry.content)
                            put("category", entry.category)
                            put("priority", entry.priority)
                            put("minStage", entry.minStage)
                            put("maxStage", entry.maxStage)
                            put("alwaysActive", entry.constant)
                            put("keywords", buildJsonArray {
                                for (kw in decodeKeywords(entry.keywordsJson)) add(JsonPrimitive(kw))
                            })
                        })
                    }
                })
            }
            cover?.sanitized?.takeIf { it.isFile }?.let { file ->
                put("coverBase64", Base64.getEncoder().encodeToString(file.readBytes()))
            }
            avatar?.sanitized?.takeIf { it.isFile }?.let { file ->
                put("avatarBase64", Base64.getEncoder().encodeToString(file.readBytes()))
            }
        }
    }

    private fun decodeKeywords(rawJson: String): List<String> {
        val parsed = runCatching { lenientJson.parseToJsonElement(rawJson) as? JsonArray }.getOrNull() ?: return emptyList()
        return parsed.mapNotNull { el ->
            when (el) {
                is JsonPrimitive -> el.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
                is JsonObject -> el["text"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
                else -> null
            }
        }
    }
}
