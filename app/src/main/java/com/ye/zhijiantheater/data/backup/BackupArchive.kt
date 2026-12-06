@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.ye.zhijiantheater.data.backup

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream

internal data class StagedBackup(val summary: BackupInspectSummary, val payload: BackupPayload, val blobs: List<BackupBlob>)

internal class BackupArchive(private val kdf: BackupKdf, private val usableSpaceBytes: (File) -> Long) {
    suspend fun write(
        output: OutputStream, dir: File, password: ByteArray, profile: BackupKdfProfile,
        payload: BackupPayload, resolve: (String) -> File,
    ): BackupInspectSummary {
        val header = BackupHeader.create(profile)
        val payloadFile = dir.resolve("payload")
        val digest = MessageDigest.getInstance("SHA-256")
        val limit = minOf(MAX_PAYLOAD_BYTES, usableSpaceBytes(dir))
        payloadFile.outputStream().buffered().use {
            Json.encodeToStream(payload, LimitedOutput(DigestOutputStream(it, digest), limit))
        }
        val portraits = payload.personas.map { it.avatarSha256 }.filter(String::isNotEmpty).distinct()
            .map { BackupBlob(it, resolve(it).length(), "image/jpeg") }
        val assets = payload.books.flatMap { it.assets }.map { BackupBlob(it.sha256, it.sizeBytes, it.mime) }
        val blobs = (portraits + assets).distinctBy { it.sha256 }
        val version = payload.requiredFormatVersion()
        val manifest = BackupManifest(header.bundleId, version, System.currentTimeMillis(), payload.books.size, blobs.size,
            digest.digest().hex(), payloadFile.length(), blobs)
        val summary = manifest.summary(header)
        payload.validate(manifest)
        val stream = DataOutputStream(output)
        header.withKey(password, kdf) { records ->
            stream.write(header.bytes)
            records.write(stream, RecordType.MANIFEST, Json.encodeToString(manifest).toByteArray())
            writeFile(payloadFile, records, stream, RecordType.PAYLOAD_CHUNK, manifest.payloadBytes, manifest.payloadSha256)
            for (blob in blobs) {
                records.write(stream, RecordType.BLOB_META, Json.encodeToString(blob).toByteArray())
                writeFile(resolve(blob.sha256), records, stream, RecordType.BLOB_CHUNK, blob.sizeBytes, blob.sha256)
            }
            records.end(stream)
            stream.flush()
        }
        return summary
    }

    suspend fun stage(input: InputStream, dir: File, password: ByteArray, materializeBlobs: Boolean): StagedBackup {
        val stream = DataInputStream(input.buffered())
        val header = BackupHeader.read(stream)
        return header.withKey(password, kdf) { records ->
            val manifest = Json.decodeFromString<BackupManifest>(records.read(stream, RecordType.MANIFEST).decodeToString())
            val summary = manifest.summary(header)
            val required = summary.payloadBytes + if (materializeBlobs) summary.blobBytes else 0L
            check(usableSpaceBytes(dir) >= required) { "暂存空间不足" }
            val payloadFile = dir.resolve("payload")
            readFile(payloadFile, records, stream, RecordType.PAYLOAD_CHUNK, manifest.payloadBytes, manifest.payloadSha256)
            for (blob in manifest.blobs) {
                val meta = Json.decodeFromString<BackupBlob>(records.read(stream, RecordType.BLOB_META).decodeToString())
                require(meta == blob)
                val file = if (materializeBlobs) dir.resolve(blob.sha256) else null
                readFile(file, records, stream, RecordType.BLOB_CHUNK, blob.sizeBytes, blob.sha256)
            }
            records.verifyEnd(stream)
            checkJsonBudget(payloadFile)
            val payload = payloadFile.inputStream().buffered().use { Json.decodeFromStream<BackupPayload>(it) }
            payload.validate(manifest)
            StagedBackup(summary, payload, manifest.blobs)
        }
    }

    private suspend fun writeFile(
        file: File, records: BackupRecords, stream: DataOutputStream, type: RecordType, bytes: Long, hash: String,
    ) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(CHUNK_BYTES)
        var remaining = bytes
        DataInputStream(file.inputStream().buffered()).use { input ->
            while (remaining > 0) {
                currentCoroutineContext().ensureActive()
                val count = minOf(remaining, CHUNK_BYTES.toLong()).toInt()
                input.readFully(buffer, 0, count)
                digest.update(buffer, 0, count)
                records.write(stream, type, buffer, count)
                remaining -= count
            }
            require(input.read() == -1 && digest.digest().hex() == hash) { "备份源文件已变化" }
        }
    }

    private suspend fun readFile(
        file: File?, records: BackupRecords, stream: DataInputStream, type: RecordType, bytes: Long, hash: String,
    ) {
        val digest = MessageDigest.getInstance("SHA-256")
        var remaining = bytes
        file?.outputStream()?.buffered().use { output ->
            while (remaining > 0) {
                currentCoroutineContext().ensureActive()
                val chunk = records.read(stream, type)
                require(chunk.size.toLong() == minOf(CHUNK_BYTES.toLong(), remaining))
                digest.update(chunk)
                output?.write(chunk)
                remaining -= chunk.size
            }
        }
        require(digest.digest().hex() == hash) { "内容摘要不匹配" }
    }
}

// Bound deeply nested or object-heavy input before the serializer allocates a row graph.
private fun checkJsonBudget(file: File) {
    var depth = 0
    var containers = 0
    var quoted = false
    var escaped = false
    file.inputStream().buffered().use { input ->
        while (true) {
            when (val ch = input.read()) {
                -1 -> break
                else -> if (quoted) {
                    if (escaped) escaped = false
                    else if (ch == '\\'.code) escaped = true
                    else if (ch == '"'.code) quoted = false
                } else when (ch) {
                    '"'.code -> quoted = true
                    '{'.code, '['.code -> {
                        require(++depth <= 16 && ++containers <= MAX_ROWS * 3 + MAX_BOOKS * 10)
                    }
                    '}'.code, ']'.code -> require(--depth >= 0)
                }
            }
        }
    }
    require(depth == 0 && !quoted)
}

private class LimitedOutput(private val delegate: OutputStream, private var remaining: Long) : OutputStream() {
    override fun write(value: Int) {
        require(remaining > 0)
        delegate.write(value)
        remaining--
    }

    override fun write(buffer: ByteArray, offset: Int, length: Int) {
        require(length <= remaining)
        delegate.write(buffer, offset, length)
        remaining -= length
    }
}
