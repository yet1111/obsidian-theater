package com.ye.zhijiantheater.data.relay

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Headers

internal data class RelayWireFields(val sent: Set<DirectRelayOptionalField>, val cacheControlMessageIndices: Set<Int>) {
    companion object {
        fun from(body: JsonObject, protocol: DirectRelayProtocol, headers: Headers): RelayWireFields {
            val messages = if (protocol == DirectRelayProtocol.OPENAI) body["messages"] as? JsonArray else null
            val indices = messages.orEmpty().mapIndexedNotNull { i, message ->
                val parts = (message as? JsonObject)?.get("content") as? JsonArray
                i.takeIf { parts?.any { it is JsonObject && "cache_control" in it } == true }
            }.toSet()
            return RelayWireFields(buildSet {
                if (sessionHeaderNames.any { headers[it] != null }) add(DirectRelayOptionalField.SESSION_HEADERS)
                if (protocol == DirectRelayProtocol.OPENAI && "prompt_cache_key" in body) add(DirectRelayOptionalField.PROMPT_CACHE_KEY)
                if (protocol == DirectRelayProtocol.OPENAI && "user" in body) add(DirectRelayOptionalField.STICKY_USER)
                if (protocol == DirectRelayProtocol.ANTHROPIC && (body["metadata"] as? JsonObject)?.containsKey("user_id") == true) {
                    add(DirectRelayOptionalField.ANTHROPIC_METADATA_USER)
                }
                if (indices.isNotEmpty()) add(DirectRelayOptionalField.OPENAI_CACHE_CONTROL)
            }, indices)
        }
    }
}

internal object RelayFieldRejectionLogic {
    private data class Problem(val path: String, val type: String, val message: String)

    private val bracket = Regex("""\[\s*['"\x60]?([\w-]+)['"\x60]?\s*]""")
    private val business = Regex("""\b(quota|balance|credit[s]?|billing|account|disabled|rate|role)""")
    private val fieldType = Regex(
        """(?:extra_forbidden|value_error\.extra|unknown_(?:parameter|field)|unsupported_(?:parameter|field)|""" +
            """unrecognized_(?:parameter|field)|invalid_(?:parameter|field)|additionalproperties|unexpected_keyword_argument)""",
    )
    private val headerType = Regex("""(?:unknown|unsupported|unrecognized|invalid|unexpected)_header""")
    private val identityFields = setOf(
        DirectRelayOptionalField.STICKY_USER, DirectRelayOptionalField.SESSION_HEADERS, DirectRelayOptionalField.ANTHROPIC_METADATA_USER,
    )
    private const val REJECT = "(?:unknown|unrecognized|unsupported|unexpected|disallowed|forbidden|extra|invalid)"
    private const val FIELD = "(?:parameter|field|property|argument|keyword argument|name|input|attribute|key)"
    private val headerPath = """(?:headers?\.)?(?:${sessionHeaderNames.joinToString("|") { Regex.escape(it.lowercase()) }})"""
    private val metadataPath = """(?:body\.)?metadata(?:\.user_id)?"""
    private const val AFTER = "(?:is |are |was )?(?:not (?:supported|allowed|recognized|permitted|a valid field)|unsupported|unexpected)"
    private val extra = Regex("""extra inputs are not permitted|additional properties are not allowed""")
    private val unnamedRejection = Regex("""^(?:this (?:field|parameter) )?(?:$REJECT $FIELD|$AFTER)[.!]?$""")
    private val unnamedHeaderRejection = Regex("""^(?:$REJECT (?:request |http )?header|(?:this )?header $AFTER)[.!]?$""")
    private val contentPath = Regex("""(?:body\.)?messages\.(\d+)\.content""")
    private val stringError = Regex(
        """must be (?:a )?string|expected (?:a )?string|should be (?:a valid |a )?string|not a string|""" +
            """cannot unmarshal array|unmarshal array into|array (?:is )?not supported|unsupported content type|""" +
            """content parts are not supported|string_type|type_error\.str""",
    )

    private val contentFailureAfter = Regex(
        """^['"\x60]?\s*[:=,-]?\s*(?:(?:input|value|type|content)\s+)?(?:${stringError.pattern})\b""",
    )
    private val contentFailureBefore = Regex("""(?:${stringError.pattern})\s+(?:at|in|for)\s+['"\x60]?$""")

    fun detect(statusCode: Int, raw: String, fields: RelayWireFields, json: Json): Set<DirectRelayOptionalField> {
        if (statusCode !in setOf(400, 422) || fields.sent.isEmpty() || raw.isBlank()) return emptySet()
        val root = try {
            json.parseToJsonElement(raw)
        } catch (invalid: SerializationException) {
            JsonPrimitive(raw.take(8192))
        }
        val items = problems(root)
        val hasBusinessError = items.any { business.containsMatchIn((it.type + " " + it.message).replace('_', ' ')) }
        return fields.sent.filterTo(linkedSetOf()) { field ->
            (!hasBusinessError || field !in identityFields) &&
                items.any { matches(it, field, fields.cacheControlMessageIndices) }
        }
    }

