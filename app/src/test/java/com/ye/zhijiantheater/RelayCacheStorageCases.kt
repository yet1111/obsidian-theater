package com.ye.zhijiantheater

import com.ye.zhijiantheater.data.relay.*
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

internal abstract class RelayCacheStorageCases : RelayCacheFixture() {
    private suspend fun accept(store: RelayCapabilityMemory, identity: RelayCacheIdentity, field: DirectRelayOptionalField) {
        val lease = store.beginRequest(identity, key, emptySet())
        try {
            store.recordAccepted(lease, setOf(field))
        } finally {
            store.endRequest(lease)
        }
    }

    @Test fun channelAndModelKeysPreserveRoutingIdentityWithoutUrlSpellingAliases() = runBlocking {
        val id = target()
        val caps = InMemoryRelayCapabilityStore()
        accept(caps, id, routing)
        caps.setPreferences(id.channel, RelayCacheHintPref.DISABLED, null)
        val equivalent = target(profile.copy(baseUrl = "HTTPS://ROUTE.EXAMPLE:443/Case/v1/chat/completions///"))
        assertEquals(id, equivalent)
        assertEquals(caps.snapshot(id), caps.snapshot(equivalent))
        assertEquals(target(profile.copy(baseUrl = "HTTP://HOST:80/Api/v1/")), target(profile.copy(baseUrl = "http://host/Api/v1")))
        for (other in listOf(
            target(profile.copy(id = "other")), target(owner = "another-owner"),
            target(profile.copy(baseUrl = "https://route.example/case/v1")),
            id.copy(channel = id.channel.copy(protocol = DirectRelayProtocol.ANTHROPIC)),
        )) {
            assertEquals(RelayChannelCacheSnapshot(), caps.snapshot(other))
        }
        val otherModel = caps.snapshot(target(model = id.modelId.lowercase()))
        assertTrue(otherModel.verifiedFields.isEmpty())
        assertEquals(RelayCacheHintPref.DISABLED, otherModel.stickyRoutingPref)
    }

    @Test fun olderSuccessCannotUndoANewerRejectionOrProbeInEitherStoreInstance() = runBlocking {
        val dir = temp.newFolder()
        val f = dir.resolve("caps.json")
        val first = FileRelayCapabilityStore(f, json)
        val second = FileRelayCapabilityStore(dir.resolve("./caps.json"), json)
        val id = target()
        val early = first.beginRequest(id, key, emptySet())
        val late = second.beginRequest(id, key, emptySet())
        second.recordRejected(late, setOf(control))
        first.recordAccepted(early, setOf(control, routing))
        second.endRequest(late)
        first.endRequest(early)
        assertEquals(setOf(control), first.snapshot(id).rejectedFields)
        assertEquals(setOf(routing), second.snapshot(id).verifiedFields)
        val old = first.beginRequest(id, key, emptySet())
        val probe = second.beginRequest(id, key, setOf(control))
        first.recordAccepted(old, setOf(control))
        assertEquals(setOf(control), second.snapshot(id).rejectedFields)
        val duringProbe = first.beginRequest(id, key, emptySet())
        second.recordAccepted(probe, setOf(control))
        first.recordRejected(duringProbe, setOf(control))
        first.endRequest(duringProbe)
        first.recordRejected(old, setOf(control))
        first.endRequest(old)
        second.endRequest(probe)
        assertEquals(setOf(control, routing), first.snapshot(id).verifiedFields)
        assertTrue(first.snapshot(id).rejectedFields.isEmpty())
    }

    @Test fun modelEvidenceUsesAccessOrderAndPreferencesSurviveEvictionAndReload() = runBlocking {
        val dir = temp.newFolder()
        val file = dir.resolve("caps.json")
        val caps = FileRelayCapabilityStore(file, json) { 1L }
        val id = target()
        caps.setPreferences(id.channel, RelayCacheHintPref.DISABLED)
        for (i in 0 until 128) {
            accept(caps, target(model = "model$i"), stickyUser)
            caps.setPreferences(id.channel.copy(profileId = "profile$i"), null, RelayCacheHintPref.ENABLED)
        }
        val m0 = target(model = "model0")
        assertEquals(setOf(stickyUser), caps.snapshot(m0).verifiedFields)
        accept(caps, target(model = "model128"), stickyUser)
        caps.flush()
        val coldDir = temp.newFolder()
        assertTrue(dir.copyRecursively(coldDir, overwrite = true))
        val cold = FileRelayCapabilityStore(coldDir.resolve(file.name), json)
        assertEquals(setOf(stickyUser), cold.snapshot(m0).verifiedFields)
        assertTrue(cold.snapshot(target(model = "model1")).verifiedFields.isEmpty())
        assertEquals(RelayCacheHintPref.DISABLED, cold.snapshot(id).stickyRoutingPref)
        val preferenceOnly = temp.newFolder()
        dir.listFiles().orEmpty().filter { it != file }.forEach { it.copyTo(preferenceOnly.resolve(it.name)) }
        val withoutEvidence = FileRelayCapabilityStore(preferenceOnly.resolve(file.name), json).snapshot(m0)
        assertEquals(RelayCacheHintPref.DISABLED, withoutEvidence.stickyRoutingPref)
        assertTrue(withoutEvidence.verifiedFields.isEmpty())
        assertEquals(RelayCacheHintPref.ENABLED, cold.snapshot(id.copy(channel = id.channel.copy(profileId = "profile0"))).cacheControlPref)
    }

