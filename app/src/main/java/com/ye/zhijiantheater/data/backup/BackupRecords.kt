package com.ye.zhijiantheater.data.backup

import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal const val CHUNK_BYTES = 256 * 1024
private const val TAG_BYTES = 16
private val magic = "ZJVAULT\u0001".toByteArray(Charsets.US_ASCII)

internal class BackupHeader private constructor(val bytes: ByteArray, val profile: BackupKdfProfile) {
    val salt get() = bytes.copyOfRange(12, 28)
    val bundleId get() = bytes.copyOfRange(28, 44).hex()
    fun nonce(seq: Int): ByteArray = ByteBuffer.allocate(12).put(bytes, 44, 8).putInt(seq).array()

    companion object {
        private val random = SecureRandom()

        fun create(profile: BackupKdfProfile): BackupHeader {
            val bytes = ByteArray(52).also(random::nextBytes)
            ByteBuffer.wrap(bytes).put(magic).putShort(1).put(profile.id.toByte()).put(0)
            return BackupHeader(bytes, profile)
        }

        fun read(input: DataInputStream): BackupHeader {
            val bytes = ByteArray(52).also(input::readFully)
            val buffer = ByteBuffer.wrap(bytes)
            require(ByteArray(8).also { buffer.get(it) }.contentEquals(magic))
            require(buffer.short.toInt() == 1)
            val id = buffer.get().toInt()
            val profile = requireNotNull(BackupKdfProfile.entries.find { it.id == id }) { "未知 KDF 档位" }
            require(buffer.get().toInt() == 0)
            return BackupHeader(bytes, profile)
        }
    }
}

internal enum class RecordType(val id: Int) {
    MANIFEST(1), PAYLOAD_CHUNK(2), BLOB_META(3), BLOB_CHUNK(4), END_OF_ARCHIVE(5),
}

internal class BackupRecords(private val header: BackupHeader, key: ByteArray) {
    private val keySpec = SecretKeySpec(key, "AES")
    var sequence = 0
        private set

    private fun cipher(mode: Int, type: RecordType, length: Int): Cipher {
        require(sequence < Int.MAX_VALUE && length in TAG_BYTES..(CHUNK_BYTES + TAG_BYTES))
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, keySpec, GCMParameterSpec(128, header.nonce(sequence)))
            updateAAD(header.bytes)
            updateAAD(ByteBuffer.allocate(9).putInt(sequence).put(type.id.toByte()).putInt(length).array())
        }
    }

    fun write(output: DataOutputStream, type: RecordType, bytes: ByteArray, size: Int = bytes.size) {
        require(size in 0..CHUNK_BYTES)
        val length = size + TAG_BYTES
        val encrypted = cipher(Cipher.ENCRYPT_MODE, type, length).doFinal(bytes, 0, size)
        output.writeInt(sequence)
        output.writeByte(type.id)
        output.writeInt(length)
        output.write(encrypted)
        sequence++
    }

    fun read(input: DataInputStream, type: RecordType): ByteArray {
        require(input.readInt() == sequence && input.readUnsignedByte() == type.id) { "记录顺序不符" }
        val length = input.readInt()
        val decrypt = cipher(Cipher.DECRYPT_MODE, type, length)
        val clear = decrypt.doFinal(ByteArray(length).also(input::readFully))
        sequence++
        return clear
    }

    fun end(output: DataOutputStream) =
        write(output, RecordType.END_OF_ARCHIVE, ByteBuffer.allocate(4).putInt(sequence + 1).array())

    fun verifyEnd(input: DataInputStream) {
        val end = read(input, RecordType.END_OF_ARCHIVE)
        require(end.size == 4 && ByteBuffer.wrap(end).int == sequence && input.read() == -1) { "归档结尾无效" }
    }
}

internal suspend fun <T> BackupHeader.withKey(password: ByteArray, kdf: BackupKdf, block: suspend (BackupRecords) -> T): T {
    val key = ByteArray(32)
    return try {
        require(password.isNotEmpty())
        kdf.derive(profile, salt, password, key)
        block(BackupRecords(this, key))
    } finally {
        key.fill(0)
        password.fill(0)
    }
}
