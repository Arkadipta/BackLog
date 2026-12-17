package com.backlog.sync

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.posix.EEXIST
import platform.posix.EINTR
import platform.posix.ENOENT
import platform.posix.ENOTDIR
import platform.posix.O_APPEND
import platform.posix.O_CREAT
import platform.posix.O_EXCL
import platform.posix.O_RDONLY
import platform.posix.O_WRONLY
import platform.posix.close
import platform.posix.closedir
import platform.posix.errno
import platform.posix.mkdir
import platform.posix.open
import platform.posix.opendir
import platform.posix.pread
import platform.posix.readdir
import platform.posix.rename
import platform.posix.stat
import platform.posix.strerror
import platform.posix.unlink
import kotlin.random.Random

/**
 * The Mac's [FileStore] (6.3): the folder at [rootPath], read and written
 * with POSIX calls. The app holds the folder's security-scoped bookmark open
 * while it syncs, which is what lets the sandbox through.
 *
 * Every call first checks that [rootPath] is still a folder, and fails if it
 * isn't, so a folder that was moved, deleted or unmounted is reported rather
 * than made again. Folders inside it are made as needed. [write] replaces a
 * file in one step (a temporary file, then a rename), so another device never
 * sees half a snapshot under its real name.
 */
@OptIn(ExperimentalForeignApi::class)
class FolderFileStore(val rootPath: String) : FileStore {
    init {
        require(rootPath.startsWith("/")) { "not an absolute path: $rootPath" }
    }

    @Throws(Exception::class)
    override fun list(dir: String): List<FileEntry> {
        checkRoot()
        val path = resolve(dir)
        val handle = opendir(path) ?: run {
            if (errno == ENOENT || errno == ENOTDIR) return emptyList()
            throw failure("list", dir)
        }
        try {
            val out = mutableListOf<FileEntry>()
            while (true) {
                val entry = readdir(handle) ?: break
                val name = entry.pointed.d_name.toKString()
                if (name == "." || name == "..") continue
                // A file that went between readdir and stat isn't listed.
                val info = info("$path/$name") ?: continue
                out += FileEntry(name, if (info.isDirectory) 0 else info.size, info.isDirectory)
            }
            return out
        } finally {
            closedir(handle)
        }
    }

    @Throws(Exception::class)
    override fun read(path: String, offset: Long, maxBytes: Int): ByteArray? {
        require(offset >= 0 && maxBytes >= 0) { "offset $offset, maxBytes $maxBytes" }
        checkRoot()
        val fd = open(resolve(path), O_RDONLY)
        if (fd < 0) {
            if (errno == ENOENT) return null
            throw failure("open", path)
        }
        try {
            if (maxBytes == 0) return ByteArray(0)
            val buffer = ByteArray(maxBytes)
            var got = 0
            buffer.usePinned { pinned ->
                while (got < maxBytes) {
                    val n = pread(fd, pinned.addressOf(got), (maxBytes - got).convert(), offset + got)
                    if (n < 0) {
                        if (errno == EINTR) continue
                        throw failure("read", path)
                    }
                    if (n == 0L) break
                    got += n.toInt()
                }
            }
            return if (got == maxBytes) buffer else buffer.copyOf(got)
        } finally {
            close(fd)
        }
    }

    @Throws(Exception::class)
    override fun append(path: String, bytes: ByteArray) {
        checkRoot()
        makeParents(path)
        val fd = open(resolve(path), O_WRONLY or O_CREAT or O_APPEND, FILE_MODE)
        if (fd < 0) throw failure("open", path)
        try {
            writeAll(fd, bytes, path)
        } finally {
            close(fd)
        }
    }

    @Throws(Exception::class)
    override fun write(path: String, bytes: ByteArray) {
        checkRoot()
        makeParents(path)
        val target = resolve(path)
        // A name no reader takes for a log file (LogName), in the same folder, so the rename is atomic.
        val temp = target.substringBeforeLast('/') + "/." + target.substringAfterLast('/') + "." + Random.nextLong().toULong().toString(16) + ".tmp"
        val fd = open(temp, O_WRONLY or O_CREAT or O_EXCL, FILE_MODE)
        if (fd < 0) throw failure("create", path)
        try {
            writeAll(fd, bytes, path)
        } catch (e: Throwable) {
            close(fd)
            unlink(temp)
            throw e
        }
        close(fd)
        if (rename(temp, target) != 0) {
            val error = failure("replace", path)
            unlink(temp)
            throw error
        }
    }

    @Throws(Exception::class)
    override fun delete(path: String) {
        checkRoot()
        if (unlink(resolve(path)) != 0 && errno != ENOENT) throw failure("delete", path)
    }

    // Helpers -------------------------------------------------------------------

    private class Info(val size: Long, val isDirectory: Boolean)

    private fun info(path: String): Info? = memScoped {
        val st = alloc<stat>()
        if (stat(path, st.ptr) != 0) return null
        Info(st.st_size, (st.st_mode.toInt() and S_IFMT) == S_IFDIR)
    }

    private fun checkRoot() {
        if (info(rootPath)?.isDirectory != true) throw IllegalStateException("$rootPath isn’t there. Choose the folder again in Settings › Sync.")
    }

    /** [relative] under the root. Paths come from the transport, but never let one climb out. */
    private fun resolve(relative: String): String {
        val parts = relative.split('/').filter { it.isNotEmpty() }
        require(parts.none { it == "." || it == ".." }) { "not a path inside the folder: $relative" }
        return if (parts.isEmpty()) rootPath else rootPath.trimEnd('/') + "/" + parts.joinToString("/")
    }

    private fun makeParents(relative: String) {
        val parts = relative.split('/').filter { it.isNotEmpty() }.dropLast(1)
        var path = rootPath.trimEnd('/')
        for (part in parts) {
            require(part != "." && part != "..") { "not a path inside the folder: $relative" }
            path += "/$part"
            if (mkdir(path, DIR_MODE.convert()) != 0 && errno != EEXIST) throw failure("make the folder", path.removePrefix(rootPath.trimEnd('/') + "/"))
        }
    }

    private fun writeAll(fd: Int, bytes: ByteArray, path: String) {
        if (bytes.isEmpty()) return
        var done = 0
        bytes.usePinned { pinned ->
            while (done < bytes.size) {
                val n = platform.posix.write(fd, pinned.addressOf(done), (bytes.size - done).convert())
                if (n < 0) {
                    if (errno == EINTR) continue
                    throw failure("write", path)
                }
                done += n.toInt()
            }
        }
    }

    /** The error just set, for [what] on [path], in words. Read errno first: anything after may change it. */
    private fun failure(what: String, path: String): Exception {
        val code = errno
        val reason = strerror(code)?.toKString() ?: "error $code"
        return IllegalStateException("couldn’t $what $path: $reason")
    }

    private companion object {
        const val S_IFMT = 0xF000
        const val S_IFDIR = 0x4000
        /** rw-r--r--, and rwxr-xr-x for folders: as Finder makes them. */
        const val FILE_MODE = 0x1A4
        const val DIR_MODE = 0x1ED
    }
}
