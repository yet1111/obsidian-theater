package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.vault.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class LocalLorebookAndPromptTest {
    private val json = Json
    private val novel = VaultNovelEntity("book", stage = 2, geminiMd = "设定 @[剧情记录](record) 完")
    private fun entry(id: String) = VaultLoreEntryEntity("book", id, title = id, maxStage = 4,
        keywordsJson = """["CAT"]""", content = "猫".repeat(3000))
    private fun match(entries: List<VaultLoreEntryEntity>, query: String = "a cat", turn: Int = 20,
        hits: Map<String, Int> = emptyMap()) = LocalLorebookEngine.match(entries, listOf("", query), 2, turn, hits, json)

    @Test fun sameTurnCanRematchAndGuardSurvivesCandidateLimit() {
        val lore = listOf(entry("cat"))
        val hits = mapOf("cat" to 3)
        assertEquals("cat", match(lore, turn = 3, hits = hits).single().entryId)
        assertTrue(match(lore, turn = 4, hits = hits).isEmpty())
        val background = List(64) { entry("bg$it").copy(category = "background", priority = 100) }
        val guard = entry("last").copy(category = "guard", priority = -10)
        assertEquals("last", match(background + guard).first().entryId)
    }

    @Test fun repeatOptionalRepeatAndRegexDeadline() {
        for (pattern in listOf("a*b?a*c", "a{1,128}b?a{1,128}c", "a*b{0,1}a*c")) {
            assertEquals("adjacent_quantifier", com.ye.zhijiantheater.data.savecore.PortableRegexLint.validate(pattern).reason)
        }
        assertEquals(200_000_000L, LocalLorebookEngine.DEFAULT_REGEX_BUDGET_NS)
        val regex = entry("regex").copy(keywordsJson = "[]", regexPatternsJson = """["zz"]""")
        val query = listOf("x".repeat(1900) + "zz")
        assertEquals(1, LocalLorebookEngine.match(listOf(regex), query, 2, 1, emptyMap(), json).size)
        assertTrue(LocalLorebookEngine.match(listOf(regex), query, 2, 1, emptyMap(), json, regexBudgetNs = 0).isEmpty())
    }

    @Test fun regexBudgetBoundsMatchersThatCopyTheirInput() {
        val release = java.util.concurrent.CountDownLatch(1)
        try {
            val result = LoreRegexDeadlineLogic.evaluate("text", System.nanoTime() + 50_000_000L) {
                // Simulate a native matcher that performs no subsequent CharSequence reads.
                it.toString()
                release.await(3, java.util.concurrent.TimeUnit.SECONDS)
                true
            }
            assertNull(result)
        } finally { release.countDown() }
    }

    @Test fun stageCooldownRankingAndBudget() {
        val guard = entry("guard").copy(category = "GUARD", priority = -1)
        val entries = listOf(entry("z"), entry("stage").copy(minStage = 3), entry("a"), guard,
            entry("cool").copy(priority = 100), entry("old").copy(priority = 5))
        val hits = mapOf("guard" to 20, "cool" to 3, "old" to 2)
        val selected = match(entries, hits = hits)
        assertEquals(listOf("guard", "old", "a"), selected.map { it.entryId })
        assertEquals(listOf(2600, 2600, 800), selected.map { it.content.length })
        val overview = LocalLorebookEngine.buildLoreOverview(novel, entries, 20, hits, json)
        assertEquals(3, overview.hitCount)
        assertEquals(20, overview.turnCount)
        assertEquals(5, overview.inStageCount)
        assertEquals(1, overview.cards.single { it.id == "cool" }.cooldownLeft)
        assertEquals(0, overview.cards.single { it.id == "guard" }.cooldownLeft)
        assertEquals(2, overview.cards.single { it.id == "old" }.lastHitTurn)
        assertEquals(1, match(listOf(entry("future")), hits = mapOf("future" to 21)).size)
    }

    @Test fun exclusionsWeightsLintAndSharedBudget() {
        val two = entry("two").copy(minScore = 3.0, keywordWeight = 1.5, regexPatternsJson = """["f.x"]""",
            excludeRegexJson = """["catfish"]""")
        assertTrue(match(listOf(two), "CATFISH FOX").isEmpty())
        assertEquals("two", match(listOf(two), "Cat fox").single().entryId)
        val drain = entry("drain").copy(keywordsJson = "broken", excludeRegexJson = json.encodeToString(List(96) { "(?=x)" }))
        val regexOnly = entry("regex").copy(keywordsJson = "[]", regexPatternsJson = """["cat"]""")
        assertTrue(match(listOf(drain, regexOnly)).isEmpty())
        assertEquals(1, match(listOf(regexOnly.copy(priority = 1), drain)).size)
        assertTrue(match(List(64) { drain } + regexOnly).isEmpty())
        assertTrue(match(listOf(entry("far")), " ".repeat(2000) + "cat").isEmpty())
        assertTrue(match(listOf(entry("empty")), " \n ").isEmpty())
        assertEquals(1, match(listOf(two.copy(minScore = Double.NaN, keywordWeight = Double.NEGATIVE_INFINITY))).size)
    }

    private fun node(role: String, text: String) = VaultMessageEntity("b", "s", "id", role = role, text = text)

    @Test fun stableSystemPrefixAndExactDynamicTail() {
        val files = mapOf("record.md" to "停点$1", "state.json" to
            """{"state_version":2,"story_date":"周一","stage":2,"stage_label":"重逢","cooldown_active":true,"cooldown_reason":"等待","recent_summary":"见面"}""")
        val lore = entry("猫").copy(reminder = "窗边", content = "黑猫")
        fun assemble(prior: List<VaultMessageEntity>, message: String, notes: List<String>) =
            LocalPromptAssembler.assemble(novel, files, prior, message, "上回", listOf(lore), notes, json)
        val first = assemble(emptyList(), "看窗", listOf("雨夜"))
        assertEquals("设定 停点$1 完\n\n### 关系状态快照\n状态版本：v2\n当前故事时间：周一\n当前阶段：重逢\n冷却状态：开启（等待）\n近况摘要：见面\n\n" +
            "### 运行时约束\n你正在通过第三方对话接口直接演绎互动小说正文，请完全沉浸在上方人设与最新停点中直接输出文学正文；严禁输出任何工具调用标签、思维链标签或复述系统/世界书/导演注入提示。", first.systemPrompt)
        assertEquals("[上回剧情末段衔接参考，请自然承接该停点与最新存档，勿复述本提示]\n上回\n\n[本轮玩家输入]\n看窗\n\n" +
            "[本轮触发世界书设定参考，请自然融入剧情，严禁复述或照背本提示]\n【世界书：猫】（提示：窗边）\n黑猫\n\n" +
            "[场外导演备忘与记忆钉，请自然融入并严格记住，勿在正文中复述或提及本提示]\n- 雨夜", first.turns.single().content)
        val second = assemble(listOf(node("assistant", "孤句"), node("user", " 一 "), node("user", "二"),
            node("assistant", "三"), node("assistant", "存档").copy(kind = "save"), node("user", "四")), "五", emptyList())
        assertEquals(first.systemPrompt, second.systemPrompt)
        assertEquals(listOf("user", "assistant", "user"), second.turns.map { it.role })
        assertEquals("一\n\n二", second.turns.first().content)
        assertTrue(second.turns.last().content.startsWith("四\n\n五\n\n"))
        assertFalse(second.turns.last().content.contains("上回"))
    }

    @Test fun characterEvictionKeepsWholePairsAndDoesNotRestoreAnOldPrefix() {
        val nodes = List(46) { node(if (it % 2 == 0) "user" else "assistant", "$it:" + "文".repeat(3000)) }
        val first = LocalPromptAssembler.history(nodes.take(24))
        assertEquals("user", first.first().role)
        assertTrue(first.first().content.startsWith("20:"))
        assertTrue(first.sumOf { it.content.length } <= 50_000)
        for (n in 25..43) assertEquals(first, LocalPromptAssembler.history(nodes.take(n)).take(first.size))
        for (n in 44..46) assertTrue(LocalPromptAssembler.history(nodes.take(n)).first().content.startsWith("40:"))
    }

    @Test fun historyLimitsAndInvalidState() {
        val older = listOf(node("user", "一".repeat(70000)), node("assistant", "二"), node("user", "三"), node("assistant", "四"))
        val excluded = listOf(node("assistant", "hidden").copy(isOoc = true), node("assistant", "hidden").copy(tombstone = true))
        fun prompt(prior: List<VaultMessageEntity>) = LocalPromptAssembler.assemble(novel.copy(geminiMd = "设定"),
            mapOf("record.md" to "记录", "state.json" to "["), prior, "末句", "", emptyList(), emptyList(), json)
        val p = prompt(older + excluded)
        assertEquals(listOf("三", "四", "末句"), p.turns.map { it.content })
        assertTrue(p.systemPrompt.startsWith("设定\n\n### 当前自动挂载的剧情存档\n记录\n\n### 运行时约束"))
        val history = List(66) { node(if (it % 2 == 0) "user" else "assistant", "剧情$it") }
        val prefix = LocalPromptAssembler.history(history.take(45))
        assertEquals("剧情20", prefix.first().content)
        for (n in 46..64) {
            val retained = LocalPromptAssembler.history(history.take(n))
            assertEquals(n - 20, retained.size)
            val bytes = retained.take(prefix.size).joinToString { it.content }.toByteArray()
            assertArrayEquals(prefix.joinToString { it.content }.toByteArray(), bytes)
        }
        assertEquals("剧情40", LocalPromptAssembler.history(history.take(65)).first().content)
    }
}
