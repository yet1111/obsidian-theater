package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.local.ConnectionConfig
import com.ye.zhijiantheater.data.prologue.PrologueCatalog
import com.ye.zhijiantheater.data.workspace.AppEdition
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class OpenSourceSecurityRatchetTest {
    private val src = listOf(File("src"), File("app/src")).first { it.resolve("main").isDirectory }
    private fun xml(path: String) = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        .newDocumentBuilder().parse(src.resolve(path)).documentElement

    @Test fun openSourceSecurityAndBlankShellBoundaries() {
        assertFalse("author sourceSet must not exist in OSS repo", src.resolve("author").exists())
        assertFalse("private CA cert must not exist in OSS repo", src.walkTopDown().any { "gateway_ca" in it.name })
        assertFalse("bundled prologue assets must not exist in blank-shell OSS repo", src.resolve("main/assets/prologues").exists())

        val netConfig = xml("main/res/xml/network_security_config.xml")
        val elements = netConfig.getElementsByTagName("*")
        assertEquals(
            listOf("base-config", "trust-anchors", "certificates"),
            (0 until elements.length).map { elements.item(it).nodeName },
        )
        assertSame(netConfig, elements.item(0).parentNode)
        assertSame(elements.item(0), elements.item(1).parentNode)
        assertSame(elements.item(1), elements.item(2).parentNode)
        assertEquals("false", (elements.item(0) as Element).getAttribute("cleartextTrafficPermitted"))
        assertEquals("system", (elements.item(2) as Element).getAttribute("src"))

        val manifest = src.resolve("main/AndroidManifest.xml").readText()
        for (token in listOf("ACCESS_WIFI_STATE", "CHANGE_WIFI_MULTICAST_STATE", "zhijiantheater")) {
            assertFalse("main manifest must not contain $token", token in manifest)
        }
    }

    @Test fun publicEditionDefaultsAndBlankShellStartup() {
        assertTrue(AppEdition.isPublicEdition)
        assertFalse(AppEdition.allowMacGateway)
        assertTrue(AppEdition.requireHttpsRelay)
        assertEquals("", ConnectionConfig().primaryUrl)
        assertEquals("", AppEdition.defaultFallbackModelId)
        assertEquals("com.ye.zhijiantheater.reader", BuildConfig.APPLICATION_ID)
        assertTrue(PrologueCatalog.books.isEmpty())
        assertNull(PrologueCatalog.startupProject(0, null))
        assertEquals("pending_book", PrologueCatalog.startupProject(1, "pending_book"))
    }

    @Test fun sourceSetsRespectProductionRatchets() {
        val ignoredCatch = Regex("""\bcatch\s*\(\s*ignored\s*:\s*Exception\s*\)""")
        val localBizImport = Regex(
            """(?m)^\s*import\s+com\.ye\.zhijiantheater\.data\.(?:vault|savecore|persona|cardforge|cardimport|relay|backup)\b""",
        )
        val root = src.resolve("main")
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            val rel = file.relativeTo(src).invariantSeparatorsPath
            val lines = file.readLines()
            val code = lines.joinToString("\n")
            assertTrue("$rel exceeds 580 lines (${lines.size})", lines.size <= 580)
            val overWidth = lines.mapIndexedNotNull { idx, line ->
                if (line.length > MAX_LINE_WIDTH) "L${idx + 1}(${line.length})" else null
            }
            val allowedLong = LEGACY_LONG_LINE_CEILINGS[rel] ?: 0
            assertTrue(
                "$rel has ${overWidth.size} lines > $MAX_LINE_WIDTH chars (limit $allowedLong): ${overWidth.take(5)}",
                overWidth.size <= allowedLong,
            )
            assertFalse(rel, code.contains("!" + "!") || code.contains("FontStyle." + "Italic"))
            assertFalse(rel, Regex("""\bcatch\s*\(\s*_\s*:\s*Exception\s*\)""").containsMatchIn(code))
            val ignoredCount = ignoredCatch.findAll(code).count()
            val allowedIgnored = LEGACY_IGNORED_CATCH_CEILINGS[rel] ?: 0
            assertTrue("$rel adds catch(ignored: Exception): $ignoredCount > $allowedIgnored", ignoredCount <= allowedIgnored)
            if (listOf("/ui/", "/service/", "/data/network/").any { it in rel }) {
                assertFalse(rel, Regex("""catch\s*\(\s*\w+\s*:\s*(?:(?:kotlin|java\.lang)\.)?Throwable\s*\)""").containsMatchIn(code))
            }
            if ("/data/" in rel) assertFalse(rel, "import com.ye.zhijiantheater.ui." in code)
            if ("/data/local/" in rel && rel != LEGACY_LOCAL_REVERSE_IMPORT_FILE) {
                assertFalse("$rel must not reverse-import upper data packages", localBizImport.containsMatchIn(code))
            }
            if ("/ui/" in rel) assertFalse(rel, "import kotlinx.serialization.json." in code)
            if ("/ui/theme/" !in rel) assertFalse(rel, "Color(0x" in code)
        }
    }

    private companion object {
        const val MAX_LINE_WIDTH = 140
        const val LEGACY_LOCAL_REVERSE_IMPORT_FILE = "main/java/com/ye/zhijiantheater/data/local/VaultDao.kt"

        val LEGACY_LONG_LINE_CEILINGS = mapOf(
            "main/java/com/ye/zhijiantheater/ui/DirectorLoreCoordinator.kt" to 21,
            "main/java/com/ye/zhijiantheater/ui/TheaterMediaPrefsCoordinator.kt" to 14,
            "main/java/com/ye/zhijiantheater/ui/TheaterViewModel.kt" to 11,
            "main/java/com/ye/zhijiantheater/data/local/VaultDao.kt" to 7,
            "main/java/com/ye/zhijiantheater/data/vault/LocalSavePromptBuilder.kt" to 6,
            "main/java/com/ye/zhijiantheater/ui/ChannelCoordinator.kt" to 6,
            "main/java/com/ye/zhijiantheater/data/vault/StandaloneVaultEngine.kt" to 5,
            "main/java/com/ye/zhijiantheater/data/TheaterRepository.kt" to 4,
            "main/java/com/ye/zhijiantheater/ui/screens/lorebook/LorebookOverview.kt" to 4,
            "main/java/com/ye/zhijiantheater/data/local/OfflineDb.kt" to 3,
            "main/java/com/ye/zhijiantheater/data/network/GatewayTransport.kt" to 3,
            "main/java/com/ye/zhijiantheater/data/local/VaultM2Dao.kt" to 2,
            "main/java/com/ye/zhijiantheater/data/vault/LocalLorebookEngine.kt" to 2,
            "main/java/com/ye/zhijiantheater/data/vault/VaultReadModelMapper.kt" to 2,
            "main/java/com/ye/zhijiantheater/ui/ConnectionCoordinator.kt" to 2,
            "main/java/com/ye/zhijiantheater/ui/RoutingSendGateway.kt" to 2,
            "main/java/com/ye/zhijiantheater/ui/TheaterEngineLogic.kt" to 2,
            "main/java/com/ye/zhijiantheater/ui/components/QuotaWidgets.kt" to 2,
            "main/java/com/ye/zhijiantheater/ui/screens/sheets/SuggestSheet.kt" to 2,
            "main/java/com/ye/zhijiantheater/ui/screens/treasury/QuoteBookTab.kt" to 2,
            "main/java/com/ye/zhijiantheater/VaultImageInterceptor.kt" to 1,
            "main/java/com/ye/zhijiantheater/data/cardimport/PngCardChunkParser.kt" to 1,
            "main/java/com/ye/zhijiantheater/data/relay/ByokErrorTranslator.kt" to 1,
            "main/java/com/ye/zhijiantheater/data/relay/ByokProviderCatalog.kt" to 1,
            "main/java/com/ye/zhijiantheater/data/vault/StandaloneSessionTreeLogic.kt" to 1,
            "main/java/com/ye/zhijiantheater/data/vault/VaultPorts.kt" to 1,
            "main/java/com/ye/zhijiantheater/data/vault/VaultPushLogic.kt" to 1,
            "main/java/com/ye/zhijiantheater/data/vault/VaultRelayCredentialStore.kt" to 1,
            "main/java/com/ye/zhijiantheater/data/vault/VaultRepository.kt" to 1,
            "main/java/com/ye/zhijiantheater/data/vault/VaultSyncEngine.kt" to 1,
            "main/java/com/ye/zhijiantheater/ui/PairingScreenLogic.kt" to 1,
            "main/java/com/ye/zhijiantheater/ui/ReceiptSyncCoordinator.kt" to 1,
            "main/java/com/ye/zhijiantheater/ui/SendOrchestrator.kt" to 1,
            "main/java/com/ye/zhijiantheater/ui/TheaterLoadCoordinator.kt" to 1,
            "main/java/com/ye/zhijiantheater/ui/VaultCoordinator.kt" to 1,
            "main/java/com/ye/zhijiantheater/ui/components/ProseRenderer.kt" to 1,
            "main/java/com/ye/zhijiantheater/ui/components/relay/CcsSyncPickerView.kt" to 1,
            "main/java/com/ye/zhijiantheater/ui/components/relay/RelayProfileEditorView.kt" to 1,
            "main/java/com/ye/zhijiantheater/ui/screens/lorebook/LorebookCards.kt" to 1,
            "main/java/com/ye/zhijiantheater/ui/screens/sheets/RehearseSheet.kt" to 1,
            "main/java/com/ye/zhijiantheater/util/ManuscriptExporter.kt" to 1,
            "main/java/com/ye/zhijiantheater/util/TheaterLogLogic.kt" to 1,
        )

        val LEGACY_IGNORED_CATCH_CEILINGS = mapOf(
            "main/java/com/ye/zhijiantheater/ui/CardForgeController.kt" to 1,
            "main/java/com/ye/zhijiantheater/ui/GalleryManageController.kt" to 2,
            "main/java/com/ye/zhijiantheater/ui/LocalImageRelayController.kt" to 1,
            "main/java/com/ye/zhijiantheater/ui/StudyVaultController.kt" to 1,
        )
    }
}
