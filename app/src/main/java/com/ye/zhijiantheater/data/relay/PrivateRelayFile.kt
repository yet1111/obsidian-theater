package com.ye.zhijiantheater.data.relay

import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption

internal object PrivateRelayFile {
    fun read(file: File): ByteArray? = try {
        Files.readAllBytes(file.toPath()).also { restrict(file) }
    } catch (missing: NoSuchFileException) {
        null
    } catch (failure: FileNotFoundException) {
        if (Files.notExists(file.toPath())) null else throw failure
    }

    fun restrict(file: File) {
        if (!file.setReadable(false, false) || !file.setWritable(false, false) || !file.setExecutable(false, false) ||
            !file.setReadable(true, true) || !file.setWritable(true, true)
        ) throw IOException("无法设置诊断文件权限")
    }

    fun replace(file: File, bytes: ByteArray, deleteTemp: (Path) -> Unit = { Files.deleteIfExists(it) }) {
        val target = file.toPath()
        val directory = Files.createDirectories(target.toAbsolutePath().parent)
        val tmp = Files.createTempFile(directory, "." + file.name + ".", ".tmp")
        try {
            restrict(tmp.toFile())
            FileOutputStream(tmp.toFile()).use {
                it.write(bytes)
                it.fd.sync()
            }
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (unsupported: AtomicMoveNotSupportedException) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            try {
                deleteTemp(tmp)
            } catch (cleanupFailure: IOException) {
                // The private temporary file can remain after a filesystem failure.
            }
        }
    }
}
