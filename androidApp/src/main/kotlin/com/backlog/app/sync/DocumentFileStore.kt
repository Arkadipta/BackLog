package com.backlog.app.sync

import android.content.ContentResolver
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.backlog.sync.FileEntry
import com.backlog.sync.FileStore
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

/**
 * Android's [FileStore] (6.3): the folder the user picked with the Storage
 * Access Framework, at [treeUri], with a persisted grant.
 *
 * It works through `DocumentsContract`, which `DocumentFile` wraps. Listing a
 * folder is then one query that brings every child's name, size and type;
 * `DocumentFile.listFiles` costs a query per child for those. Document ids
 * are remembered by path, as hints: a stale one is looked up again.
 *
 * A folder that's gone or a grant that was taken back makes every call fail,
 * and the transport reports it as a sync error. Nothing is made outside the
 * picked folder, so a lost folder isn't made again.
 */
class DocumentFileStore(private val resolver: ContentResolver, val treeUri: Uri) : FileStore {
    private val rootId: String = DocumentsContract.getTreeDocumentId(treeUri)
    private val ids = ConcurrentHashMap<String, String>()

    private class Child(val id: String, val name: String, val size: Long, val isDirectory: Boolean)

    override fun list(dir: String): List<FileEntry> {
        val path = normalize(dir)
        val children = childrenAt(path) ?: return emptyList()
        return children.map { child ->
            ids[join(path, child.name)] = child.id
            FileEntry(child.name, if (child.isDirectory) 0 else child.size, child.isDirectory)
        }
    }

    override fun read(path: String, offset: Long, maxBytes: Int): ByteArray? {
        require(offset >= 0 && maxBytes >= 0) { "offset $offset, maxBytes $maxBytes" }
        val p = normalize(path)
        return withDocument(p) { uri ->
            resolver.openFileDescriptor(uri, "r")!!.use { fd ->
                FileInputStream(fd.fileDescriptor).channel.use { channel ->
                    val buffer = ByteBuffer.allocate(maxBytes)
                    var at = offset
                    while (buffer.hasRemaining()) {
                        val n = channel.read(buffer, at)
                        if (n <= 0) break
                        at += n
                    }
                    buffer.array().copyOf(buffer.position())
                }
            }
        }
    }

    override fun append(path: String, bytes: ByteArray) {
        val p = normalize(path)
        val done = withDocument(p) { uri -> appendTo(uri, bytes) }
        if (done == null) appendTo(create(p), bytes)
    }

    override fun write(path: String, bytes: ByteArray) {
        val p = normalize(path)
        val done = withDocument(p) { uri -> writeTo(uri, bytes, "wt") }
        if (done == null) writeTo(create(p), bytes, "w")
    }

    override fun delete(path: String) {
        val p = normalize(path)
        withDocument(p) { uri ->
            try {
                DocumentsContract.deleteDocument(resolver, uri)
            } catch (_: FileNotFoundException) {
                // Already gone.
            }
        }
        ids.remove(p)
    }

    // Watching ------------------------------------------------------------------

    /**
     * Calls [onChange] on the main thread when a file changes in `backlog-sync`
     * or in a folder of it other than [ownFolder], while the result stays
     * open. The documents provider tells of changes only to a folder whose
     * listing is open, so each is kept open, and they're opened again after
     * a change, which may have added a device's folder.
     *
     * Best effort: Android's own storage provider tells, others may not. The
     * app's 30-second poll while it's open covers the rest (D38).
     */
    fun watch(root: String, ownFolder: String, onChange: () -> Unit): AutoCloseable {
        val main = Handler(Looper.getMainLooper())
        val watch = object : AutoCloseable {
            private var cursors = emptyList<Cursor>()
            private var closed = false
            private val observer = object : ContentObserver(main) {
                override fun onChange(selfChange: Boolean) {
                    if (closed) return
                    reopen()
                    onChange()
                }
            }

            fun reopen() {
                close(cursors)
                cursors = try {
                    val folders = listOf(root) + list(root).filter { it.isDirectory && it.name != ownFolder }.map { join(root, it.name) }
                    folders.mapNotNull { folder ->
                        val id = find(folder) ?: return@mapNotNull null
                        resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, id), arrayOf(Document.COLUMN_DOCUMENT_ID), null, null, null)
                            ?.also { it.registerContentObserver(observer) }
                    }
                } catch (_: Exception) {
                    // The folder can't be read now; the next sync says why.
                    emptyList()
                }
            }

            private fun close(list: List<Cursor>) {
                for (c in list) {
                    runCatching { c.unregisterContentObserver(observer) }
                    c.close()
                }
            }

