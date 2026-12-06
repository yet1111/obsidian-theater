package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.model.*
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.relay.*
import com.ye.zhijiantheater.data.vault.*
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.File

internal class LocalPromptCacheReplayTest : LocalPromptReplayFixture() {

    @Test fun userTurnModeEncodesAllThreeProtocolsAndRoundTripsInCredentialStore() = runBlocking {
        val turns = listOf(
            DirectRelayTurn("user", "第一句"),
            DirectRelayTurn("assistant", "第一答"),
            DirectRelayTurn("user", "第二句"),
        )
        val oaiProfile = RelayProfile(id = "r1", protocol = "openai", systemPromptMode = "user_turn")
        val oai = buildRequestBody(DirectRelayRequest(oaiProfile, "gemini-4-hydrogen-high", "固定设定", turns))
        val oaiMsgs = oai.getValue("messages").jsonArray
        assertEquals(5, oaiMsgs.size)
        assertEquals("user", oaiMsgs[0].jsonObject.getValue("role").jsonPrimitive.content)
        assertEquals("${USER_TURN_SYSTEM_HEADER}固定设定", oaiMsgs[0].jsonObject.getValue("content").jsonPrimitive.content)
        assertEquals("assistant", oaiMsgs[1].jsonObject.getValue("role").jsonPrimitive.content)
        assertEquals(USER_TURN_SYSTEM_ACK, oaiMsgs[1].jsonObject.getValue("content").jsonPrimitive.content)
        assertEquals("user", oaiMsgs[2].jsonObject.getValue("role").jsonPrimitive.content)

        val antProfile = RelayProfile(id = "r2", protocol = "anthropic", systemPromptMode = "user_turn")
        val ant = buildRequestBody(DirectRelayRequest(antProfile, "claude-sonnet", "固定设定", turns))
        assertNull(ant["system"])
        val antMsgs = ant.getValue("messages").jsonArray
        assertEquals(5, antMsgs.size)
        val bootBlock = antMsgs[0].jsonObject.getValue("content").jsonArray[0].jsonObject
        assertEquals("${USER_TURN_SYSTEM_HEADER}固定设定", bootBlock.getValue("text").jsonPrimitive.content)
        assertEquals("ephemeral", bootBlock.getValue("cache_control").jsonObject.getValue("type").jsonPrimitive.content)
        assertEquals(USER_TURN_SYSTEM_ACK, antMsgs[1].jsonObject.getValue("content").jsonPrimitive.content)
        val histBlock = antMsgs[3].jsonObject.getValue("content").jsonArray[0].jsonObject
        assertEquals("ephemeral", histBlock.getValue("cache_control").jsonObject.getValue("type").jsonPrimitive.content)

        val gemProfile = RelayProfile(id = "r3", protocol = "gemini", systemPromptMode = "user_turn")
        val gem = buildRequestBody(DirectRelayRequest(gemProfile, "gemini-4-hydrogen", "固定设定", turns))
        assertNull(gem["systemInstruction"])
        val contents = gem.getValue("contents").jsonArray
        assertEquals(5, contents.size)
        assertEquals("user", contents[0].jsonObject.getValue("role").jsonPrimitive.content)
        assertEquals("model", contents[1].jsonObject.getValue("role").jsonPrimitive.content)

        val store = VaultRelayCredentialStore(temp.newFolder().resolve("store.enc.json"), testCodec(), json)
        val saved = store.upsertLocalProfile(
            "local:u", null, "Ts", "openai", "https://relay.example.com/v1",
            secretKey, "gemini-4-hydrogen-high", listOf("gemini-4-hydrogen-high"),
            "auto", null, null, true, "user_turn",
        )
        assertEquals("user_turn", saved.systemPromptMode)
        assertEquals("user_turn", store.listMaskedProfiles("local:u").single().systemPromptMode)
        val patched = store.patchLocalProfile("local:u", saved.id, systemPromptMode = "system")
        assertEquals(saved.copy(systemPromptMode = "system"), patched)
        assertTrue(store.decryptApiKey(saved.id, "local:u") == secretKey)
    }

    @Test fun consecutiveTurnsPreserveByteIdenticalPrefixWithRecapLoreAndNotes() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val replayDao = MemoryPromptReplayDao()
        val firstBody = "    第1幕正文\n"
        val (http, captured) = httpClient { idx, _ -> sseBody(if (idx == 1) firstBody else "第${idx}幕正文") }
        val (engine, creds, _) = createEngine(dao, replayDao, http, systemPromptMode = "user_turn")
        val model = relayModel(creds)
        val sid = engine.createLocalSession("p1", "测试章", model, "上回停在旧码头").session?.id.orEmpty()

