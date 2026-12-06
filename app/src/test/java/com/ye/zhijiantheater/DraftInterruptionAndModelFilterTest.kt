package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.VaultTurnDraftEntity
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.model.SendReceipt
import com.ye.zhijiantheater.data.model.SendReceiptStatus
import com.ye.zhijiantheater.data.model.TheaterMessage
import com.ye.zhijiantheater.data.model.TheaterResponse
import com.ye.zhijiantheater.data.network.ChatStreamEvent
import com.ye.zhijiantheater.data.relay.DirectRelayClient
import com.ye.zhijiantheater.data.relay.DirectRelayErrorLogic
import com.ye.zhijiantheater.data.relay.DirectRelayFailureCategory
import com.ye.zhijiantheater.data.relay.DirectRelayFailureException
import com.ye.zhijiantheater.data.relay.DirectRelayRequest
import com.ye.zhijiantheater.data.relay.DirectRelayTurn
import com.ye.zhijiantheater.data.vault.CredentialPrefixLogic
import com.ye.zhijiantheater.ui.screens.reader.TimelineItem
import com.ye.zhijiantheater.ui.screens.reader.buildTimelineItems
import com.ye.zhijiantheater.util.TheaterLog
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

internal class DraftInterruptionAndModelFilterTest : LocalPromptReplayFixture() {

    @Test
    fun freshZeroCharFailureDiscardsEmptyDraftAndNeverEchoesUpstreamStoryText() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val replay = MemoryPromptReplayDao()
        val leakedStory = "PRIVATE_STORY_SECRET_LINE"
        val http = jsonHttp(429, """{"error":{"code":"rate_limit_exceeded","message":"echo $leakedStory"}}""")
        val (engine, creds, drafts) = createEngine(dao, replay, http)
        val model = relayModel(creds)
        val sid = requireNotNull(engine.createLocalSession("p1", "零字失败", model, "").session).id

