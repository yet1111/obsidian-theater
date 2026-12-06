package com.ye.zhijiantheater.data.cardforge

import com.ye.zhijiantheater.data.cardimport.CardImportException
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.UUID

/** All paths live in the app cache. A late startup sweep must preserve this process's sessions and commits. */
internal class CardForgeStaging(rootDir: File) {
    private val root = rootDir.toPath().toAbsolutePath().normalize()
    private val run = root.resolve(processDirectory)

    fun newSession(): File = newRunChild("session-")

    fun newCommit(): File = newRunChild("commit-")

    private fun newRunChild(prefix: String): File {
        Files.createDirectories(root)
        requireDirectory(root)
        Files.createDirectories(run)
        requireDirectory(run)
        return Files.createTempDirectory(run, prefix).toFile()
    }

    fun requireSession(dir: File): Path {
        val path = dir.toPath().toAbsolutePath()
        if (path.parent != run || !path.fileName.toString().startsWith("session-")) invalidPath()
        requireDirectory(root)
        requireDirectory(run)
        requireDirectory(path)
        return path
    }

    fun newImageDirectory(session: File): File = Files.createTempDirectory(requireSession(session), "image-").toFile()

    fun requireAsset(file: File): Path {
        val path = file.toPath().toAbsolutePath()
        if (!path.startsWith(run) || path != path.normalize()) invalidPath()
        val relative = run.relativize(path)
        if (relative.nameCount < 2) invalidPath()
        requireSession(run.resolve(relative.getName(0)).toFile())
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS) || path.toRealPath() != run.toRealPath().resolve(relative)) invalidPath()
        return path
    }

    fun cleanupSession(dir: File?) {
        if (dir == null) return
        val path = dir.toPath().toAbsolutePath()
        if (path.parent == run && path.fileName.toString().startsWith("session-") &&
            Files.isDirectory(root, NOFOLLOW_LINKS) && Files.isDirectory(run, NOFOLLOW_LINKS)) {
            discard(dir)
        }
    }

    fun cleanupStale() {
        if (Files.isDirectory(root, NOFOLLOW_LINKS)) {
            root.toFile().listFiles().orEmpty().filter { it.toPath() != run }.forEach(::discard)
        }
    }

    // Kotlin's File.deleteRecursively follows directory links. Only descend into physical directories.
    fun discard(dir: File) {
        if (Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS)) dir.listFiles().orEmpty().forEach(::discard)
        dir.delete()
    }

    private fun requireDirectory(path: Path) {
        if (!Files.isDirectory(path, NOFOLLOW_LINKS)) invalidPath()
    }

    private fun invalidPath(): Nothing = throw CardImportException("无效的工坊临时目录或图片文件")

    private companion object {
        val processDirectory = "run-" + UUID.randomUUID()
    }
}