    private fun normalize(raw: String) = bracket.replace(raw.trim().lowercase(), ".$1")

    private fun problems(element: JsonElement): List<Problem> = when (element) {
        is JsonArray -> element.flatMap(::problems)
        is JsonObject -> buildList {
            fun str(key: String) = (element[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val loc = element["loc"] ?: element["path"]
            val path = if (loc is JsonArray) loc.joinToString(".") { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }
                else (loc as? JsonPrimitive)?.contentOrNull.orEmpty().ifBlank { str("param") }.ifBlank { str("field") }
            val type = listOf(str("type"), str("code")).joinToString(" ").trim().lowercase()
            val children = listOf("error", "errors", "detail", "details")
            val message = (listOf("msg", "message") + children).firstNotNullOfOrNull { str(it).takeIf(String::isNotBlank) }.orEmpty()
            if (path.isNotBlank() || message.isNotBlank() || type.isNotBlank()) {
                add(Problem(normalize(path), type, normalize(message)))
            }
            for (key in children) {
                val child = element[key]
                if (child is JsonObject || child is JsonArray) addAll(problems(child))
            }
        }
        is JsonPrimitive -> listOf(Problem("", "", normalize(element.contentOrNull.orEmpty())))
    }

    private fun matches(problem: Problem, field: DirectRelayOptionalField, indices: Set<Int>): Boolean {
        val (path, type, msg) = problem
        if (path.isNotEmpty()) {
            val name = path.removePrefix("body.")
            if (field == DirectRelayOptionalField.OPENAI_CACHE_CONTROL) {
                val index = contentPath.matchEntire(path)?.groupValues?.get(1)?.toIntOrNull()
                if (index != null) return index in indices && stringError.containsMatchIn("$type $msg")
                if (field.wire !in name.split('.')) return false
                if (stringError.containsMatchIn("$type $msg")) return true
            } else if (!Regex(fieldPath(field)).matches(path)) return false
            val rejectsType = type.split(' ').any {
                fieldType.matches(it) || (field == DirectRelayOptionalField.SESSION_HEADERS && headerType.matches(it))
            }
            return rejectsType || extra.containsMatchIn(msg) ||
                (field == DirectRelayOptionalField.SESSION_HEADERS && unnamedHeaderRejection.matches(msg)) ||
                unnamedRejection.matches(msg) || rejectsNamedField(msg, field)
        }
        if (rejectsNamedField(msg, field)) return true
        if (field != DirectRelayOptionalField.OPENAI_CACHE_CONTROL) return false
        return contentPath.findAll(msg).any {
            it.groupValues[1].toIntOrNull() in indices &&
                (contentFailureAfter.containsMatchIn(msg.substring(it.range.last + 1).take(128)) ||
                    contentFailureBefore.containsMatchIn(msg.substring(0, it.range.first).takeLast(128)))
        }
    }

    private fun fieldPath(field: DirectRelayOptionalField): String = when (field) {
        DirectRelayOptionalField.SESSION_HEADERS -> headerPath
        DirectRelayOptionalField.ANTHROPIC_METADATA_USER -> metadataPath
        DirectRelayOptionalField.OPENAI_CACHE_CONTROL -> """(?:[\w.]+\.)?cache_control"""
        else -> """(?:body\.)?""" + Regex.escape(field.wire)
    }

    private fun rejectsNamedField(message: String, field: DirectRelayOptionalField): Boolean {
        val token = """(?<![\w.-])['"\x60]?${fieldPath(field)}['"\x60]?(?![\w\[-]|\.[\w])"""
        val header = field == DirectRelayOptionalField.SESSION_HEADERS
        val kind = if (header) "(?:headers?|$FIELD)" else FIELD
        val before = """\b$REJECT\s+(?:(?:request|http)\s+)?$kind(?:\s+supplied)?\s*[:=]?\s*$token"""
        val after = if (header) """$token\s+(?:header\s+)?$AFTER\b""" else """$token\s+$AFTER\b"""
        val additional = """additional properties are not allowed\s*[:(]?\s*$token"""
        val extraAtPath = """$token\s*:\s*(?:${extra.pattern})"""
        val unsupported = """\b(?:does not support|do not support|doesn't support|cannot accept)\s+(?:(?:the )?$kind\s+)?$token"""
        return Regex("$before|$after|$additional|$extraAtPath|$unsupported").containsMatchIn(message)
    }
}
