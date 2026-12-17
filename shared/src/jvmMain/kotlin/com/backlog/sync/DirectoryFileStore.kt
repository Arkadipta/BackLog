package com.backlog.sync

import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.APPEND
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.TRUNCATE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

/**
 * A [FileStore] on a folder on disk, with plain file calls: the 6.2 tests'
 * shared folder, and synctest's `device --folder` (6.3), which plays a
 * device syncing through a Syncthing folder. Apps use their platform's own
 * (`FolderFileStore` on the Mac, `DocumentFileStore` on Android).
 */
class DirectoryFileStore(val root: Path) : FileStore {
    private fun resolve(path: String): Path = root.resolve(path)

    override fun list(dir: String): List<FileEntry> {
        val d = resolve(dir)
        if (!d.isDirectory()) return emptyList()
        return Files.list(d).use { s ->
            s.map { FileEntry(it.name, if (it.isDirectory()) 0 else Files.size(it), it.isDirectory()) }.toList()
        }
    }

    override fun read(path: String, offset: Long, maxBytes: Int): ByteArray? {
        val p = resolve(path)
        if (!p.isRegularFile()) return null
        RandomAccessFile(p.toFile(), "r").use { f ->
            val length = f.length()
            if (offset >= length) return ByteArray(0)
            val bytes = ByteArray(minOf(maxBytes.toLong(), length - offset).toInt())
            f.seek(offset)
            f.readFully(bytes)
            return bytes
        }
    }

    override fun append(path: String, bytes: ByteArray) {
        val p = resolve(path)
        Files.createDirectories(p.parent)
        Files.write(p, bytes, CREATE, APPEND, WRITE)
    }

    override fun write(path: String, bytes: ByteArray) {
        val p = resolve(path)
        Files.createDirectories(p.parent)
        Files.write(p, bytes, CREATE, TRUNCATE_EXISTING, WRITE)
    }

    override fun delete(path: String) {
        Files.deleteIfExists(resolve(path))
    }
}
