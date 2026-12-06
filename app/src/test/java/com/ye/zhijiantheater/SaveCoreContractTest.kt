package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.savecore.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class SaveCoreContractTest {
    private val fixtures = requireNotNull(javaClass.getResourceAsStream("/fixtures/save_core_v1/cases.json"))
        .bufferedReader(Charsets.UTF_8).use { Json.parseToJsonElement(it.readText()).jsonObject }
    private val cases = fixtures.getValue("cases").jsonArray.map { it.jsonObject }
    private val rich get() = request(cases.single { it.string("id") == "rich_happy_path" })
    private val classic get() = request(cases.single { it.string("id") == "classic_happy_path" })

    private fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.content
    private fun JsonObject.int(key: String) = getValue(key).jsonPrimitive.int
    private fun JsonObject.with(key: String, value: JsonElement) = JsonObject(this + (key to value))
    private fun obj(json: String) = Json.parseToJsonElement(json).jsonObject

    private fun request(case: JsonObject) = SaveApplyRequest(
        bookId = case.string("bookId"),
        archetype = BookArchetype.entries.single { it.wire == case.string("archetype") },
        playerName = case.string("playerName"),
        heroineName = case.string("heroineName"),
        maxRecordBytes = case.int("maxRecordBytes"),
        files = case.getValue("files").jsonObject.mapValues { it.value.jsonPrimitive.content },
        coveredTurns = case.getValue("coveredTurns").jsonArray.map {
            val turn = it.jsonObject
            SaveTurnRef(turn.string("id"), turn.string("role"), turn.string("text"))
        },
        rawModelOutput = case.string("rawModelOutput"),
    )

    private fun envelope(request: SaveApplyRequest) = requireNotNull(SaveCore.extractJsonEnvelope(request.rawModelOutput))

    private fun revise(request: SaveApplyRequest, change: (JsonObject) -> JsonObject) =
        request.copy(rawModelOutput = change(envelope(request)).toString())

    private fun withOps(request: SaveApplyRequest, vararg ops: JsonObject) = revise(request) {
        it.with("ops", JsonArray(ops.toList())).with("opsCount", JsonPrimitive(ops.size))
    }

    private fun rebase(request: SaveApplyRequest, files: Map<String, String>) = revise(request.copy(files = files)) {
        it.with("baseRev", JsonPrimitive(SaveCore.canonicalRev(files)))
    }

    private fun success(request: SaveApplyRequest, label: String = ""): SaveApplyResult.Success {
        val result = SaveCore.applySaveProposal(request)
        assertTrue("$label $result", result is SaveApplyResult.Success)
        return result as SaveApplyResult.Success
    }

    private fun rejects(request: SaveApplyRequest, code: SaveCoreErrorCode, label: String = "") {
        val result = SaveCore.applySaveProposal(request)
        assertTrue("$label expected $code", result is SaveApplyResult.Failure)
        assertEquals(label, code, (result as SaveApplyResult.Failure).errorCode)
    }

    @Test fun baselineHashesCoverOrderedUtf8AndNormalizeOnlyLineEndings() {
        assertEquals(fixtures.string("richBaselineRev"), SaveCore.canonicalRev(rich.files))
        assertEquals(fixtures.string("classicBaselineRev"), SaveCore.canonicalRev(classic.files))
        val reversed = rich.files.entries.reversed().associate { it.key to it.value.replace("\n", "\r\n") }
        assertEquals(fixtures.string("richBaselineRev"), SaveCore.canonicalRev(reversed + ("other" to "ignored")))
        assertEquals("a\nb\nc\n", SaveCore.normalizeLineEndings("a\rb\r\nc\n"))
        assertNotEquals(fixtures.string("classicBaselineRev"), SaveCore.canonicalRev(mapOf("record.md" to classic.files.getValue("record.md") + " ")))
    }

    @Test fun allSaveFixtures() {
        assertEquals(14, cases.size)
        for (case in cases) {
            val id = case.string("id")
            val expect = case.getValue("expect").jsonObject
            val request = request(case)
            if (!expect.getValue("ok").jsonPrimitive.boolean) {
                rejects(request, SaveCoreErrorCode.valueOf(expect.string("errorCode")), id)
                continue
            }
            val result = success(request, id)
            assertEquals(id, expect.int("newVersion").toLong(), result.newVersion)
            assertEquals(id, expect.string("saveId"), result.saveId)
            assertEquals(id, envelope(request).string("opId"), result.opId)
            assertEquals(id, SaveCore.canonicalRev(request.files), result.baseRev)
            assertEquals(id, SaveCore.canonicalRev(result.files), result.newRev)
            assertEquals(id, result, success(request.copy(rawModelOutput = result.envelopeJson)))
            val record = result.files.getValue("record.md")
            expect["presentFileKeys"]?.let { keys ->
                assertEquals(id, keys.jsonArray.map { it.jsonPrimitive.content }.toSet(), result.files.keys)
            }
            if (expect["exactPrefixOfOldRecord"]?.jsonPrimitive?.boolean == true) {
                assertBytePrefix(request.files.getValue("record.md"), record)
            }
            expect.getValue("mustContainInRecord").jsonArray.forEach {
                assertTrue("$id missing $it", record.contains(it.jsonPrimitive.content))
            }
            if (request.archetype == BookArchetype.RICH_TRI_V2) assertRich(id, request, result, expect)
        }
    }

    private fun assertRich(id: String, request: SaveApplyRequest, result: SaveApplyResult.Success, expect: JsonObject) {
        val state = obj(result.files.getValue("state.json"))
        val cast = obj(result.files.getValue("cast_memory.json"))
        assertEquals(id, result.newVersion, state.int("state_version").toLong())
        assertEquals(id, result.newVersion, cast.int("state_version").toLong())
        assertEquals(id, expect.string("expectedStoryDate"), state.string("story_date"))
        assertEquals(id, expect.int("expectedStage"), state.int("stage"))
        assertEquals(id, expect.int("expectedUnlockedFactsCount"), state.getValue("unlocked_facts").jsonArray.size)
        expect["expectedCooldownCleanVisits"]?.let { assertEquals(id, it, state["cooldown_clean_visits"]) }
        expect["expectedFamilyPlanning"]?.let { assertEquals(id, it, state["family_planning_status"]) }
        expect["expectedMergedPendingIds"]?.let { assertEquals(id, it, cast["merged_pending_ids"]) }
        val actors = cast.getValue("actors").jsonObject
        expect["expectedActorKnownFactsCount"]?.jsonObject?.forEach { (actorId, n) ->
            assertEquals(id, n.jsonPrimitive.int, actors.getValue(actorId).jsonObject.getValue("known_facts").jsonArray.size)
        }
        val previous = obj(request.files.getValue("state.json"))
        assertEquals(id, previous.keys.toList(), state.keys.toList())
        for (key in listOf("stage_rules", "custom_meta")) {
            assertEquals(id, previous.getValue(key).toString(), state.getValue(key).toString())
        }
        if (expect["mustPreserveUnknownFields"]?.jsonPrimitive?.boolean == true) {
            val oldActors = obj(request.files.getValue("cast_memory.json")).getValue("actors").jsonObject
            assertEquals(id, oldActors.keys.toList(), actors.keys.toList())
            oldActors.forEach { (actorId, old) ->
                val next = actors.getValue(actorId).jsonObject
                assertEquals(id, old.jsonObject.keys.toList(), next.keys.toList())
                old.jsonObject.filterKeys { it !in setOf("known_facts", "last_interaction") }.forEach { (field, value) ->
                    assertEquals("$id/$actorId/$field", value, next[field])
                }
            }
        }
    }

    @Test fun successfulFixtureHashesMatchMacGateway() {
        // Node save-core output for the three successful inputs in the shared fixture.
        val hashes = mapOf(
            "rich_happy_path" to ("57f47f240b2b755e2f4499ca73ff9fe922fc61dcf0ecb85201eae38a6763b936" to
                "a39899079b4ccd2444e0496c32908a26617c5a5af1d8acde979ad40a03e483b7"),
            "rich_stage_step_and_dedup" to ("20f61a11cbb7eb8c539bcf53b5fc49db4cc219d7ccd7718177bcaf971b3bcffa" to
                "0770f7f4735f835a74f44247b94ea2ea42d4c1ef7aea131a52b58839b7b8410c"),
            "classic_happy_path" to ("394743e35ffa3d3ba3a3e7511d1b16ed1933d3c3b2a4f0d3435ca3434f8d9aab" to
                "f1f5f2a6046507f2f152ba761fce4d3aaea6c0a0c20a9cc081f455788fa48c68"),
        )
        hashes.forEach { (id, hash) ->
            val request = request(cases.single { it.string("id") == id })
            val result = success(request)
            assertEquals(id, "sha256:" + hash.first, result.newRev)
            assertEquals(id, "sha256:" + hash.second, result.proposalHash)
            val reordered = revise(request) { JsonObject(it.entries.reversed().associate { entry -> entry.toPair() }) }
            assertEquals(id, result, success(reordered))
        }
    }

    @Test fun allRegexFixtures() {
        val regexCases = fixtures.getValue("portableRegexCases").jsonArray
        assertEquals(16, regexCases.size)
        regexCases.forEach {
            val case = it.jsonObject
            val pattern = case.string("pattern")
            val actual = PortableRegexLint.validate(pattern)
            assertEquals(pattern, case.getValue("valid").jsonPrimitive.boolean, actual.valid)
            assertEquals(pattern, case["reason"]?.jsonPrimitive?.content, actual.reason)
        }
    }

    @Test fun optionalGroupsPreservePrecedingRepeatsAndLiteralBracesRequireEscaping() {
        for (p in listOf("a+(b)?a+", "a+(b){0,1}a+")) assertEquals("adjacent_quantifier", PortableRegexLint.validate(p).reason)
        for (p in listOf("a+(b)a+", "a+(b)?ca+", """abc\}""", "[}]")) assertTrue(p, PortableRegexLint.validate(p).valid)
        assertEquals("syntax", PortableRegexLint.validate("abc}").reason)
    }

    @Test fun regexBoundariesAndEscapedLiterals() {
        for (p in listOf("a".repeat(320), "((((a))))", "a{64,128}", """[(?=)+*]""", """\(\?=a\)""", "(?:a(b))?",
            "(?:打(?:了|过)?个?招呼).{0,14}(?:书店|工作)")) {
            assertTrue(p, PortableRegexLint.validate(p).valid)
        }
        for (p in listOf("", "a".repeat(321), "(((((a)))))", "a{65}", "a{0,129}", "a{1,}", "a{3,2}", "[",
            "(?!a)", "(?<!a)", "(?<name>a)", "(?i)a", """\k<name>""", """\P{L}""", "((ab+))+", "((a|b)c){2}",
            """\d+""", """\w+""", """\s+""", """\bfoo\b""", """\pL""", """\h""", """\z""", "[^]]", "[a&&b]",
            "a?".repeat(20), "[0-9]*[0-9]*x")) {
            assertFalse(p, PortableRegexLint.validate(p).valid)
        }
    }

    @Test fun protectedStateAndActorFieldsRejectTheEntireBatch() {
        val valid = obj("""{"target":"state","op":"incr","field":"not_same_world_count","delta":1}""")
        val badOps = listOf(
            obj("""{"target":"state","op":"set","field":"wechat_added","oldValue":true,"value":false}""") to SaveCoreErrorCode.INVALID_STATE_TRANSITION,
            obj("""{"target":"cast","op":"actor_append","actorId":"invented","field":"known_facts","value":"x","sourceMsgId":"m_002"}""") to SaveCoreErrorCode.DISALLOWED_OP_OR_FIELD,
            obj("""{"target":"cast","op":"actor_set","actorId":"actor_xu","field":"profile","oldValue":"角色智能体/许晴.md","value":"x"}""") to SaveCoreErrorCode.DISALLOWED_OP_OR_FIELD,
            obj("""{"target":"state","op":"set","field":"state_version","oldValue":26,"value":27}""") to SaveCoreErrorCode.DISALLOWED_OP_OR_FIELD,
            obj("""{"target":"state","op":"incr","field":"not_same_world_count","delta":6}""") to SaveCoreErrorCode.INVALID_STATE_TRANSITION,
            obj("""{"target":"state","op":"incr","field":"not_same_world_count","delta":"1"}""") to SaveCoreErrorCode.INVALID_STATE_TRANSITION,
            obj("""{"target":"state","op":"set","field":"family_planning_status","oldValue":"undiscussed","value":"other"}""") to SaveCoreErrorCode.INVALID_STATE_TRANSITION,
            obj("""{"target":"cast","op":"actor_append","actorId":"actor_xu","field":"known_facts","value":"x"}""") to SaveCoreErrorCode.INVALID_SOURCE_MSG_ID,
        )
        val request = rich
        val initial = request.files.toMap()
        for ((op, code) in badOps) {
            rejects(withOps(request, valid, op), code)
            assertEquals(initial, request.files)
        }
    }

    @Test fun arrangementsCompareTheExactSectionText() {
        val edited = revise(rich) { env ->
            val patch = env.getValue("recordPatch").jsonObject
            val update = patch.getValue("arrangementsUpdate").jsonObject
            env.with("recordPatch", patch.with("arrangementsUpdate",
                update.with("oldValue", JsonPrimitive(update.string("oldValue") + " "))))
        }
        rejects(edited, SaveCoreErrorCode.OLD_VALUE_MISMATCH)
    }

    private fun assertBytePrefix(previous: String, next: String) {
        val prefix = previous.toByteArray(Charsets.UTF_8)
        val full = next.toByteArray(Charsets.UTF_8)
        assertTrue(full.size > prefix.size)
        assertArrayEquals(prefix, full.copyOfRange(0, prefix.size))
    }

    @Test fun consecutiveSavesExtendHistoryByteForByte() {
        for (template in listOf(classic, rich)) {
            val request = revise(withOps(template)) { env ->
                val patch = env.getValue("recordPatch").jsonObject
                env.with("recordPatch", JsonObject(patch - "arrangementsUpdate" - "relationsAppend"))
            }
            val oldRecord = request.files.getValue("record.md").replace("\n", "\r\n")
                .replace("\r\n\r\n## 5", "  \r\n\r\n\r\n## 5")
            val first = success(rebase(request, request.files + ("record.md" to oldRecord)))
            val secondRequest = revise(rebase(request, first.files)) { it.with("opId", JsonPrimitive("op_next")) }
            val second = success(secondRequest)
            fun history(record: String) = when (template.archetype) {
                BookArchetype.CLASSIC_DUAL -> record
                BookArchetype.RICH_TRI_V2 -> record.substringAfter("## 4 历史\r\n").substringBefore("\r\n\r\n## 5")
            }
            val middle = history(first.files.getValue("record.md"))
            assertBytePrefix(history(oldRecord), middle)
            assertBytePrefix(middle, history(second.files.getValue("record.md")))
            assertEquals(first.newRev, second.baseRev)
            assertEquals(first.newVersion + 1, second.newVersion)
            rejects(secondRequest.copy(files = request.files), SaveCoreErrorCode.BASE_REV_MISMATCH)
        }
    }

    @Test fun unicodeSummaryLimitAndRecordByteBudgetAreInclusive() {
        val op = obj("""{"target":"state","op":"set","field":"recent_summary"}""")
            .with("oldValue", obj(rich.files.getValue("state.json")).getValue("recent_summary"))
        val allowed = withOps(rich, op.with("value", JsonPrimitive("😀".repeat(160))))
        val result = success(allowed)
        val size = result.files.getValue("record.md").toByteArray(Charsets.UTF_8).size
        assertEquals(result, success(allowed.copy(maxRecordBytes = size)))
        rejects(allowed.copy(maxRecordBytes = size - 1), SaveCoreErrorCode.RECORD_BUDGET_EXCEEDED)
        rejects(withOps(rich, op.with("value", JsonPrimitive("😀".repeat(161)))), SaveCoreErrorCode.INVALID_STATE_TRANSITION)
    }

    @Test fun optionalCastFileAndDeduplication() {
        val withoutCast = rebase(withOps(rich), rich.files - "cast_memory.json")
        assertEquals(setOf("record.md", "state.json"), success(withoutCast).files.keys)
        val actorOp = envelope(rich).getValue("ops").jsonArray.first { it.jsonObject["op"] == JsonPrimitive("actor_append") }.jsonObject
        val pending = obj("""{"target":"cast","op":"merge_pending","value":"pend_002"}""")
        rejects(withOps(withoutCast, actorOp), SaveCoreErrorCode.DISALLOWED_OP_OR_FIELD)
        assertEquals(success(withOps(rich, actorOp, pending)).files, success(withOps(rich, actorOp, actorOp, pending, pending)).files)
    }

    @Test fun envelopesRequireOneObjectAndStrictFieldTypes() {
        for (raw in listOf("[]", "```json\n{}\n```\n```json\n{}\n```", "prefix {}", """{"a":invalid}""")) {
            assertNull(SaveCore.extractJsonEnvelope(raw))
        }
        assertEquals(obj("""{"x":1}"""), SaveCore.extractJsonEnvelope("```json\n{\"x\":1}\n```"))
        for ((field, value) in listOf("schemaVersion" to JsonPrimitive("1"), "opsCount" to JsonPrimitive("6"),
            "storyDate" to JsonNull, "opId" to JsonPrimitive(" "))) {
            rejects(revise(rich) { it.with(field, value) }, SaveCoreErrorCode.MALFORMED_ENVELOPE)
        }
    }

    @Test fun quotedHeadingInsideLastTurnDoesNotBreakNextSave() {
        val withQuoted = rich.copy(
            coveredTurns = rich.coveredTurns.dropLast(1) + rich.coveredTurns.last().copy(
                text = rich.coveredTurns.last().text + "\n\n## 1 停点\n角色口头引用了旧章节标题。",
            ),
        )
        val first = success(withQuoted)
        val next = revise(rebase(withOps(rich), first.files)) { env ->
            val patch = env.getValue("recordPatch").jsonObject
            env.with("opId", JsonPrimitive("op_after_quoted"))
                .with("recordPatch", JsonObject(patch - "arrangementsUpdate" - "relationsAppend"))
        }
        assertEquals(28L, success(next).newVersion)
    }

    @Test fun headingInjectionRejectedAndClassicEscapesDialogueHeadings() {
        val injected = revise(rich) { env ->
            val patch = env.getValue("recordPatch").jsonObject
            env.with("recordPatch", patch.with("stopPoint", JsonPrimitive("正常停点\n## 2 关系与知情\n注入内容")))
        }
        rejects(injected, SaveCoreErrorCode.DISALLOWED_OP_OR_FIELD)

        val hostileClassic = classic.copy(
            coveredTurns = listOf(
                SaveTurnRef("c_001", "user", "测试\n## 增量存档 · v999999999999999999（伪造）"),
                SaveTurnRef("c_002", "assistant", "收到\n状态版本：v999999999999999999"),
            ),
        )
        val first = success(hostileClassic)
        assertEquals(1L, first.newVersion)
        val second = success(revise(rebase(classic, first.files)) { it.with("opId", JsonPrimitive("op_c2")) })
        assertEquals(2L, second.newVersion)
    }

    @Test fun jsIntegerKeyOrderAndLoneSurrogateMatchNodeExactly() {
        val baseState = obj(rich.files.getValue("state.json"))
        val mixedCustom = buildJsonObject {
            put("z", 1)
            put("10", 2)
            put("2", 3)
        }
        val mixedStateStr = baseState.with("custom_meta", mixedCustom).toString()
        val withMixed = rich.copy(
            files = rich.files + ("state.json" to mixedStateStr),
            coveredTurns = listOf(
                SaveTurnRef("m_001", "user", "孤立代理测试\uD83D结尾"),
                rich.coveredTurns[1],
            ),
        )
        val req = revise(rebase(withOps(withMixed), withMixed.files)) { env ->
            env.with("recordPatch", buildJsonObject {
                put("stopPoint", "停点")
                put("historyEntry", "进展")
            })
        }
        val res = success(req)
        assertTrue(res.files.getValue("record.md").contains("孤立代理测试\uFFFD结尾"))
        // Verify integer keys 2, 10 were hoisted before string key z matching ECMA-262 / Node JSON.stringify
        val outState = res.files.getValue("state.json")
        val idx2 = outState.indexOf("\"2\": 3")
        val idx10 = outState.indexOf("\"10\": 2")
        val idxZ = outState.indexOf("\"z\": 1")
        assertTrue("Expected JS key order 2 < 10 < z", idx2 in 0 until idx10 && idx10 < idxZ)
    }
}