            override fun close() {
                closed = true
                close(cursors)
                cursors = emptyList()
            }
        }
        watch.reopen()
        return watch
    }

    // Helpers -------------------------------------------------------------------

    /** Runs [block] on the document at [path]; null when there's none. A stale id is looked up once more. */
    private fun <T> withDocument(path: String, block: (Uri) -> T): T? {
        val id = find(path) ?: return null
        return try {
            block(documentUri(id))
        } catch (_: FileNotFoundException) {
            ids.clear()
            val fresh = find(path) ?: return null
            try {
                block(documentUri(fresh))
            } catch (_: FileNotFoundException) {
                null
            }
        }
    }

    /** The children of the folder at [path]; null when there's no such folder. */
    private fun childrenAt(path: String): List<Child>? {
        val id = find(path) ?: return null
        children(id)?.let { return it }
        // A stale id: the folder went, or was made again under another id.
        ids.clear()
        val fresh = find(path) ?: return null
        return children(fresh)
    }

    private fun appendTo(uri: Uri, bytes: ByteArray) {
        if (bytes.isEmpty()) return
        val fd = try {
            resolver.openFileDescriptor(uri, "wa")
        } catch (_: IllegalArgumentException) {
            null
        }
        if (fd != null) {
            fd.use { FileOutputStream(it.fileDescriptor).use { out -> out.write(bytes) } }
            return
        }
        // A provider without append: write at the end.
        resolver.openFileDescriptor(uri, "rw")!!.use { rw ->
            FileOutputStream(rw.fileDescriptor).channel.use { channel ->
                channel.position(channel.size())
                val buffer = ByteBuffer.wrap(bytes)
                while (buffer.hasRemaining()) channel.write(buffer)
            }
        }
    }

    private fun writeTo(uri: Uri, bytes: ByteArray, mode: String) {
        resolver.openFileDescriptor(uri, mode)!!.use { FileOutputStream(it.fileDescriptor).use { out -> out.write(bytes) } }
    }

    /**
     * The document id at [path] (relative, `/`-separated), or null when it
     * doesn't exist. Fails when the picked folder itself can't be read.
     */
    private fun find(path: String): String? {
        if (path.isEmpty()) return rootId
        ids[path]?.let { return it }
        val parentPath = parentOf(path)
        val parent = find(parentPath) ?: return null
        val name = path.substringAfterLast('/')
        val children = children(parent) ?: run {
            if (parentPath.isEmpty()) throw unreadable()
            // The parent's id was stale.
            ids.clear()
            val fresh = find(parentPath) ?: return null
            children(fresh) ?: return null
        }
        val child = children.firstOrNull { it.name == name } ?: return null
        ids[path] = child.id
        return child.id
    }

    /** Makes the file at [path], and its folders, and returns its URI. */
    private fun create(path: String): Uri {
        val parentPath = parentOf(path)
        val parentId = find(parentPath) ?: documentIdOf(makeFolder(parentPath))
        val name = path.substringAfterLast('/')
        // octet-stream keeps the name as given: no extension is added for a type.
        val uri = DocumentsContract.createDocument(resolver, documentUri(parentId), OCTET_STREAM, name)
            ?: throw IllegalStateException("couldn’t make $path")
        ids[path] = DocumentsContract.getDocumentId(uri)
        return uri
    }

    private fun makeFolder(path: String): Uri {
        find(path)?.let { return documentUri(it) }
        val parentId = find(parentOf(path)) ?: documentIdOf(makeFolder(parentOf(path)))
        val uri = DocumentsContract.createDocument(resolver, documentUri(parentId), Document.MIME_TYPE_DIR, path.substringAfterLast('/'))
            ?: throw IllegalStateException("couldn’t make the folder $path")
        ids[path] = DocumentsContract.getDocumentId(uri)
        return uri
    }

    private fun documentIdOf(uri: Uri) = DocumentsContract.getDocumentId(uri)

    /** The folder's children; null when it doesn't exist (the provider answers a query on a missing one with nothing). */
    private fun children(parentId: String): List<Child>? {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
        val cursor = try {
            resolver.query(uri, PROJECTION, null, null, null)
        } catch (_: FileNotFoundException) {
            null
        } ?: return if (parentId == rootId) throw unreadable() else null
        return cursor.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    add(Child(c.getString(0), name, if (c.isNull(2)) 0 else c.getLong(2), c.getString(3) == Document.MIME_TYPE_DIR))
                }
            }
        }
    }

    private fun unreadable() = IllegalStateException("the folder can’t be read. Choose it again in Settings › Sync.")

    private fun documentUri(id: String) = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)

    private companion object {
        const val OCTET_STREAM = "application/octet-stream"
        val PROJECTION = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE, Document.COLUMN_MIME_TYPE)

        fun normalize(path: String): String {
            val parts = path.split('/').filter { it.isNotEmpty() }
            require(parts.none { it == "." || it == ".." }) { "not a path inside the folder: $path" }
            return parts.joinToString("/")
        }

        fun parentOf(path: String) = path.substringBeforeLast('/', "")

        fun join(dir: String, name: String) = if (dir.isEmpty()) name else "$dir/$name"
    }
}