    @Test fun canonicalPathsShareKeyAndDurableWritesAndAnUnreadableKeyIsNeverRotated() = runBlocking {
        val dir = temp.newFolder()
        val keyFile = dir.resolve("key")
        val keys = (0 until 12).map { async(Dispatchers.IO) { FilePromptHmacKeyProvider(dir.resolve("./key")).secretKey() } }.awaitAll()
        assertTrue(keys.all { it.contentEquals(keyFile.readBytes()) })
        val mode = PosixFilePermissions.fromString("rw-------")
        assertEquals(mode, Files.getPosixFilePermissions(keyFile.toPath()))
        val blocked = dir.resolve("blocked")
        assertTrue(blocked.mkdir())
        val provider = FilePromptHmacKeyProvider(blocked)
        assertThrows(IOException::class.java) { provider.secretKey() }
        assertTrue(blocked.isDirectory)
        assertTrue(blocked.delete())
        val known = ByteArray(32) { 33 }
        blocked.writeBytes(known)
        assertArrayEquals(known, provider.secretKey())
        val broken = dir.resolve("truncated").also { it.writeBytes(byteArrayOf(1)) }
        assertThrows(IOException::class.java) { FilePromptHmacKeyProvider(broken).secretKey() }
        assertArrayEquals(byteArrayOf(1), broken.readBytes())

        val f = dir.resolve("capabilities.json")
        (0 until 12).map { i -> async(Dispatchers.IO) {
            val store = FileRelayCapabilityStore(if (i % 2 == 0) f else dir.resolve("./capabilities.json"), json)
            val id = target(model = "model$i")
            accept(store, id, routing)
            store.flush()
        } }.awaitAll()
        val restored = FileRelayCapabilityStore(f.copyTo(temp.newFolder().resolve("snapshot.json")), json)
        for (i in 0 until 12) assertEquals(setOf(routing), restored.snapshot(target(model = "model$i")).verifiedFields)
        assertEquals(mode, Files.getPosixFilePermissions(f.toPath()))
        assertFalse(dir.listFiles().orEmpty().any { it.name.endsWith(".tmp") })
    }

    @Test fun unscopedLegacyEvidenceAndPotentialSecretsCannotBeAppliedToNewProfiles() = runBlocking {
        val f = temp.newFolder().resolve("old.json")
        val legacy = "unscoped-secret"
        f.writeText("""{"capabilities":[{"endpointUrl":"https://relay.invalid","modelId":"$legacy","verifiedFields":["user"]}]}""")
        assertEquals(RelayChannelCacheSnapshot(), FileRelayCapabilityStore(f, json).snapshot(target()))
        assertFalse(f.readText().contains(legacy))
    }

    @Test fun preSessionHeaderEvidenceStillControlsAutoAfterLoadingFromDisk() = runBlocking {
        val file = temp.newFolder().resolve("caps.json")
        val identity = target()
        val oldIdentity = json.encodeToString(RelayCacheIdentity.serializer(), identity)
        file.writeText("""{"version":2,"capabilities":[{"identity":$oldIdentity,"verifiedFields":["user"],""" +
            """"rejectedFields":["prompt_cache_key","cache_control"]}]}""")
        val caps = FileRelayCapabilityStore(file, json)
        val original = caps.snapshot(identity)
        assertEquals(setOf(stickyUser), original.verifiedFields)
        assertEquals(setOf(routing, control), original.rejectedFields)
        val client = DirectRelayClient(http { wire, body ->
            assertSessionHeaders(wire, context.stickyRoutingKey)
            assertFalse("prompt_cache_key" in body)
            assertTrue("user" in body)
            httpResponse(wire, 200, reply())
        }, json, caps)
        client.completeText(request().copy(cacheContext = context.copy(explicitOptionalFields = null)), key)
        val updated = caps.snapshot(identity)
        assertEquals(setOf(stickyUser, headers), updated.verifiedFields)
        assertEquals(original.rejectedFields, updated.rejectedFields)
    }
}
