package com.ye.zhijiantheater.data.savecore

import com.ye.zhijiantheater.data.savecore.SaveCoreErrorCode.*
import java.security.MessageDigest
import kotlinx.serialization.json.*

object SaveCore {
    private val fileOrder = listOf("record.md", "state.json", "cast_memory.json")
    private val fence = Regex("""(?i)```json\s+([\s\S]*?)\s*```""")
    private val labels = listOf("停点", "关系与知情", "有效安排", "历史", "末条（勿重演）")
    private val section = Regex("""(?m)^## ([1-5]) (停点|关系与知情|有效安排|历史|末条（勿重演）)(\r\n|\r|\n|\z)""")
    private val headingInjection = Regex("""(?:^|\n)[ \t]*## (?:[1-5] |增量存档)""")
    private val titleVersion = Regex("""(?m)^(# [^\r\n]*｜存档v)[0-9]+""")
    private val stateVersion = Regex("""(?m)^状态版本[：:][ \t]*v[0-9]+""")
    private val classicHeaderVersion = Regex("""(?m)^状态版本[：:][ \t]*v([0-9]{1,15})\b""")
    private val classicBlockVersion = Regex("""(?m)^## 增量存档 · v([0-9]{1,15})（""")
    private val firstH2 = Regex("""(?m)^## """)
    private val layoutBreak = Regex("""(?:\r\n|\r|\n){1,2}\z""")
    private val jsonNumber = Regex("""-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?""")
    private val jsArrayIndex = Regex("""^(?:0|[1-9][0-9]*)$""")
    private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
    private const val MAX_JS_ARRAY_INDEX = 4_294_967_294L

