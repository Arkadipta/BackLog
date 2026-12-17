package com.backlog.app

import com.backlog.sync.FileEntry
import com.backlog.sync.FileStore
import java.io.File
import java.io.RandomAccessFile

/** A [FileStore] on a plain folder, standing in for the Syncthing folder in tests (6.3). */
class DirectoryStore(val root: File) : FileStore {
    private fun file(path: String) = File(root, path)

    override fun list(dir: String): List<FileEntry> =
        file(dir).listFiles().orEmpty().map { FileEntry(it.name, if (it.isDirectory) 0 else it.length(), it.isDirectory) }

    override fun read(path: String, offset: Long, maxBytes: Int): ByteArray? {
        val f = file(path)
        if (!f.isFile) return null
        RandomAccessFile(f, "r").use { r ->
            if (offset >= r.length()) return ByteArray(0)
            val bytes = ByteArray(minOf(maxBytes.toLong(), r.length() - offset).toInt())
            r.seek(offset)
            r.readFully(bytes)
            return bytes
        }
    }

    override fun append(path: String, bytes: ByteArray) {
        file(path).apply { parentFile!!.mkdirs() }.appendBytes(bytes)
    }

    override fun write(path: String, bytes: ByteArray) {
        file(path).apply { parentFile!!.mkdirs() }.writeBytes(bytes)
    }

    override fun delete(path: String) {
        file(path).delete()
    }
}
