package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.*
import com.ye.zhijiantheater.data.vault.*
import com.ye.zhijiantheater.data.model.RelayProfile
import com.ye.zhijiantheater.data.relay.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class LocalLoreAndGreetingPromptTest {
    private val item = VaultLoreEntryEntity("b","one", content = "设定", keywordsJson = """["A"]""", maxStage = 99)
    private fun hits(query: String, vararg rows: VaultLoreEntryEntity) =
        LocalLorebookEngine.match(rows.toList(), listOf(query), 1, 5, emptyMap(), Json)
    @Test fun secondaryModesAndCase() {
        for ((mode, expected) in mapOf("AND_ANY" to true, "AND_ALL" to false, "NOT_ANY" to false, "NOT_ALL" to true)) {
            val row = item.copy(secondaryKeysJson = """["B","C"]""", secondaryMode = mode, caseSensitive = true)
            assertEquals(expected, hits("A B",row).isNotEmpty())
            assertTrue(hits("a b",row).isEmpty())
        }
    }
    @Test fun constantsRespectBudgetAndDisabled() {
        val rows = (1..7).map { item.copy(entryId = it.toString(), constant = true, content = "字".repeat(3000)) }
        val result = hits("",item.copy(enabled = false, constant = true, priority = 100), *rows.toTypedArray())
        assertEquals(listOf("1","2","3"), result.map { it.entryId })
        assertEquals(6000, result.sumOf { it.content.length })
    }
    @Test fun eachProtocolStartsWithUserAndOnlyUsesSelectedBranch() {
        fun root(id: String) = VaultMessageEntity("b","s",id,role = "assistant",kind = CARD_GREETING_KIND,text = id)
        val chain = StandaloneSessionTreeLogic.resolveActiveChain(listOf(root("alternate"),root("chosen")), "chosen")
        val turns = LocalPromptAssembler.history(chain) + DirectRelayTurn("user","继续")
        for (protocol in DirectRelayProtocol.entries) {
            val body = buildRequestBody(DirectRelayRequest(RelayProfile(protocol = protocol.wire), "story", "", turns))
            val messages = (body["messages"] ?: body.getValue("contents")).jsonArray
                .filter { it.jsonObject["role"]?.jsonPrimitive?.content != "system" }
            assertEquals("user",messages.first().jsonObject.getValue("role").jsonPrimitive.content)
            assertTrue(messages.first().toString().contains("请呈现本书开场。"))
            assertTrue(messages[1].toString().contains("chosen"))
            assertFalse(body.toString().contains("alternate"))
        }
    }
    @Test fun importedRegexHonorsDeadlineAndConstantBypassesCooldown() {
        val regex = item.copy(useRegex = true, keywordsJson = """["A.+"]""")
        assertTrue(LocalLorebookEngine.match(listOf(regex),listOf("ABC"),1,1,emptyMap(),Json,regexBudgetNs = 0).isEmpty())
        val guard = item.copy(entryId = "guard",category = "guard")
        val constant = item.copy(entryId = "constant",constant = true,priority = -1)
        val rows = LocalLorebookEngine.match(listOf(item,constant,guard),listOf("A"),1,5,mapOf("constant" to 4),Json)
        assertEquals(listOf("guard","constant","one"),rows.map { it.entryId })
    }
    @Test fun onlyRootGreetingBecomesAnEvictablePair() {
        val root = VaultMessageEntity("b","s","root",role = "assistant",kind = CARD_GREETING_KIND,text = "开场")
        val story = (1..50).map { root.copy(kind = "", role = if (it % 2 == 1) "user" else "assistant", text = it.toString()) }
        assertEquals(listOf("请呈现本书开场。","开场"), LocalPromptAssembler.history(listOf(root)).map { it.content })
        assertFalse(LocalPromptAssembler.history(listOf(root) + story).any { it.content.contains("开场") })
        assertTrue(LocalPromptAssembler.history(listOf(root.copy(kind = ""))).isEmpty())
    }
}