    fun sanitizeSurrogates(text: String): String = buildString(text.length) {
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch.isHighSurrogate()) {
                val next = text.getOrNull(i + 1)
                if (next != null && next.isLowSurrogate()) {
                    append(ch).append(next)
                    i += 2
                } else {
                    append('\uFFFD')
                    i++
                }
            } else if (ch.isLowSurrogate()) {
                append('\uFFFD')
                i++
            } else {
                append(ch)
                i++
            }
        }
    }

    fun normalizeLineEndings(text: String): String =
        sanitizeSurrogates(text).replace("\r\n", "\n").replace('\r', '\n')

    private fun utf8Bytes(text: String): ByteArray = sanitizeSurrogates(text).toByteArray(Charsets.UTF_8)

    fun canonicalRev(files: Map<String, String>): String {
        val canonical = buildString {
            for (key in fileOrder) {
                val value = files[key] ?: continue
                val norm = normalizeLineEndings(value)
                append(key).append('\n').append(utf8Bytes(norm).size)
                append('\n').append(norm).append('\n')
            }
        }
        return "sha256:" + sha256Hex(canonical)
    }

    fun computeSaveId(bookId: String, baseRev: String, coveredMsgIds: List<String>): String =
        "sv_" + sha256Hex("$bookId\n$baseRev\n${coveredMsgIds.joinToString(",")}").take(16)

    internal fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(utf8Bytes(value))
        val hex = "0123456789abcdef"
        return buildString(digest.size * 2) {
            for (byte in digest) {
                val n = byte.toInt() and 255
                append(hex[n ushr 4]).append(hex[n and 15])
            }
        }
    }

    fun extractJsonEnvelope(rawText: String): JsonObject? {
        val text = rawText.trim()
        val payload = if (text.startsWith("```")) fence.matchEntire(text)?.groupValues?.get(1) ?: return null else text
        return parseObject(payload)
    }

    private fun parseObject(text: String): JsonObject? = try {
        if (hasRawControlInString(text)) null
        else (Json.parseToJsonElement(text) as? JsonObject)?.takeIf { validLiterals(it) }
    } catch (malformed: IllegalArgumentException) {
        null
    }

    private fun hasRawControlInString(text: String): Boolean {
        var quoted = false
        var escaped = false
        for (ch in text) {
            if (quoted && ch < ' ') return true
            if (!escaped && ch == '"') quoted = !quoted
            escaped = quoted && !escaped && ch == '\\'
        }
        return false
    }

    // JsonElement can represent unquoted tokens that JSON.parse would reject.
    private fun validLiterals(node: JsonElement): Boolean = when (node) {
        is JsonObject -> node.values.all(::validLiterals)
        is JsonArray -> node.all(::validLiterals)
        is JsonPrimitive -> node.isString || node == JsonNull || node.content in listOf("false", "true") ||
            jsonNumber.matches(node.content)
    }

    // Match ECMA-262 OwnPropertyKeys order: canonical array indices ascending, then remaining keys in insertion order.
    private fun jsObjectKeys(keys: Set<String>): List<String> {
        val indices = mutableListOf<Pair<Long, String>>()
        val strings = mutableListOf<String>()
        for (key in keys) {
            val idx = if (jsArrayIndex.matches(key)) key.toLongOrNull()?.takeIf { it in 0L..MAX_JS_ARRAY_INDEX } else null
            if (idx != null) indices += idx to key else strings += key
        }
        indices.sortBy { it.first }
        return buildList(keys.size) {
            indices.forEach { add(it.second) }
            addAll(strings)
        }
    }

    // Node writes archives with two-space indentation, compact empty containers and no final LF.
    // Proposal hashes use compact JSON with recursively sorted keys.
    private fun wireJson(node: JsonElement, pretty: Boolean, depth: Int = 0): String {
        val entries = when (node) {
            is JsonObject -> {
                val keys = if (pretty) jsObjectKeys(node.keys) else node.keys.sorted()
                keys.map { key ->
                    quote(key) + (if (pretty) ": " else ":") + wireJson(node.getValue(key), pretty, depth + 1)
                }
            }
            is JsonArray -> node.map { wireJson(it, pretty, depth + 1) }
            is JsonPrimitive -> return when {
                node.isString -> quote(node.content)
                else -> node.doubleOrNull?.let(::wireNumber) ?: node.content
            }
        }
        val (open, close) = if (node is JsonObject) "{" to "}" else "[" to "]"
        if (entries.isEmpty() || !pretty) return entries.joinToString(",", open, close)
        val indent = "  ".repeat(depth)
        return entries.joinToString(",\n$indent  ", "$open\n$indent  ", "\n$indent$close")
    }

    private fun quote(value: String): String = JsonPrimitive(value).toString().let { json ->
        buildString(json.length) {
            json.forEachIndexed { i, ch ->
                if (ch.isHighSurrogate() && json.getOrNull(i + 1)?.isLowSurrogate() != true ||
                    ch.isLowSurrogate() && json.getOrNull(i - 1)?.isHighSurrogate() != true) {
                    append("\\u").append(ch.code.toString(16))
                } else append(ch)
            }
        }
    }

    private fun wireNumber(value: Double): String {
        if (!value.isFinite()) return "null"
        if (value == 0.0) return "0"
        if (value < 0.0) return "-" + wireNumber(-value)
        if (value <= MAX_SAFE_INTEGER && value.toLong().toDouble() == value) return value.toLong().toString()
        val source = value.toString()
        val mantissa = source.substringBefore('E')
        val raw = mantissa.replace(".", "").trimStart('0')
        var exponent = source.substringAfter('E', "0").toInt() - mantissa.substringAfter('.', "").length + raw.length - 1
        var digits = raw.trimEnd('0')

        for (count in 1 until digits.length) {
            val lower = digits.take(count).toLong()
            val rest = digits.drop(count)
            val up = rest.first() > '5' || rest.first() == '5' && (rest.drop(1).any { it != '0' } || lower % 2 == 1L)
            val choices = if (up) listOf(lower + 1, lower) else listOf(lower, lower + 1)
            val power = exponent + 1 - count
            val nearest = choices.firstOrNull { (it.toString() + "e" + power).toDouble() == value } ?: continue
            val shortened = nearest.toString()
            exponent = shortened.length - 1 + power
            digits = shortened.trimEnd('0')
            break
        }
        return when (exponent) {
            in -6..-1 -> "0." + "0".repeat(-exponent - 1) + digits
            in 0..20 -> if (digits.length <= exponent + 1) digits.padEnd(exponent + 1, '0')
                else digits.take(exponent + 1) + "." + digits.drop(exponent + 1)
            else -> {
                val fraction = digits.drop(1)
                val coefficient = digits.first().toString() + if (fraction.isEmpty()) "" else ".$fraction"
                coefficient + "e" + (if (exponent >= 0) "+" else "") + exponent
            }
        }
    }

    private class Rejected(val code: SaveCoreErrorCode, detail: String) : RuntimeException(detail)
    private fun reject(code: SaveCoreErrorCode, detail: String): Nothing = throw Rejected(code, detail)

    private fun JsonElement?.stringValue(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonElement?.integer(): Long? {
        val number = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: return null
        return number.toLong().takeIf { it in -MAX_SAFE_INTEGER..MAX_SAFE_INTEGER && it.toDouble() == number }
    }

    private fun JsonElement?.boolValue(): Boolean? = when (this) {
        JsonPrimitive(true) -> true
        JsonPrimitive(false) -> false
        else -> null
    }

    private fun JsonObject.text(key: String, code: SaveCoreErrorCode = MALFORMED_ENVELOPE): String =
        this[key].stringValue()?.takeIf { it.isNotBlank() } ?: reject(code, key)

    private fun checkOldValue(op: JsonObject, current: JsonElement?) {
        val old = op["oldValue"]
        if (old == null || current == null || !sameValue(old, current)) reject(OLD_VALUE_MISMATCH, "oldValue")
    }

    private fun sameValue(a: JsonElement, b: JsonElement): Boolean = when {
        a is JsonArray && b is JsonArray -> a.size == b.size && a.indices.all { sameValue(a[it], b[it]) }
        a is JsonObject && b is JsonObject -> a.keys == b.keys && a.all { (key, value) -> sameValue(value, b.getValue(key)) }
        a is JsonPrimitive && b is JsonPrimitive && !a.isString && !b.isString && a.doubleOrNull != null ->
            a.doubleOrNull == b.doubleOrNull
        else -> a == b
    }

    private data class Proposal(
        val raw: JsonObject, val opId: String, val baseRev: String, val storyDate: String,
        val patch: JsonObject, val ops: JsonArray,
    )

    private fun proposal(request: SaveApplyRequest): Proposal {
        val raw = extractJsonEnvelope(request.rawModelOutput) ?: reject(MALFORMED_ENVELOPE, "JSON")
        if (raw["schemaVersion"].integer() != 1L) reject(MALFORMED_ENVELOPE, "schemaVersion")
        val opId = raw.text("opId")
        val baseRev = raw.text("baseRev")
        val date = raw.text("storyDate")
        val finish = raw["finishReason"].stringValue() ?: reject(MALFORMED_ENVELOPE, "finishReason")
        val patch = raw["recordPatch"] as? JsonObject ?: reject(MALFORMED_ENVELOPE, "recordPatch")
        val stopPoint = patch.text("stopPoint")
        val historyEntry = patch.text("historyEntry")
        val relationsAppend = if ("relationsAppend" in patch) {
            patch["relationsAppend"].stringValue() ?: reject(MALFORMED_ENVELOPE, "relationsAppend")
        } else null
        val arrangementsNew = if ("arrangementsUpdate" in patch) {
            val update = patch["arrangementsUpdate"] as? JsonObject ?: reject(MALFORMED_ENVELOPE, "arrangementsUpdate")
            if (update["oldValue"].stringValue() == null) reject(MALFORMED_ENVELOPE, "oldValue")
            update.text("newValue")
        } else null
        val ops = raw["ops"] as? JsonArray ?: reject(MALFORMED_ENVELOPE, "ops")
        val count = raw["opsCount"].integer() ?: reject(MALFORMED_ENVELOPE, "opsCount")
        if (finish != "stop") reject(TRUNCATED_OUTPUT, "finishReason")
        if (count != ops.size.toLong()) reject(OPS_COUNT_MISMATCH, "opsCount")
        if (canonicalRev(request.files) != baseRev) reject(BASE_REV_MISMATCH, "baseRev")
        if (request.archetype == BookArchetype.CLASSIC_DUAL && ops.isNotEmpty()) reject(UNSUPPORTED_OPS_FOR_CLASSIC, "ops")
        for (field in listOfNotNull(stopPoint, historyEntry, relationsAppend, arrangementsNew)) {
            if (headingInjection.containsMatchIn(normalizeLineEndings(field))) reject(DISALLOWED_OP_OR_FIELD, "heading")
        }
        return Proposal(raw, opId, baseRev, date, patch, ops)
    }

    fun applySaveProposal(request: SaveApplyRequest): SaveApplyResult = try {
        val rawRecord = request.files["record.md"] ?: reject(MALFORMED_ENVELOPE, "record.md")
        val proposal = proposal(request)
        val ids = request.coveredTurns.map { it.id }
        if (ids.any { it.isBlank() }) reject(MALFORMED_ENVELOPE, "turn id")
        val user = request.coveredTurns.lastOrNull { it.role == "user" } ?: reject(MALFORMED_ENVELOPE, "user turn")
        val assistant = request.coveredTurns.lastOrNull { it.role == "assistant" } ?: reject(MALFORMED_ENVELOPE, "assistant turn")
        val cleanUser = user.copy(text = normalizeLineEndings(user.text))
        val cleanAsst = assistant.copy(text = normalizeLineEndings(assistant.text))
        val cleanRecord = sanitizeSurrogates(rawRecord)
        val (version, files) = when (request.archetype) {
            BookArchetype.RICH_TRI_V2 -> richFiles(
                request, proposal, cleanRecord, ids.toSet(),
                turnSlice(request, normalizeLineEndings(proposal.storyDate), cleanUser, cleanAsst),
            )
            BookArchetype.CLASSIC_DUAL -> classicFiles(request, proposal, cleanRecord, cleanUser, cleanAsst)
        }
        if (utf8Bytes(files.getValue("record.md")).size > request.maxRecordBytes) {
            reject(RECORD_BUDGET_EXCEEDED, "record.md")
        }
        val envelopeJson = wireJson(proposal.raw, pretty = false)
        SaveApplyResult.Success(
            computeSaveId(request.bookId, proposal.baseRev, ids), proposal.opId, proposal.baseRev,
            canonicalRev(files), version, "sha256:" + sha256Hex(envelopeJson), files, envelopeJson,
        )
    } catch (rejection: Rejected) {
        SaveApplyResult.Failure(rejection.code, rejection.message.orEmpty())
    }

    private fun nextVersion(current: Long?): Long {
        if (current == null || current !in 0L until MAX_SAFE_INTEGER) reject(INVALID_STATE_TRANSITION, "state_version")
        return current + 1
    }

    private fun turnSlice(request: SaveApplyRequest, date: String, user: SaveTurnRef, assistant: SaveTurnRef): String =
        "${request.playerName}原文：\n${user.text}\n${request.heroineName}末轮原文切片（${date}停点）：\n${assistant.text}"

    private fun escapeClassicField(text: String): String = normalizeLineEndings(text).replace("\n", "\n  ")

    private fun classicFiles(
        request: SaveApplyRequest, p: Proposal, record: String, user: SaveTurnRef, assistant: SaveTurnRef,
    ): Pair<Long, Map<String, String>> {
        val norm = normalizeLineEndings(record)
        val headerEnd = firstH2.find(norm)?.range?.first ?: norm.length
        val headerMax = classicHeaderVersion.findAll(norm.substring(0, headerEnd))
            .maxOfOrNull { it.groupValues[1].toLong() } ?: 0L
        val blockMax = classicBlockVersion.findAll(norm).maxOfOrNull { it.groupValues[1].toLong() } ?: 0L
        val version = nextVersion(maxOf(headerMax, blockMax))
        val next = buildString {
            append(record).append("\n\n## 增量存档 · v$version（${normalizeLineEndings(p.storyDate)}）\n")
            append("- **停点**：").append(escapeClassicField(p.patch.text("stopPoint"))).append('\n')
            append("- **进展**：").append(escapeClassicField(p.patch.text("historyEntry"))).append('\n')
            append("- **末轮（${request.playerName}）**：").append(escapeClassicField(user.text)).append('\n')
            append("- **末轮（${request.heroineName}）**：").append(escapeClassicField(assistant.text))
        }
        return version to mapOf("record.md" to next)
    }

    private fun parseRichSections(record: String): Pair<List<MatchResult>, List<String>> {
        val headings = section.findAll(record).take(labels.size).toList()
        if (headings.size != labels.size || headings.map { it.groupValues[2] }.toSet() != labels.toSet() ||
            headings.any { labels[it.groupValues[1].toInt() - 1] != it.groupValues[2] }) {
            reject(MALFORMED_ENVELOPE, "record.md sections")
        }
        val contents = headings.mapIndexed { index, heading ->
            val end = headings.getOrNull(index + 1)?.range?.first ?: record.length
            val body = record.substring(heading.range.last + 1, end)
            val separator = if (index == headings.lastIndex) "" else layoutBreak.find(body)?.value.orEmpty()
            body.dropLast(separator.length)
        }
        return headings to contents
    }

    private fun richRecord(p: Proposal, record: String, version: Long, lastTurn: String): String {
        val (headings, contents) = parseRichSections(record)
        val rawHeader = record.substring(0, headings.first().range.first)
        val header = rawHeader.removeSuffix(layoutBreak.find(rawHeader)?.value.orEmpty())
        val headerEol = headings.first().groupValues[3].ifEmpty { "\n" }
        val expected = mutableListOf<String>()
        val rendered = buildString {
            val title = titleVersion.replace(header) { it.groupValues[1] + version }
            append(stateVersion.replace(title, "状态版本：v$version")).append(headerEol).append(headerEol)
            headings.forEachIndexed { index, heading ->
                val eol = heading.groupValues[3].ifEmpty { "\n" }
                append(heading.value)
                if (heading.groupValues[3].isEmpty()) append(eol)
                val content = contents[index]
                val next = when (heading.groupValues[1]) {
                    "1" -> normalizeLineEndings(p.patch.text("stopPoint")).trim()
                    "2" -> p.patch["relationsAppend"].stringValue()?.let(::normalizeLineEndings)?.trim()
                        ?.takeIf { it.isNotEmpty() }?.let { content + eol + it } ?: content
                    "3" -> (p.patch["arrangementsUpdate"] as? JsonObject)?.let {
                        val oldVal = normalizeLineEndings(it["oldValue"].stringValue() ?: reject(OLD_VALUE_MISMATCH, "oldValue"))
                        if (normalizeLineEndings(content) != oldVal) reject(OLD_VALUE_MISMATCH, "oldValue")
                        normalizeLineEndings(it.text("newValue")).trim()
                    } ?: content
                    "4" -> content + eol + "- " + normalizeLineEndings(p.patch.text("historyEntry")).trim()
                        .removePrefix("-").trimStart()
                    else -> lastTurn
                }
                expected += next
                append(next)
                if (index < headings.lastIndex) append(eol).append(eol)
            }
        }
        // Post-render round-trip assertion guarantees sections 1-4 cannot be hijacked by injected headings.
        val (_, verified) = parseRichSections(rendered)
        for (i in 0 until 4) {
            if (verified[i] != expected[i]) reject(DISALLOWED_OP_OR_FIELD, "post-render mismatch")
        }
        return rendered
    }

    private fun richFiles(
        request: SaveApplyRequest, p: Proposal, record: String, ids: Set<String>, lastTurn: String,
    ): Pair<Long, Map<String, String>> {
        var state = request.files["state.json"]?.let(::parseObject) ?: reject(MALFORMED_ENVELOPE, "state.json")
        var cast = request.files["cast_memory.json"]?.let {
            parseObject(it) ?: reject(MALFORMED_ENVELOPE, "cast_memory.json")
        }
        val version = nextVersion(state["state_version"].integer())
        for (element in p.ops) {
            val op = element as? JsonObject ?: reject(MALFORMED_ENVELOPE, "ops")
            if ("field" in op && op["field"].stringValue() == null) reject(DISALLOWED_OP_OR_FIELD, "field")
            when (op["target"].stringValue()) {
                "state" -> state = stateOp(state, op, ids)
                "cast" -> cast = castOp(cast ?: reject(DISALLOWED_OP_OR_FIELD, "cast"), op, ids)
                else -> reject(DISALLOWED_OP_OR_FIELD, "target")
            }
        }
        fun encode(obj: JsonObject): String = wireJson(obj.with("state_version", JsonPrimitive(version)), pretty = true)
        return version to buildMap {
            put("record.md", richRecord(p, record, version, lastTurn))
            put("state.json", encode(state))
            cast?.let { put("cast_memory.json", encode(it)) }
        }
    }

    private fun JsonObject.with(field: String, value: JsonElement) = JsonObject(this + (field to value))

    private fun stateOp(state: JsonObject, op: JsonObject, ids: Set<String>): JsonObject {
        val field = op.text("field", DISALLOWED_OP_OR_FIELD)
        return when (op["op"].stringValue()) {
            "set" -> setState(state, op, field)
            "incr" -> {
                if (field !in setOf("cooldown_clean_visits", "not_same_world_count")) reject(DISALLOWED_OP_OR_FIELD, field)
                val delta = op["delta"].integer() ?: reject(INVALID_STATE_TRANSITION, "delta")
                val prev = state[field].integer() ?: reject(INVALID_STATE_TRANSITION, field)
                if (delta !in 1L..5L || prev > MAX_SAFE_INTEGER - delta) reject(INVALID_STATE_TRANSITION, "delta")
                state.with(field, JsonPrimitive(prev + delta))
            }
            "append" -> {
                if (field !in setOf("unlocked_facts", "triggered_traps")) reject(DISALLOWED_OP_OR_FIELD, field)
                appendValue(state, field, op, ids)
            }
            else -> reject(DISALLOWED_OP_OR_FIELD, "state op")
        }
    }

    private val stateSetFields = setOf(
        "story_date", "stage", "stage_label", "cooldown_active", "cooldown_reason", "cooldown_since_date",
        "cooldown_reset_date", "cooldown_clean_visits", "cooldown_retracted", "wechat_added", "recent_summary",
        "family_planning_status",
    )

    private fun setState(state: JsonObject, op: JsonObject, field: String): JsonObject {
        if (field !in stateSetFields) reject(DISALLOWED_OP_OR_FIELD, field)
        val prev = state[field]
        checkOldValue(op, prev)
        val next = op["value"] ?: reject(INVALID_STATE_TRANSITION, field)
        val text = next.stringValue()
        val valid = when (field) {
            "stage" -> {
                val before = prev.integer()
                val after = next.integer()
                before != null && after != null && after in 0L..7L && after - before in 0L..1L
            }
            "cooldown_clean_visits" -> (next.integer() ?: -1) >= 0
            "cooldown_active", "cooldown_retracted" -> next.boolValue() != null
            "wechat_added" -> next.boolValue() != null && !(prev.boolValue() == true && next.boolValue() == false)
            "cooldown_reason", "cooldown_since_date", "cooldown_reset_date" -> text != null
            "recent_summary" -> !text.isNullOrBlank() && text.codePointCount(0, text.length) <= 160
            "family_planning_status" -> text in setOf("undiscussed", "discussing", "agreed", "deferred", "pregnant")
            else -> !text.isNullOrBlank()
        }
        if (!valid) reject(INVALID_STATE_TRANSITION, field)
        return state.with(field, next)
    }

    private fun appendValue(obj: JsonObject, field: String, op: JsonObject, ids: Set<String>?): JsonObject {
        if (ids != null && op["sourceMsgId"].stringValue() !in ids) reject(INVALID_SOURCE_MSG_ID, "sourceMsgId")
        val value = JsonPrimitive(op.text("value", INVALID_STATE_TRANSITION))
        val values = obj[field] as? JsonArray ?: reject(INVALID_STATE_TRANSITION, field)
        return if (value in values) obj else obj.with(field, JsonArray(values + value))
    }

    private fun castOp(cast: JsonObject, op: JsonObject, ids: Set<String>): JsonObject {
        val action = op["op"].stringValue()
        if (action == "merge_pending") return appendValue(cast, "merged_pending_ids", op, null)
        if (action != "actor_set" && action != "actor_append") reject(DISALLOWED_OP_OR_FIELD, "cast op")
        val actorId = op.text("actorId", DISALLOWED_OP_OR_FIELD)
        val actors = cast["actors"] as? JsonObject ?: reject(DISALLOWED_OP_OR_FIELD, "actors")
        val actor = actors[actorId] as? JsonObject ?: reject(DISALLOWED_OP_OR_FIELD, "actorId")
        val field = op.text("field", DISALLOWED_OP_OR_FIELD)
        val next = if (action == "actor_append") {
            if (field != "known_facts") reject(DISALLOWED_OP_OR_FIELD, field)
            appendValue(actor, field, op, ids)
        } else {
            val current = actor[field]
            val booleanField = field.startsWith("knows_") && current.boolValue() != null
            val stringField = (field == "last_interaction" || field.startsWith("impression_")) && current.stringValue() != null
            if (!stringField && !booleanField) reject(DISALLOWED_OP_OR_FIELD, field)
            checkOldValue(op, current)
            val value = op["value"] ?: reject(INVALID_STATE_TRANSITION, field)
            if (booleanField && value.boolValue() == null || stringField && value.stringValue() == null) {
                reject(INVALID_STATE_TRANSITION, field)
            }
            actor.with(field, value)
        }
        return cast.with("actors", actors.with(actorId, next))
    }
}
