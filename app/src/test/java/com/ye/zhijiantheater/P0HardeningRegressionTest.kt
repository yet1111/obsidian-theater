package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.CoreEventOp
import com.ye.zhijiantheater.data.local.CoreEventOrigin
import com.ye.zhijiantheater.data.local.CoreEventStatus
import com.ye.zhijiantheater.data.local.CoreFactCategory
import com.ye.zhijiantheater.data.local.EpisodeStatus
import com.ye.zhijiantheater.data.local.VaultCoreEventEntity
import com.ye.zhijiantheater.data.local.VaultEpisodeCoreInputEntity
import com.ye.zhijiantheater.data.local.VaultEpisodeEntity
import com.ye.zhijiantheater.data.local.VaultEpisodeKeywordEntity
import com.ye.zhijiantheater.data.local.VaultLoreEntryEntity
import com.ye.zhijiantheater.data.network.GatewayHttpException
import com.ye.zhijiantheater.data.network.readTextLimited
import com.ye.zhijiantheater.data.vault.LocalLorebookEngine
import com.ye.zhijiantheater.data.vault.LoreRegexDeadlineLogic
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class P0HardeningRegressionTest {
    private fun response(body: okhttp3.ResponseBody): Response = Response.Builder()
        .request(Request.Builder().url("http://127.0.0.1:8788/__app_api/ping").build())
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .body(body)
        .build()

    @Test
    fun gatewayBodyReaderAcceptsExactLimitAndRejectsDeclaredOrChunkedOverflow() {
        val exact = response("abcdefgh".toResponseBody("application/json".toMediaType()))
        assertEquals("abcdefgh", exact.readTextLimited(8))

        val declaredTooBig = response("123456789".toResponseBody("application/json".toMediaType()))
        assertThrows(GatewayHttpException::class.java) { declaredTooBig.readTextLimited(8) }

        val chunkedSource: BufferedSource = object : Source {
            private var emitted = 0
            override fun read(sink: Buffer, byteCount: Long): Long {
                if (emitted >= 20) return -1L
                sink.writeUtf8("abcd")
                emitted += 4
                return 4L
            }
            override fun timeout(): Timeout = Timeout.NONE
            override fun close() = Unit
        }.buffer()
        val chunkedTooBig = response(chunkedSource.asResponseBody("application/json".toMediaType(), -1L))
        assertThrows(GatewayHttpException::class.java) { chunkedTooBig.readTextLimited(8) }
    }

    @Test
    fun loreRegexPoolSurvivesTwoUninterruptibleStuckTasksWithoutStarvingHealthyMatches() {
        val started = CountDownLatch(2)
        val release = CountDownLatch(1)
        val exited = CountDownLatch(2)
        try {
            repeat(2) {
                val res = LoreRegexDeadlineLogic.evaluate("stuck", System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(40)) {
                    started.countDown()
                    try {
                        while (!release.await(10, TimeUnit.MILLISECONDS)) {
                            // Intentionally ignore interrupts to emulate Android ICU C++ backtracking.
                        }
                    } catch (e: InterruptedException) {
                        while (!release.await(10, TimeUnit.MILLISECONDS)) {
                            // Keep holding thread until test finishes.
                        }
                    } finally {
                        exited.countDown()
                    }
                    true
                }
                assertNull(res)
            }
            assertTrue(started.await(2, TimeUnit.SECONDS))

            val healthy = LoreRegexDeadlineLogic.evaluate(
                "旧码头铜钥匙",
                System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500),
            ) { Regex("铜钥匙").containsMatchIn(it) }
            assertEquals(true, healthy)

            val entries = listOf(
                VaultLoreEntryEntity(
                    bookId = "b1",
                    entryId = "e1",
                    title = "铜钥匙",
                    category = "item",
                    keywordsJson = """["铜钥匙"]""",
                    regexPatternsJson = """["铜.*匙"]""",
                    content = "旧码头铁门的钥匙",
                ),
            )
            val matched = LocalLorebookEngine.match(entries, listOf("他拿出铜质的钥匙"), null, 1, emptyMap(), Json)
            assertEquals(listOf("e1"), matched.map { it.entryId })
        } finally {
            release.countDown()
            assertTrue(exited.await(3, TimeUnit.SECONDS))
        }
    }

    @Test
    fun episodeAndCoreDaosDeleteAllBookRowsWithoutTouchingOtherBooks() = runBlocking {
        val episodes = MemoryEpisodeDao()
        val core = MemoryCoreDao()
        val owner = "local:u"
        episodes.occupy(VaultEpisodeEntity(owner, "b1", "s1", "c1", "u1", "a1", "h1", 1, EpisodeStatus.READY, 1))
        episodes.occupy(VaultEpisodeEntity(owner, "b2", "s1", "c2", "u1", "a1", "h2", 1, EpisodeStatus.READY, 1))
        episodes.insertKeywords(listOf(
            VaultEpisodeKeywordEntity(owner, "b1", "s1", "c1", "钥匙"),
            VaultEpisodeKeywordEntity(owner, "b2", "s1", "c2", "车票"),
        ))
        core.insert(listOf(
            VaultCoreEventEntity(
                owner, "b1", "s1", "e1", "a1", null, null, "h1", 1, 0,
                CoreFactCategory.RELATION, "rel", CoreEventOp.UPSERT, CoreEventOrigin.MANUAL, CoreEventStatus.ACTIVE, null, 1, 1,
            ),
            VaultCoreEventEntity(
                owner, "b2", "s1", "e2", "a1", null, null, "h2", 1, 0,
                CoreFactCategory.RELATION, "rel", CoreEventOp.UPSERT, CoreEventOrigin.MANUAL, CoreEventStatus.ACTIVE, null, 1, 1,
            ),
        ))
        core.link(listOf(
            VaultEpisodeCoreInputEntity(owner, "b1", "s1", "c1", "e1"),
            VaultEpisodeCoreInputEntity(owner, "b2", "s1", "c2", "e2"),
        ))

        episodes.deleteAllForBook(owner, "b1")
        core.deleteAllForBook(owner, "b1")

        assertEquals(listOf("b2"), episodes.rows.map { it.bookId })
        assertEquals(listOf("b2"), episodes.words.map { it.bookId })
        assertEquals(listOf("b2"), core.rows.map { it.bookId })
        assertEquals(listOf("b2"), core.links.map { it.bookId })
    }
}
