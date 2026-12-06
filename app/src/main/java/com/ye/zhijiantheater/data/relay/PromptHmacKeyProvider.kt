package com.ye.zhijiantheater.data.relay

import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

interface PromptHmacKeyProvider {
    fun secretKey(): ByteArray
}

class InMemoryPromptHmacKeyProvider(seedKey: ByteArray = generateRandomKey()) : PromptHmacKeyProvider {
    private val key = seedKey.copyOf()
    override fun secretKey(): ByteArray = key.copyOf()

    companion object {
        fun generateRandomKey(): ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }
    }
}

class FilePromptHmacKeyProvider(keyFile: File) : PromptHmacKeyProvider {
    private val file = keyFile.canonicalFile

    override fun secretKey(): ByteArray = keys.computeIfAbsent(file) {
        val existing = PrivateRelayFile.read(it)
        if (existing == null) {
            InMemoryPromptHmacKeyProvider.generateRandomKey().also { fresh -> PrivateRelayFile.replace(it, fresh) }
        } else {
            if (existing.size != 32) throw IOException("诊断指纹密钥损坏")
            existing
        }
    }.copyOf()

    private companion object {
        val keys = ConcurrentHashMap<File, ByteArray>()
    }
}