        val err = engine.streamLocalTurn("p1", sid, "你在吗", model, "req_zero").toList()
            .filterIsInstance<ChatStreamEvent.Error>().single()
        assertFalse(err.interruptedDraft)
        assertTrue(err.rolledBack)
        assertTrue(err.message.contains("429"))
        assertTrue(err.message.contains("rate_limit_exceeded"))
        assertFalse(err.message.contains(leakedStory))
        assertNull(drafts.findDraft("local:test", "book1", sid, "req_zero"))
        assertNull(replay.findDraftSnapshot("local:test", "book1", sid, "req_zero"))
        assertNull(engine.findActiveDraft("p1", sid))
    }

    @Test
    fun midStreamInterruptionPersistsRealRedactedErrorReason() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val replay = MemoryPromptReplayDao()
        val (http, _) = httpClient { _, _ -> interruptedBody() }
        val (engine, creds, drafts) = createEngine(dao, replay, http)
        val model = relayModel(creds)
        val sid = requireNotNull(engine.createLocalSession("p1", "半截中断", model, "").session).id

        val err = engine.streamLocalTurn("p1", sid, "继续说", model, "req_partial").toList()
            .filterIsInstance<ChatStreamEvent.Error>().single()
        assertTrue(err.interruptedDraft)
        val row = requireNotNull(drafts.findDraft("local:test", "book1", sid, "req_partial"))
        assertEquals("INTERRUPTED", row.status)
        assertEquals("半截正文", row.partialText)
        assertTrue(row.errorReason.contains("提前结束"))
        assertFalse(row.errorReason.contains(secretKey))
    }

    @Test
    fun commitPurgesSupersededBranchDraftsButKeepsOtherBranchNonEmptyConflictAndStreamingSnapshot() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val replay = MemoryPromptReplayDao()
        val (http, _) = httpClient { i, _ -> if (i == 1) interruptedBody() else sseBody("新渠道重写成功") }
        val (engine, creds, drafts) = createEngine(dao, replay, http)
        val model = relayModel(creds)
        val sid = requireNotNull(engine.createLocalSession("p1", "精准清理", model, "").session).id

        engine.streamLocalTurn("p1", sid, "旧请求", model, "req_same_head").toList()
        drafts.upsertDraft(VaultTurnDraftEntity(
            ownerKey = "local:test", bookId = "book1", sessionId = sid, requestId = "req_other_branch",
            turnId = "t_other", attempt = 1, seq = 2, mode = "normal", targetMsgId = "", targetUserMsgId = "",
            expectedHeadMsgId = "variant_a", preallocUserMsgId = "ua", preallocAssistantMsgId = "aa",
            userText = "分支A", partialText = "分支A珍贵正文", model = model, status = "CONFLICT",
            errorReason = "分支已切换", updatedAtMs = 50L,
        ))
        drafts.upsertDraft(VaultTurnDraftEntity(
            ownerKey = "local:test", bookId = "book1", sessionId = sid, requestId = "req_streaming_other",
            turnId = "t_live", attempt = 1, seq = 1, mode = "normal", targetMsgId = "", targetUserMsgId = "",
            expectedHeadMsgId = "", preallocUserMsgId = "ul", preallocAssistantMsgId = "al",
            userText = "进行中", partialText = "", model = model, status = "STREAMING",
            errorReason = "", updatedAtMs = 60L,
        ))
        val liveSnap = requireNotNull(replay.findDraftSnapshot("local:test", "book1", sid, "req_same_head"))
            .copy(requestId = "req_streaming_other")
        replay.upsertDraftSnapshot(liveSnap)

        val done = engine.streamLocalTurn("p1", sid, "新请求", model, "req_new").toList()
            .filterIsInstance<ChatStreamEvent.Done>().single()
        assertEquals("新渠道重写成功", done.text)
        assertNull(drafts.findDraft("local:test", "book1", sid, "req_same_head"))
        assertNull(replay.findDraftSnapshot("local:test", "book1", sid, "req_same_head"))
        assertNotNull(drafts.findDraft("local:test", "book1", sid, "req_other_branch"))
        assertNotNull(replay.findDraftSnapshot("local:test", "book1", sid, "req_streaming_other"))
    }

    @Test
    fun legacyStaleEmptyDraftsBeyondEightAreAllAtomicallyPurgedOnRead() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val replay = MemoryPromptReplayDao()
        val (http, _) = httpClient { _, _ -> sseBody("正常回合") }
        val (engine, creds, drafts) = createEngine(dao, replay, http)
        val model = relayModel(creds)
        val sid = requireNotNull(engine.createLocalSession("p1", "历史残骸", model, "").session).id

        engine.streamLocalTurn("p1", sid, "第一句", model, "req_ok").toList()
        repeat(10) { idx ->
            drafts.upsertDraft(VaultTurnDraftEntity(
                ownerKey = "local:test", bookId = "book1", sessionId = sid, requestId = "legacy_$idx",
                turnId = "t_$idx", attempt = 1, seq = 1, mode = "normal", targetMsgId = "", targetUserMsgId = "",
                expectedHeadMsgId = "", preallocUserMsgId = "u_$idx", preallocAssistantMsgId = "a_$idx",
                userText = "失败旧句", partialText = "", model = model, status = "INTERRUPTED",
                errorReason = "直连生成中断", updatedAtMs = 100L + idx,
            ))
        }
        assertNull(engine.findActiveDraft("p1", sid))
        repeat(10) { idx ->
            assertNull(drafts.findDraft("local:test", "book1", sid, "legacy_$idx"))
        }
    }

    @Test
    fun retryZeroCharFailurePreservesPreviousPartialTextAndLogsHttpStatus() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val replay = MemoryPromptReplayDao()
        val http = jsonHttp(503, """{"error":{"code":"service_unavailable","message":"echo $secretKey"}}""")
        val (engine, creds, drafts) = createEngine(dao, replay, http)
        val model = relayModel(creds)
        val sid = requireNotNull(engine.createLocalSession("p1", "重试保正文", model, "").session).id
        drafts.upsertDraft(VaultTurnDraftEntity(
            ownerKey = "local:test", bookId = "book1", sessionId = sid, requestId = "req_retry_keep",
            turnId = "t1", attempt = 1, seq = 1, mode = "normal", targetMsgId = "", targetUserMsgId = "",
            expectedHeadMsgId = "", preallocUserMsgId = "u1", preallocAssistantMsgId = "a1",
            userText = "重发原句", partialText = "之前保留的半截正文", model = model, status = "INTERRUPTED",
            errorReason = "旧原因", updatedAtMs = 100L,
        ))

        val err = engine.retryInterruptedDraft("p1", sid, "req_retry_keep").toList()
            .filterIsInstance<ChatStreamEvent.Error>().single()
        assertTrue(err.interruptedDraft)
        assertTrue(err.message.contains("503"))
        assertFalse(err.message.contains(secretKey))
        val row = requireNotNull(drafts.findDraft("local:test", "book1", sid, "req_retry_keep"))
        assertEquals("INTERRUPTED", row.status)
        assertEquals("之前保留的半截正文", row.partialText)
        assertTrue(row.errorReason.contains("503"))
        assertFalse(row.errorReason.contains(secretKey))
        val dump = TheaterLog.exportText()
        assertTrue(dump.contains("category=http_error"))
        assertTrue(dump.contains("httpStatus=503"))
        assertFalse(dump.contains(secretKey))
    }

    @Test
    fun settlementFailurePreservesOriginalErrorMarksUnrolledBackAndStatusSettlesStrandedDraft() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val replay = MemoryPromptReplayDao()
        val failingDrafts = object : MemoryCardDraftDao(dao, "local:test") {
            override suspend fun deleteOwnedStreamingDraft(
                ownerKey: String, bookId: String, sessionId: String, requestId: String, attempt: Int,
            ): Int = throw IOException("sqlite busy")
        }
        val http = jsonHttp(429, """{"error":{"code":"rate_limit_exceeded"}}""")
        val (engine, creds, _) = createEngine(dao, replay, http, draftDao = failingDrafts)
        val model = relayModel(creds)
        val sid = requireNotNull(engine.createLocalSession("p1", "结算异常", model, "").session).id

        val err = engine.streamLocalTurn("p1", sid, "你好", model, "req_settle").toList()
            .filterIsInstance<ChatStreamEvent.Error>().single()
        assertTrue("Original 429 error must not be overwritten", err.message.contains("429"))
        assertFalse("Stranded STREAMING draft must not claim rolledBack", err.rolledBack)
        assertFalse(err.interruptedDraft)
        assertEquals("STREAMING", failingDrafts.findDraft("local:test", "book1", sid, "req_settle")?.status)

        val status = engine.getLocalRequestStatus("p1", sid, "req_settle")
        assertEquals("interrupted", status.status)
        assertEquals("INTERRUPTED", failingDrafts.findDraft("local:test", "book1", sid, "req_settle")?.status)
    }

    @Test
    fun crossChannelRecoveryAlignsFrozenSnapshotLayoutToTargetChannelSystemPromptMode() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val replay = MemoryPromptReplayDao()
        val (http, captured) = httpClient { n, _ -> if (n == 1) interruptedBody() else sseBody("跨渠道续写完成") }
        val (engine, creds, _) = createEngine(dao, replay, http)
        val sysProfile = creds.upsertLocalProfile(
            "local:test", null, "Sys", "openai", "https://sys.example.com", secretKey,
            "m-sys", listOf("m-sys"), "auto", null, null, true, "system",
        )
        val userTurnProfile = creds.upsertLocalProfile(
            "local:test", null, "UserTurn", "openai", "https://ut.example.com", secretKey,
            "m-ut", listOf("m-ut"), "auto", null, null, true, "user_turn",
        )
        val sysModel = "relay:${sysProfile.id}:m-sys"
        val utModel = "relay:${userTurnProfile.id}:m-ut"
        val sid = requireNotNull(engine.createLocalSession("p1", "跨布局恢复", sysModel, "上回停点").session).id

        val err = engine.streamLocalTurn("p1", sid, "推进剧情", sysModel, "req_layout", listOf("保留导演钉")).toList()
            .filterIsInstance<ChatStreamEvent.Error>().single()
        assertTrue(err.interruptedDraft)
        assertEquals("system", captured[0].getValue("messages").jsonArray[0].jsonObject.getValue("role").jsonPrimitive.content)

        val done = engine.continueInterruptedDraft("p1", sid, "req_layout", utModel).toList()
            .filterIsInstance<ChatStreamEvent.Done>().single()
        assertEquals("半截正文跨渠道续写完成", done.text)
        val recoveredMsgs = captured[1].getValue("messages").jsonArray
        assertEquals("user", recoveredMsgs[0].jsonObject.getValue("role").jsonPrimitive.content)
        assertEquals("assistant", recoveredMsgs[1].jsonObject.getValue("role").jsonPrimitive.content)
        assertTrue(recoveredMsgs[2].jsonObject.getValue("content").jsonPrimitive.content.contains("保留导演钉"))
        assertEquals("user_turn", replay.findPromptSession("local:test", "book1", sid)?.layoutMode)
    }

    @Test
    fun realSocketTimeoutAndSseErrorClassifyAccuratelyThroughDirectRelayClient() = runBlocking {
        val profile = RelayProfile(id = "r1", name = "T", protocol = "openai", baseUrl = "https://relay.example.com")
        val req = DirectRelayRequest(profile, "gpt-4o", "sys", listOf(DirectRelayTurn("user", "hi")))

        val timeoutHttp = OkHttpClient.Builder().addInterceptor { throw SocketTimeoutException("timeout $secretKey") }.build()
        val timeoutErr = runCatching { DirectRelayClient(timeoutHttp).completeText(req, secretKey) }.exceptionOrNull()
        assertTrue(timeoutErr is DirectRelayFailureException)
        val typedTimeout = timeoutErr as DirectRelayFailureException
        assertEquals(DirectRelayFailureCategory.TIMEOUT, typedTimeout.category)
        assertEquals(-1, typedTimeout.httpStatus)
        assertFalse(typedTimeout.message.orEmpty().contains(secretKey))

        val sseBody = "event: error\ndata: {\"error\":{\"code\":\"upstream_busy\",\"message\":\"HTTP 429 leaked $secretKey\"}}\n\n"
        val sseHttp = jsonHttp(200, sseBody, "text/event-stream")
        val sseErr = runCatching { DirectRelayClient(sseHttp).completeText(req, secretKey) }.exceptionOrNull()
        assertTrue(sseErr is DirectRelayFailureException)
        val typedSse = sseErr as DirectRelayFailureException
        assertEquals(DirectRelayFailureCategory.PROVIDER_STREAM_ERROR, typedSse.category)
        assertEquals(-1, typedSse.httpStatus)
        assertFalse(typedSse.message.orEmpty().contains("429"))
        assertFalse(typedSse.message.orEmpty().contains(secretKey))
    }

    @Test
    fun timelineDeduplicatesOrphanReceiptMatchingVisibleDraft() {
        val draft = VaultTurnDraftEntity(
            ownerKey = "gw", bookId = "p", sessionId = "local_s", requestId = "dup_req", turnId = "t1",
            attempt = 1, seq = 1, mode = "swipe", targetMsgId = "m1", targetUserMsgId = "",
            expectedHeadMsgId = "m1", preallocUserMsgId = "u1", preallocAssistantMsgId = "a1",
            userText = "", partialText = "半段", model = "relay:r1:m", status = "INTERRUPTED",
            errorReason = "断流", updatedAtMs = 1L,
        )
        val dupReceipt = SendReceipt("dup_req", "p", "local_s", "local_dup", "", SendReceiptStatus.NEEDS_VERIFICATION)
        val items = buildTimelineItems(
            theater = TheaterResponse(activeSessionId = "local_s", canSend = true),
            messages = listOf(TheaterMessage("m1", "assistant", "正文")),
            orphanReceipts = listOf(dupReceipt),
            isStreamingVisibleHere = false,
            activeReplaceTargetId = "",
            interruptedDraft = draft,
        )
        assertEquals(0, items.count { it is TimelineItem.OrphanReceipt })
        assertEquals(1, items.count { it is TimelineItem.InterruptedDraft })
    }

    @Test
    fun retryLeadingWhitespaceAndContinueZeroNewOutputBothPreserveOldHalfDraft() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val replay = MemoryPromptReplayDao()
        val (http, _) = httpClient { i, _ ->
            if (i == 1) {
                "data: {\"choices\":[{\"delta\":{\"content\":\"  \\n\\t \"}}]}\n\n"
                    .toResponseBody("text/event-stream".toMediaType())
            } else {
                "data: [DONE]\n\n".toResponseBody("text/event-stream".toMediaType())
            }
        }
        val (engine, creds, drafts) = createEngine(dao, replay, http)
        val model = relayModel(creds)
        val sid = requireNotNull(engine.createLocalSession("p1", "半稿保护", model, "").session).id
        drafts.upsertDraft(VaultTurnDraftEntity(
            ownerKey = "local:test", bookId = "book1", sessionId = sid, requestId = "req_guard",
            turnId = "t1", attempt = 1, seq = 1, mode = "normal", targetMsgId = "", targetUserMsgId = "",
            expectedHeadMsgId = "", preallocUserMsgId = "u1", preallocAssistantMsgId = "a1",
            userText = "继续", partialText = "宝贵旧半稿", model = model, status = "INTERRUPTED",
            errorReason = "断流", updatedAtMs = 100L,
        ))

        val retryErr = engine.retryInterruptedDraft("p1", sid, "req_guard").toList()
            .filterIsInstance<ChatStreamEvent.Error>().single()
        assertTrue(retryErr.interruptedDraft)
        assertEquals("宝贵旧半稿", drafts.findDraft("local:test", "book1", sid, "req_guard")?.partialText)

        val contErr = engine.continueInterruptedDraft("p1", sid, "req_guard").toList()
            .filterIsInstance<ChatStreamEvent.Error>().single()
        assertTrue(contErr.interruptedDraft)
        assertEquals("宝贵旧半稿", drafts.findDraft("local:test", "book1", sid, "req_guard")?.partialText)
        assertTrue(dao.listMessages("book1", sid).isEmpty())
    }

    @Test
    fun crossBoundarySecretAndCorruptedSseFrameNeverCommitUnsafeOrTruncatedProse() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val replay = MemoryPromptReplayDao()
        val keyPrefix = secretKey.take(6)
        val keySuffix = secretKey.drop(6)
        val (http, _) = httpClient { i, _ ->
            if (i == 1) {
                ("data: {\"choices\":[{\"delta\":{\"content\":\"$keySuffix\"}}]}\n\n" + "data: [DONE]\n\n")
                    .toResponseBody("text/event-stream".toMediaType())
            } else {
                ("data: {\"choices\":[{\"delta\":{\"content\":\"前段正常\"}}]}\n\n" +
                    "data: {broken json\n\n" +
                    "data: [DONE]\n\n").toResponseBody("text/event-stream".toMediaType())
            }
        }
        val (engine, creds, drafts) = createEngine(dao, replay, http)
        val model = relayModel(creds)
        val sid = requireNotNull(engine.createLocalSession("p1", "交界安全", model, "").session).id
        drafts.upsertDraft(VaultTurnDraftEntity(
            ownerKey = "local:test", bookId = "book1", sessionId = sid, requestId = "req_join",
            turnId = "t1", attempt = 1, seq = 1, mode = "normal", targetMsgId = "", targetUserMsgId = "",
            expectedHeadMsgId = "", preallocUserMsgId = "u1", preallocAssistantMsgId = "a1",
            userText = "续写", partialText = "前文$keyPrefix", model = model, status = "INTERRUPTED",
            errorReason = "断流", updatedAtMs = 100L,
        ))
        val joinErr = engine.continueInterruptedDraft("p1", sid, "req_join").toList()
            .filterIsInstance<ChatStreamEvent.Error>().single()
        assertTrue(joinErr.interruptedDraft)
        val safeSaved = requireNotNull(drafts.findDraft("local:test", "book1", sid, "req_join")).partialText
        assertFalse(safeSaved.contains(secretKey))
        assertEquals("前文$keyPrefix", safeSaved)

        val brokenErr = engine.streamLocalTurn("p1", sid, "新轮", model, "req_broken_sse").toList()
            .filterIsInstance<ChatStreamEvent.Error>().single()
        assertTrue(brokenErr.interruptedDraft)
        val savedBroken = requireNotNull(drafts.findDraft("local:test", "book1", sid, "req_broken_sse"))
        assertEquals("前段正常", savedBroken.partialText)
        assertTrue(savedBroken.errorReason.contains("JSON"))

        val sameEdgeSecret = "26eb6d8d-22e9-4528-a72e-fea7e7d2ea42"
        val seeded = CredentialPrefixLogic(sameEdgeSecret, "前文" + sameEdgeSecret.take(6))
        assertThrows(IOException::class.java) { seeded.accept(sameEdgeSecret.drop(6)) }
        val nonMatch = CredentialPrefixLogic("ABCDEF", "前文ABC")
        assertEquals("", nonMatch.accept("DE"))
        assertEquals("DEX", nonMatch.accept("X"))
        assertEquals("", nonMatch.finish())
    }

    @Test
    fun unwhitelistedCodeDnsCategoryAndHttpBodyReadFailureAreHandledSafely() = runBlocking {
        val profile = RelayProfile(id = "r1", name = "T", protocol = "openai", baseUrl = "https://relay.example.com")
        val req = DirectRelayRequest(profile, "gpt-4o", "sys", listOf(DirectRelayTurn("user", "hi")))

        val leakedCodeHttp = jsonHttp(400, """{"error":{"code":"PRIVATE_STORY_SECRET_LINE"}}""")
        val leakedErr = runCatching { DirectRelayClient(leakedCodeHttp).completeText(req, secretKey) }.exceptionOrNull()
        assertTrue(leakedErr is DirectRelayFailureException)
        assertFalse(leakedErr?.message.orEmpty().contains("PRIVATE_STORY_SECRET_LINE"))
        assertEquals(400, (leakedErr as DirectRelayFailureException).httpStatus)

        val brokenBodyHttp = OkHttpClient.Builder().addInterceptor { chain ->
            val source = object : Source {
                override fun read(sink: Buffer, byteCount: Long): Long = throw IOException("reset")
                override fun timeout() = Timeout.NONE
                override fun close() = Unit
            }.buffer().asResponseBody("application/json".toMediaType(), -1)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(503).message("Unavailable")
                .body(source).build()
        }.build()
        val readErr = runCatching { DirectRelayClient(brokenBodyHttp).completeText(req, secretKey) }.exceptionOrNull()
        assertTrue(readErr is DirectRelayFailureException)
        assertEquals(DirectRelayFailureCategory.HTTP_ERROR, (readErr as DirectRelayFailureException).category)
        assertEquals(503, readErr.httpStatus)

        val dns = DirectRelayErrorLogic.fromTransportException(UnknownHostException("no host"))
        assertEquals(DirectRelayFailureCategory.NETWORK_IO, dns.category)
    }

    @Test
    fun activeDraftPrefersMatchingHeadAndPurgesWhitespaceOnlyStaleDraft() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val replay = MemoryPromptReplayDao()
        val (http, _) = httpClient { _, _ -> sseBody("正常回合") }
        val (engine, creds, drafts) = createEngine(dao, replay, http)
        val model = relayModel(creds)
        val sid = requireNotNull(engine.createLocalSession("p1", "分支优先", model, "").session).id
        engine.streamLocalTurn("p1", sid, "第一句", model, "req_ok").toList()
        val head = requireNotNull(dao.findSession("book1", sid)).headMsgId

        drafts.upsertDraft(VaultTurnDraftEntity(
            ownerKey = "local:test", bookId = "book1", sessionId = sid, requestId = "stale_ws",
            turnId = "tw", attempt = 1, seq = 1, mode = "normal", targetMsgId = "", targetUserMsgId = "",
            expectedHeadMsgId = "", preallocUserMsgId = "uw", preallocAssistantMsgId = "aw",
            userText = "旧", partialText = " \n\t ", model = model, status = "INTERRUPTED",
            errorReason = "断流", updatedAtMs = 500L,
        ))
        drafts.upsertDraft(VaultTurnDraftEntity(
            ownerKey = "local:test", bookId = "book1", sessionId = sid, requestId = "other_conflict",
            turnId = "to", attempt = 1, seq = 1, mode = "normal", targetMsgId = "", targetUserMsgId = "",
            expectedHeadMsgId = "other_head", preallocUserMsgId = "uo", preallocAssistantMsgId = "ao",
            userText = "异分支", partialText = "异分支保留", model = model, status = "CONFLICT",
            errorReason = "分支变化", updatedAtMs = 900L,
        ))
        drafts.upsertDraft(VaultTurnDraftEntity(
            ownerKey = "local:test", bookId = "book1", sessionId = sid, requestId = "same_head_draft",
            turnId = "ts", attempt = 1, seq = 1, mode = "normal", targetMsgId = "", targetUserMsgId = "",
            expectedHeadMsgId = head, preallocUserMsgId = "us", preallocAssistantMsgId = "as",
            userText = "当前分支", partialText = "当前分支保留", model = model, status = "INTERRUPTED",
            errorReason = "断流", updatedAtMs = 200L,
        ))

        val active = requireNotNull(engine.findActiveDraft("p1", sid))
        assertEquals("same_head_draft", active.requestId)
        assertNull(drafts.findDraft("local:test", "book1", sid, "stale_ws"))
    }

    @Test
    fun fullWidthSpaceStaleDraftAtomicModelUpdateAndRemovedModelFallback() = runBlocking {
        val dao = ChapterDao("book1", "local:test")
        seedBook(dao)
        val replay = MemoryPromptReplayDao()
        val requestedModels = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val raw = okio.Buffer().also { chain.request().body?.writeTo(it) }.readUtf8()
            val body = json.parseToJsonElement(raw).jsonObject
            requestedModels += body.getValue("model").jsonPrimitive.content
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("data: {\"choices\":[{\"delta\":{\"content\":\"新\"}}]}\n\n".toResponseBody("text/event-stream".toMediaType()))
                .build()
        }.build()
        val (engine, creds, drafts) = createEngine(dao, replay, http)
        val p = creds.upsertLocalProfile(
            "local:test", null, "P", "openai", "https://p.example.com", secretKey,
            "valid-m", listOf("valid-m"), "auto", null, null, true, "user_turn",
        )
        val removed = "relay:${p.id}:removed-m"
        val valid = "relay:${p.id}:valid-m"
        val sid = requireNotNull(engine.createLocalSession("p1", "核验边界", valid, "").session).id
        drafts.upsertDraft(VaultTurnDraftEntity(
            ownerKey = "local:test", bookId = "book1", sessionId = sid, requestId = "fw_blank",
            turnId = "tf", attempt = 1, seq = 1, mode = "normal", targetMsgId = "", targetUserMsgId = "",
            expectedHeadMsgId = "other_head", preallocUserMsgId = "uf", preallocAssistantMsgId = "af",
            userText = "旧", partialText = "\u3000\u00A0", model = valid, status = "INTERRUPTED",
            errorReason = "断流", updatedAtMs = 10L,
        ))
        assertNull(engine.findActiveDraft("p1", sid))
        assertNull(drafts.findDraft("local:test", "book1", sid, "fw_blank"))

        drafts.upsertDraft(VaultTurnDraftEntity(
            ownerKey = "local:test", bookId = "book1", sessionId = sid, requestId = "req_atomic",
            turnId = "ta", attempt = 1, seq = 1, mode = "normal", targetMsgId = "", targetUserMsgId = "",
            expectedHeadMsgId = "", preallocUserMsgId = "ua", preallocAssistantMsgId = "aa",
            userText = "重试", partialText = "旧半稿", model = removed, status = "INTERRUPTED",
            errorReason = "旧错", updatedAtMs = 20L,
        ))
        val err = engine.retryInterruptedDraft("p1", sid, "req_atomic", removed).toList()
            .filterIsInstance<ChatStreamEvent.Error>().single()
        assertTrue(err.interruptedDraft)
        assertEquals(listOf("valid-m"), requestedModels)
        val updated = requireNotNull(drafts.findDraft("local:test", "book1", sid, "req_atomic"))
        assertEquals("新", updated.partialText)
        assertEquals(valid, updated.model)

        val emptyProfile = creds.upsertLocalProfile(
            "local:test", p.id, "P", "openai", "https://p.example.com", secretKey,
            "", emptyList(), "auto", null, null, true, "user_turn",
        )
        assertEquals("", com.ye.zhijiantheater.data.vault.StandaloneTurnErrorLogic.resolveRecoveryModel(
            "relay:${emptyProfile.id}:removed", "relay:${emptyProfile.id}:removed", "relay:${emptyProfile.id}:removed",
            listOf(emptyProfile),
        ))
    }

    @Test
    fun sseEmptyErrorBrokenErrorEmptyJsonAndSecretModelIdClassifyAccurately() = runBlocking {
        val profile = RelayProfile(id = "r1", name = "T", protocol = "openai", baseUrl = "https://relay.example.com")
        val req = DirectRelayRequest(profile, "gpt-4o", "sys", listOf(DirectRelayTurn("user", "hi")))

        val emptyErrWire = "data: {\"choices\":[{\"delta\":{\"content\":\"半稿\"}}]}\n\n" +
            "event: error\ndata:\n\n" + "data: [DONE]\n\n"
        val emptyErr = runCatching {
            DirectRelayClient(jsonHttp(200, emptyErrWire, "text/event-stream")).completeText(req, secretKey)
        }.exceptionOrNull() as? DirectRelayFailureException
        assertNotNull(emptyErr)
        assertEquals(DirectRelayFailureCategory.PROVIDER_STREAM_ERROR, emptyErr?.category)

        val brokenErrWire = "event: error\ndata: {broken\n\n"
        val brokenErr = runCatching {
            DirectRelayClient(jsonHttp(200, brokenErrWire, "text/event-stream")).completeText(req, secretKey)
        }.exceptionOrNull() as? DirectRelayFailureException
        assertEquals(DirectRelayFailureCategory.JSON_PARSE, brokenErr?.category)

        val zeroJsonErr = runCatching {
            DirectRelayClient(jsonHttp(200, "", "application/json")).completeText(req, secretKey)
        }.exceptionOrNull() as? DirectRelayFailureException
        assertEquals(DirectRelayFailureCategory.EMPTY_BODY, zeroJsonErr?.category)

        val secretModelReq = req.copy(modelId = secretKey)
        val cfgErr = runCatching {
            DirectRelayClient(jsonHttp(200, "{}")).completeText(secretModelReq, secretKey)
        }.exceptionOrNull() as? DirectRelayFailureException
        assertEquals(DirectRelayFailureCategory.INVALID_CONFIG, cfgErr?.category)
    }

    @Test
    fun errorClassifierPreservesFallbackWhenMessageBlank() {
        val unknown = DirectRelayErrorLogic.classify(IOException(""), fallback = "默认提示")
        assertEquals(DirectRelayFailureCategory.NETWORK_IO, unknown.category)
        assertEquals("默认提示", unknown.safeMessage)
    }
}