        val done1 = engine.streamLocalTurn("p1", sid, "雨夜推门进来", model, "req1", listOf("保持克制"))
            .toList().filterIsInstance<ChatStreamEvent.Done>().single()
        assertEquals(firstBody, done1.text)

        val done2 = engine.streamLocalTurn("p1", sid, "雨夜再次看窗外", model, "req2", emptyList())
            .toList().filterIsInstance<ChatStreamEvent.Done>().single()
        assertEquals("第2幕正文", done2.text)

        assertEquals(2, captured.size)
        val m1 = captured[0].getValue("messages").jsonArray
        val m2 = captured[1].getValue("messages").jsonArray
        // user_turn layout: [0]=system-as-user, [1]=ack, [2]=turn1-user
        assertEquals(3, m1.size)
        assertEquals(5, m2.size)
        assertEquals(firstBody, m2[3].jsonObject.getValue("content").jsonPrimitive.content)
        for (i in 0..2) {
            assertEquals("Prefix diverged at index $i", m1[i].toString(), m2[i].toString())
        }
        val turn1Content = m1[2].jsonObject.getValue("content").jsonPrimitive.content
        assertTrue(turn1Content.contains("上回停在旧码头"))
        assertTrue(turn1Content.contains("雨夜档案室"))
        assertTrue(turn1Content.contains("保持克制"))
        // Lore already verbatim in retained window must NOT be duplicated on Turn 2
        val turn2Content = m2[4].jsonObject.getValue("content").jsonPrimitive.content
        assertFalse(turn2Content.contains("雨夜档案室"))
    }

    @Test fun swipeVariantsIsolateReplayedUserSnapshotsOnVariantSwitch() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val replayDao = MemoryPromptReplayDao()
        val (http, captured) = httpClient { idx, _ -> sseBody("版本$idx") }
        val (engine, creds, _) = createEngine(dao, replayDao, http)
        val model = relayModel(creds)
        val sid = engine.createLocalSession("p1", "变体章", model, "").session?.id.orEmpty()

        val v1 = engine.streamLocalTurn("p1", sid, "敲门", model, "r1", listOf("笔记甲"))
            .toList().filterIsInstance<ChatStreamEvent.Done>().single()
        dao.upsertLoreEntries(listOf(
            VaultLoreEntryEntity("book1", "door", keywordsJson = """["敲门"]""", content = "门闩", minStage = 1, maxStage = 5),
        ))
        val v2 = engine.streamLocalTurn("p1", sid, "", model, "r2", listOf("笔记乙"), mode = "swipe", targetMsgId = v1.msgId)
            .toList().filterIsInstance<ChatStreamEvent.Done>().single()

        // Both variant snapshots coexist independently keyed by assistantMsgId
        val v2Window = LocalPromptCacheLogic.buildReplayWindow(
            StandaloneSessionTreeLogic.resolveActiveChain(dao.listMessages("book1", sid), v2.msgId),
            replayDao.listTurnSnapshots("local:test", "book1", sid),
            json,
        )
        assertTrue(v2Window.turns.first().content.contains("笔记乙"))
        assertTrue(v2Window.turns.first().content.contains("重新演绎"))
        val store = RoomStandaloneVaultStore(dao, json)
        assertEquals(mapOf("door" to 1), store.loreLastHitTurns("book1", sid))

        // Switch back from v2 to v1 at chain tail, then continue -> replays v1's exact user prompt (笔记甲, NO swipe hint)
        val switched = engine.selectLocalSwipeVariant("p1", sid, v2.msgId, v1.msgId)
        assertTrue(switched.ok)
        assertEquals(emptyMap<String, Int>(), store.loreLastHitTurns("book1", sid))
        assertTrue(engine.selectLocalSwipeVariant("p1", sid, v1.msgId, v2.msgId).ok)
        assertEquals(mapOf("door" to 1), store.loreLastHitTurns("book1", sid))
        assertTrue(engine.selectLocalSwipeVariant("p1", sid, v2.msgId, v1.msgId).ok)
        engine.streamLocalTurn("p1", sid, "沿着原分支续写", model, "r3").toList()
        val turnAfterV1 = captured[2].getValue("messages").jsonArray
        assertEquals(captured[0].getValue("messages").jsonArray[1].toString(), turnAfterV1[1].toString())
        assertTrue(turnAfterV1[1].jsonObject.getValue("content").jsonPrimitive.content.contains("笔记甲"))
        assertFalse(turnAfterV1[1].jsonObject.getValue("content").jsonPrimitive.content.contains("重新演绎"))

        // Second session: continue directly on swiped v2 -> replays v2's exact user prompt (笔记乙 + swipe hint)
        val sid2 = engine.createLocalSession("p1", "变体章二", model, "").session?.id.orEmpty()
        val s2v1 = engine.streamLocalTurn("p1", sid2, "台灯微暗", model, "r4", listOf("原笔记"))
            .toList().filterIsInstance<ChatStreamEvent.Done>().single()
        engine.streamLocalTurn("p1", sid2, "", model, "r5", listOf("新笔记"), mode = "swipe", targetMsgId = s2v1.msgId).toList()
        engine.streamLocalTurn("p1", sid2, "沿着重写分支续写", model, "r6").toList()
        val turnAfterS2V2 = captured[5].getValue("messages").jsonArray
        assertEquals(captured[4].getValue("messages").jsonArray[1].toString(), turnAfterS2V2[1].toString())
        assertTrue(turnAfterS2V2[1].jsonObject.getValue("content").jsonPrimitive.content.contains("新笔记"))
        assertTrue(turnAfterS2V2[1].jsonObject.getValue("content").jsonPrimitive.content.contains("重新演绎"))
    }

    @Test fun threeRetainedConstantsLeaveRoomForANewLoreMatch() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        dao.upsertLoreEntries((1..3).map { i ->
            VaultLoreEntryEntity("book1", "常驻$i", title = "常驻$i", content = "设定$i", constant = true, minStage = 1, maxStage = 5)
        })
        val replay = MemoryPromptReplayDao()
        val (http, _) = httpClient { _, _ -> sseBody("继续") }
        val (engine, creds) = createEngine(dao, replay, http)
        val sid = requireNotNull(engine.createLocalSession("p1", "设定", relayModel(creds), "").session).id
        val first = engine.streamLocalTurn("p1", sid, "推开门", requestId = "one").toList().filterIsInstance<ChatStreamEvent.Done>().single()
        val second = engine.streamLocalTurn("p1", sid, "台灯亮了", requestId = "two").toList().filterIsInstance<ChatStreamEvent.Done>().single()
        val turns = replay.listTurnSnapshots("local:test", "book1", sid).associateBy { it.assistantMsgId }
        val initial = turns.getValue(first.msgId)
        assertEquals(listOf("常驻1", "常驻2", "常驻3"), json.decodeFromString<List<String>>(initial.injectedLoreIdsJson))
        val next = turns.getValue(second.msgId)
        assertEquals(listOf("lore_lamp"), json.decodeFromString<List<String>>(next.injectedLoreIdsJson))
        assertTrue(next.renderedUserText.contains("黄铜台灯"))
        assertFalse(next.renderedUserText.contains("常驻"))
    }

    @Test fun legacyCooldownSurvivesTheFirstNewSnapshotsAndFullySnapshottedBranchesIgnoreOtherHits() {
        val user = VaultMessageEntity("b", "s", "u1", role = "user", text = "旧问")
        val answer = user.copy(msgId = "a1", parentId = "u1", role = "assistant", text = "    旧答\n")
        val second = user.copy(msgId = "u2", parentId = "a1")
        val prior = listOf(user, answer, second, answer.copy(msgId = "a2", parentId = "u2", text = "   新答\n"))
        val snap = VaultPromptTurnSnapshotEntity("owner", "b", "s", "a2", "u2", 1, "新问", """["新设定"]""", "u1", "", 2)
        val oldHits = mapOf("旧设定" to 1, "新设定" to 1)
        val mixed = LocalPromptCacheLogic.buildReplayWindow(prior, listOf(snap), json)
        assertEquals(mapOf("旧设定" to 1, "新设定" to 2), mixed.lastHitTurns(oldHits))
        assertEquals("旧答", mixed.turns[1].content)
        assertEquals("   新答\n", mixed.turns[3].content)
        val first = snap.copy(assistantMsgId = "a1", parentUserMsgId = "u1", injectedLoreIdsJson = "[]")
        val upgraded = LocalPromptCacheLogic.buildReplayWindow(prior, listOf(first, snap), json)
        assertEquals(mapOf("新设定" to 2), upgraded.lastHitTurns(oldHits))
        assertEquals("    旧答\n", upgraded.turns[1].content)
        val oldLore = VaultLoreEntryEntity("b", "旧设定", keywordsJson = """["触发"]""", content = "旧条目")
        fun nextHits(snapshots: List<VaultPromptTurnSnapshotEntity>) = LocalPromptCacheLogic.resolveFreshTurn(
            VaultNovelEntity("b"), emptyMap(), "", prior, "u3", "触发", "", listOf(oldLore), oldHits, emptyList(),
            "system", null, snapshots, json,
        ).injectedLoreIds
        assertTrue(nextHits(listOf(snap)).isEmpty())
        assertEquals(listOf("旧设定"), nextHits(listOf(first, snap)))
    }

    @Test fun emptyArchiveDeltaLeavesRevisionAvailableForDelivery() {
        val novel = VaultNovelEntity("b", geminiMd = "人设")
        fun resolve(rev: String, files: Map<String, String>, session: VaultPromptSessionEntity?) =
            LocalPromptCacheLogic.resolveFreshTurn(novel, files, rev, emptyList(), "u", "问", "", emptyList(), emptyMap(),
                emptyList(), "system", session, emptyList(), json)
        val first = resolve("rev1", emptyMap(), null)
        assertEquals("", first.coveredArchiveRev)
        val frozen = first.toPromptSession("owner", "b", "s", 1)
        assertEquals("", resolve("rev2", mapOf("record.md" to " "), frozen).coveredArchiveRev)
        val delivered = resolve("rev2", mapOf("record.md" to "停点"), frozen)
        assertEquals("rev2", delivered.coveredArchiveRev)
        assertTrue(delivered.renderedUserText.contains("停点"))
    }

    @Test fun archiveDeltaStaysInRoundTwoUntilTheTwentyFourthRoundRefreezesThePrefix() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao, rev = "rev1", record = "旧停点", stage = 1)
        val replayDao = MemoryPromptReplayDao()
        val (http, captured) = httpClient { idx, _ -> sseBody("剧情$idx") }
        val (engine, creds, _) = createEngine(dao, replayDao, http)
        val model = relayModel(creds)
        val sid = engine.createLocalSession("p1", "存档章", model, "").session?.id.orEmpty()

        engine.streamLocalTurn("p1", sid, "第一轮", model, "r1").toList()

        // Simulate an archive save updating book archive head to rev2
        val rev2Files = mapOf(
            "record.md" to "新停点：两人并肩离开档案馆",
            "state.json" to """{"state_version":2,"story_date":"第2日","stage":2,"stage_label":"破冰"}""",
        )
        dao.book = dao.book.copy(archiveRev = "rev2", stage = 2, version = 2)
        dao.putArchiveSnapshotAsHead(VaultArchiveSnapshotEntity("book1", "rev2", true, 2, json.encodeToString(rev2Files)))

        engine.streamLocalTurn("p1", sid, "第二轮", model, "r2").toList()
        engine.streamLocalTurn("p1", sid, "第三轮", model, "r3").toList()

        val sys1 = captured[0].getValue("messages").jsonArray[0].toString()
        val sys2 = captured[1].getValue("messages").jsonArray[0].toString()
        val sys3 = captured[2].getValue("messages").jsonArray[0].toString()
        assertEquals("System prompt must stay frozen after archive update", sys1, sys2)
        assertEquals(sys1, sys3)

        val turn2User = captured[1].getValue("messages").jsonArray[3].jsonObject.getValue("content").jsonPrimitive.content
        assertTrue(turn2User.contains("最新剧情存档更新"))
        assertTrue(turn2User.contains("新停点：两人并肩离开档案馆"))
        assertTrue(turn2User.contains("破冰"))

        // Turn 3 replays Turn 2 verbatim and does NOT duplicate the rev2 delta
        assertEquals(
            captured[1].getValue("messages").jsonArray[3].toString(),
            captured[2].getValue("messages").jsonArray[3].toString(),
        )
        val turn3User = captured[2].getValue("messages").jsonArray[5].jsonObject.getValue("content").jsonPrimitive.content
        assertFalse(turn3User.contains("最新剧情存档更新"))
        for (round in 4..24) {
            val events = engine.streamLocalTurn("p1", sid, "第${round}轮", model, "r$round").toList()
            assertTrue(events.last() is ChatStreamEvent.Done)
        }
        val snapshots = replayDao.listTurnSnapshots("local:test", "book1", sid)
        assertEquals(24, snapshots.size)
        val delta = snapshots.single { it.coveredArchiveRev.isNotEmpty() }
        assertEquals("rev2", delta.coveredArchiveRev)
        assertTrue(delta.renderedUserText.contains("第二轮"))
        assertEquals(23, snapshots.count { it.promptVersion == 1 })
        val session = requireNotNull(replayDao.findPromptSession("local:test", "book1", sid))
        assertEquals(2, session.promptVersion)
        assertEquals("rev2", session.frozenArchiveRev)
        val messages = captured[23].getValue("messages").jsonArray
        assertEquals(28, messages.size)
        assertEquals(session.frozenSystemPrompt, messages.first().jsonObject.getValue("content").jsonPrimitive.content)
        assertTrue(session.frozenSystemPrompt.contains("新停点：两人并肩离开档案馆"))
        assertFalse(messages.drop(1).any { it.toString().contains("最新剧情存档更新") })
    }

    @Test fun interruptedDraftRecoveryReusesExactFrozenSystemAndRenderedUser() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val replayDao = MemoryPromptReplayDao()
        val (http, captured) = httpClient { n, _ -> if (n == 1) interruptedBody() else sseBody("补全后半段") }
        val (engine, creds, _) = createEngine(dao, replayDao, http)
        val model = relayModel(creds)
        val sid = engine.createLocalSession("p1", "恢复章", model, "上回停点").session?.id.orEmpty()

        val err = engine.streamLocalTurn("p1", sid, "台灯亮着", model, "req_drop", listOf("导演钉"))
            .toList().filterIsInstance<ChatStreamEvent.Error>().single()
        assertTrue(err.interruptedDraft)
        assertNotNull(replayDao.findDraftSnapshot("local:test", "book1", sid, "req_drop"))

        // Mutate archive before recovery to verify recovery uses saved draft snapshot
        dao.putArchiveSnapshotAsHead(
            VaultArchiveSnapshotEntity(
                "book1", "rev99", true, 99, json.encodeToString(mapOf("record.md" to "外部变动")),
            ),
        )

        val recovered = engine.continueInterruptedDraft("p1", sid, "req_drop")
            .toList().filterIsInstance<ChatStreamEvent.Done>().single()
        assertEquals("半截正文补全后半段", recovered.text)
        assertNull(replayDao.findDraftSnapshot("local:test", "book1", sid, "req_drop"))

        // Recovered call kept exact system prompt + exact base user text (recap + lore + director notes)
        assertEquals(
            captured[0].getValue("messages").jsonArray[0].toString(),
            captured[1].getValue("messages").jsonArray[0].toString(),
        )
        assertEquals(
            captured[0].getValue("messages").jsonArray[1].toString(),
            captured[1].getValue("messages").jsonArray[1].toString(),
        )
        assertEquals("半截正文", captured[1].getValue("messages").jsonArray[2].jsonObject.getValue("content").jsonPrimitive.content)

        // Next normal turn replays base user + merged full assistant without the ephemeral continuation turn
        engine.streamLocalTurn("p1", sid, "下一句", model, "req_next").toList()
        val nextMsgs = captured[2].getValue("messages").jsonArray
        assertEquals(4, nextMsgs.size)
        assertEquals(captured[0].getValue("messages").jsonArray[1].toString(), nextMsgs[1].toString())
        assertEquals("半截正文补全后半段", nextMsgs[2].jsonObject.getValue("content").jsonPrimitive.content)
    }

    @Test fun credentialInDirectorNotesIsRejectedBeforeAnyDraftOrHttpRequest() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val replay = MemoryPromptReplayDao()
        val (http, requests) = httpClient { _, _ -> sseBody("正文") }
        val (engine, creds, drafts) = createEngine(dao, replay, http)
        val sid = requireNotNull(engine.createLocalSession("p1", "凭据检查", relayModel(creds), "").session).id
        val events = engine.streamLocalTurn("p1", sid, "继续", requestId = "blocked", directorNotes = listOf("备注 $secretKey")).toList()
        assertEquals("响应包含敏感凭据", events.filterIsInstance<ChatStreamEvent.Error>().single().message)
        assertTrue(requests.isEmpty())
        assertNull(drafts.findDraft("local:test", "book1", sid, "blocked"))
        assertNull(replay.findDraftSnapshot("local:test", "book1", sid, "blocked"))
        assertTrue(dao.listMessages("book1", sid).isEmpty())
    }

    @Test fun oocRecoveryKeepsDirectorNotesAndCountWithoutPublishingStorySnapshots() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val replay = MemoryPromptReplayDao()
        val (http, requests) = httpClient { i, _ -> if (i == 1) interruptedBody() else sseBody("续段") }
        val (engine, creds) = createEngine(dao, replay, http)
        val sid = requireNotNull(engine.createLocalSession("p1", "场外", relayModel(creds), "").session).id
        val notes = listOf("保持克制", "保留设问")
        val events = engine.streamLocalTurn("p1", sid, "((场外提问))", requestId = "ooc", directorNotes = notes).toList()
        assertTrue(events.filterIsInstance<ChatStreamEvent.Error>().single().interruptedDraft)
        val saved = requireNotNull(replay.findDraftSnapshot("local:test", "book1", sid, "ooc"))
        assertEquals(2, saved.appliedNotesCount)
        assertTrue(notes.all { it in saved.renderedUserText })
        val recovery = engine.continueInterruptedDraft("p1", sid, "ooc").toList()
        assertEquals(2, recovery.filterIsInstance<ChatStreamEvent.Session>().single().directorNotesCount)
        assertEquals("半截正文续段", recovery.filterIsInstance<ChatStreamEvent.Done>().single().text)
        assertEquals(requests[0].getValue("messages").jsonArray, JsonArray(requests[1].getValue("messages").jsonArray.take(2)))
        assertNull(replay.findDraftSnapshot("local:test", "book1", sid, "ooc"))
        assertNull(replay.findPromptSession("local:test", "book1", sid))
        assertTrue(replay.listTurnSnapshots("local:test", "book1", sid).isEmpty())
        assertTrue(dao.listMessages("book1", sid).all { it.isOoc })
    }

    @Test fun firstRecoveryOfAV5DraftPersistsItsReplayBeforeHttpAndReusesItOnRetry() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val replay = MemoryPromptReplayDao()
        val observed = mutableListOf<VaultPromptDraftSnapshotEntity?>()
        val (http, requests) = httpClient { i, _ ->
            observed += replay.drafts.values.singleOrNull()
            if (i == 1) interruptedBody() else sseBody("重写正文")
        }
        val (engine, creds, drafts) = createEngine(dao, replay, http)
        val model = relayModel(creds)
        val sid = requireNotNull(engine.createLocalSession("p1", "旧草稿", model, "").session).id
        drafts.upsertDraft(VaultTurnDraftEntity(
            ownerKey = "local:test", bookId = "book1", sessionId = sid, requestId = "v5", turnId = "old",
            attempt = 1, seq = 3, mode = "normal", targetMsgId = "", targetUserMsgId = "", expectedHeadMsgId = "",
            preallocUserMsgId = "old_u", preallocAssistantMsgId = "old_a", userText = "台灯微暗",
            partialText = "旧断点", model = model, status = "INTERRUPTED", errorReason = "", updatedAtMs = 1,
        ))
        val first = engine.continueInterruptedDraft("p1", sid, "v5").toList()
        assertTrue(first.filterIsInstance<ChatStreamEvent.Error>().single().interruptedDraft)
        val snapshot = requireNotNull(observed.single())
        assertEquals("old_u", snapshot.parentUserMsgId)
        assertEquals(snapshot, replay.findDraftSnapshot("local:test", "book1", sid, "v5"))
        seedBook(dao, rev = "changed", record = "外部新停点", stage = 2)
        val retry = engine.retryInterruptedDraft("p1", sid, "v5").toList()
        assertEquals("重写正文", retry.filterIsInstance<ChatStreamEvent.Done>().single().text)
        assertEquals(listOf(snapshot, snapshot), observed)
        assertEquals(requests[0].getValue("messages").jsonArray.take(2), requests[1].getValue("messages").jsonArray.toList())
        assertNull(replay.findDraftSnapshot("local:test", "book1", sid, "v5"))
    }

    @Test fun pendingDraftDefersPromotionUntilDiscardAndCleansOnlyReplacedSessions() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val replay = MemoryPromptReplayDao()
        val (http, _) = httpClient { i, _ -> if (i == 1) sseBody("已提交") else interruptedBody() }
        val (engine, creds, drafts) = createEngine(dao, replay, http)
        val sid = requireNotNull(engine.createLocalSession("p1", "待晋升", relayModel(creds), "").session).id
        engine.streamLocalTurn("p1", sid, "第一轮", requestId = "done").toList()
        engine.streamLocalTurn("p1", sid, "第二轮", requestId = "pending").toList()
        val local = requireNotNull(dao.findSession("book1", sid))
        val prompt = requireNotNull(replay.findPromptSession("local:test", "book1", sid))
        val turn = replay.listTurnSnapshots("local:test", "book1", sid).single()
        val draft = requireNotNull(replay.findDraftSnapshot("local:test", "book1", sid, "pending"))
        val remoteId = VaultPushLogic.remoteSessionId("book1", sid)
        val mark = VaultPushWatermark(remoteId, local.headMsgId, local.title, local.archived, local.model, local.messageCount)
        val state = LocalStateEntity(VaultPushLogic.sessionPrefix("book1") + sid, json.encodeToString(mark), 17)
        dao.putVaultState(state)
        val remote = local.copy(sessionId = remoteId, source = "app")
        val messages = dao.listMessages("book1", sid).map { it.copy(sessionId = remoteId) }
        val book = VaultBookWrite(dao.book, emptyList(), emptySet(), listOf(remote to messages), null, emptyList())
        val store = RoomVaultStore(dao, replay, drafts = drafts)
        replay.upsertPromptSession(prompt.copy(sessionId = remoteId))
        replay.upsertTurnSnapshot(turn.copy(sessionId = remoteId))
        replay.upsertDraftSnapshot(draft.copy(sessionId = remoteId))
        val pending = requireNotNull(drafts.findActiveDraft("local:test", "book1", sid))
        for (status in listOf("STREAMING", "CONFLICT", "INTERRUPTED")) {
            drafts.upsertDraft(pending.copy(status = status))
            val result = store.commitWithPromotions("book1", book, emptyList(), setOf(remoteId), "local:test")
            assertTrue(result.promotedSessions.isEmpty())
            assertEquals(local, dao.findSession("book1", sid))
            assertEquals(state, dao.vaultState(state.stateKey))
            assertEquals(prompt, replay.findPromptSession("local:test", "book1", sid))
            assertEquals(listOf(turn), replay.listTurnSnapshots("local:test", "book1", sid))
            assertEquals(draft, replay.findDraftSnapshot("local:test", "book1", sid, "pending"))
        }
        assertNull(replay.findPromptSession("local:test", "book1", remoteId))
        assertNull(replay.findDraftSnapshot("local:test", "book1", remoteId, "pending"))
        assertTrue(replay.listTurnSnapshots("local:test", "book1", remoteId).isEmpty())
        assertTrue(engine.dismissInterruptedDraft("p1", sid, "pending"))
        val promoted = store.commitWithPromotions("book1", null, emptyList(), setOf(remoteId), "local:test").promotedSessions.single()
        assertEquals(sid, promoted.localSessionId)
        assertEquals(remoteId, promoted.remoteSessionId)
        assertNull(dao.findSession("book1", sid))
        assertNull(dao.vaultState(state.stateKey))
        assertNull(replay.findPromptSession("local:test", "book1", sid))
        assertTrue(replay.listTurnSnapshots("local:test", "book1", sid).isEmpty())
        assertNull(replay.findDraftSnapshot("local:test", "book1", sid, "pending"))
    }

    @Test fun messageLimitDropsOneBatchFromFortySixMessagesWith57000Characters() {
        val prior = mutableListOf<VaultMessageEntity>()
        val snaps = mutableListOf<VaultPromptTurnSnapshotEntity>()
        var parent = ""
        for (i in 1..23) {
            val size = if (i <= 10) 100 else 55_000 / 26
            val u = VaultMessageEntity("b1", "s1", "u$i", parentId = parent, role = "user", text = "问".repeat(size))
            val a = VaultMessageEntity("b1", "s1", "a$i", parentId = u.msgId, role = "assistant",
                text = "答".repeat(size + if (i == 23) 55_000 % 26 else 0))
            prior += u
            prior += a
            parent = a.msgId
            snaps += VaultPromptTurnSnapshotEntity(
                "local:t", "b1", "s1", a.msgId, u.msgId, 1,
                u.text, "[]", "u1", "", i.toLong(),
            )
        }
        assertEquals(57_000, prior.sumOf { it.text.length })
        val window = LocalPromptCacheLogic.buildReplayWindow(prior, snaps, json)
        assertEquals(26, window.turns.size)
        assertEquals("u11", window.trimAnchorMsgId)
        assertEquals(55_000, window.turns.sumOf { it.content.length })
        val oversized = prior.dropLast(1) + prior.last().copy(text = prior.last().text + "答".repeat(20_000))
        val trimmed = LocalPromptCacheLogic.buildReplayWindow(oversized, snaps, json)
        assertEquals("u21", trimmed.trimAnchorMsgId)
        assertTrue(trimmed.turns.sumOf { it.content.length.toLong() } <= LocalPromptAssembler.TARGET_HISTORY_CHARS)
    }

    private suspend fun usageFrom(protocol: DirectRelayProtocol, vararg frames: String): TokenUsage? {
        val wire = frames.joinToString("") { "data: $it\n\n" }
        val (http, _) = httpClient { _, _ -> wire.toResponseBody("text/event-stream".toMediaType()) }
        val request = DirectRelayRequest(
            RelayProfile(id = "r", protocol = protocol.wire, baseUrl = "https://relay.example.com/v1"),
            "model-x", "sys", listOf(DirectRelayTurn("user", "hi")),
        )
        return DirectRelayClient(http, json).completeText(request, secretKey).usage
    }

    private suspend fun openAiUsage(vararg counts: String) = usageFrom(
        DirectRelayProtocol.OPENAI, """{"choices":[{"delta":{"content":"好"},"finish_reason":"stop"}]}""",
        *counts.map { """{"choices":[],"usage":{$it}}""" }.toTypedArray(), "[DONE]",
    )

    @Test fun openAiAndDeepSeekCountersSurvivePartialAndZeroUsageFrames() = runBlocking {
        assertEquals(TokenUsage(200, 20, 0, 800, 1020), openAiUsage(
            """"input_tokens":1000,"input_tokens_details":{"cached_tokens":800},"output_tokens":20""",
            """"prompt_tokens":1000,"prompt_tokens_details":{"cached_tokens":0},"completion_tokens":20,"total_tokens":1020""",
        ))
        assertEquals(TokenUsage(150, 10, 0, 350, 510), openAiUsage(
            """"prompt_tokens":500,"prompt_cache_hit_tokens":350,"prompt_cache_miss_tokens":150""",
            """"prompt_tokens":0,"completion_tokens":10,"total_tokens":510""",
        ))
    }

    @Test fun claudeOverOpenAiNormalizesInclusiveAndExclusiveCountersAfterAllFrames() = runBlocking {
        assertEquals(TokenUsage(200, 30, 0, 800, 1030), openAiUsage(
            """"prompt_tokens":1000,"cache_creation_input_tokens":50,"cache_read_input_tokens":800,""" +
                """"completion_tokens":30,"total_tokens":1030""",
            """"prompt_tokens":0""",
        ))
        assertEquals(TokenUsage(150, 30, 0, 850, 1030), openAiUsage(
            """"prompt_tokens":100,"cache_read_input_tokens":850""",
            """"cache_creation_input_tokens":50,"completion_tokens":30""",
            """"prompt_tokens":0""",
        ))
    }

    @Test fun nativeCountersCombineSplitUsageAndUseTheComputedTotalAsALowerBound() = runBlocking {
        val anthropic = usageFrom(DirectRelayProtocol.ANTHROPIC,
            """{"type":"message_start","message":{"usage":{"input_tokens":6,""" +
                """"cache_creation_input_tokens":3,"cache_read_input_tokens":7}}}""",
            """{"type":"content_block_delta","delta":{"type":"text_delta","text":"答"}}""",
            """{"type":"message_delta","delta":{"stop_reason":"end_turn"},""" +
                """"usage":{"input_tokens":0,"cache_read_input_tokens":0,"output_tokens":5}}""",
            """{"type":"message_stop"}""",
        )
        assertEquals(TokenUsage(9, 5, 0, 7, 21), anthropic)
        val gemini = usageFrom(DirectRelayProtocol.GEMINI,
            """{"candidates":[{"content":{"parts":[{"text":"好"}]}}],""" +
                """"usageMetadata":{"promptTokenCount":500,"cachedContentTokenCount":400,"totalTokenCount":500}}""",
            """{"candidates":[{"content":{"parts":[{"text":"的"}]},"finishReason":"STOP"}],"usageMetadata":{"candidatesTokenCount":12}}""",
        )
        assertEquals(TokenUsage(100, 12, 0, 400, 512), gemini)
    }

    @Test fun migration5To6MatchesExportedRoomSchemaV6() {
        val path = "schemas/com.ye.zhijiantheater.data.local.OfflineDb/6.json"
        val schemaFile = listOf(File("app/$path"), File(path)).first { it.isFile }
        val entities = json.parseToJsonElement(schemaFile.readText()).jsonObject
            .getValue("database").jsonObject.getValue("entities").jsonArray
        val expectedTables = setOf("vault_prompt_sessions", "vault_prompt_turn_snapshots", "vault_prompt_draft_snapshots")
        val exported = mutableListOf<String>()
        for (entity in entities) {
            val obj = entity.jsonObject
            val tableName = obj.getValue("tableName").jsonPrimitive.content
            if (tableName !in expectedTables) continue
            exported += obj.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", tableName)
            for (idx in obj.getValue("indices").jsonArray) {
                exported += idx.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", tableName)
            }
        }
        fun norm(sql: String) = sql.replace(Regex("\\s+"), " ").replace(", ", ",").trim()
        assertEquals(4, exported.size)
        assertEquals(exported.map(::norm).sorted(), OfflineDb.MIGRATION_5_6_STATEMENTS.map(::norm).sorted())
    }
}
