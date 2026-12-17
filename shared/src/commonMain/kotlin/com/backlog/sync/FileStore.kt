package com.backlog.sync

/**
 * A folder that Syncthing keeps in step between devices (6.2, D28), as
 * [SyncthingTransport] sees it. Each platform implements it over the folder
 * the user picked (6.3): a security-scoped bookmark on the Mac, the Storage
 * Access Framework on Android.
 *
 * Paths are relative to the picked folder and separated by `/`, such as
 * `backlog-sync/<device id>/2026-12-18-1.ndjson`. Calls block, so the
 * transport makes them off the main thread. Any failure throws; the
 * transport reports it as a sync error and the next cycle tries again.
 *
 * Syncthing may deliver another device's file while that device is still
 * writing it, so a file can end partway through a line. The transport copes
 * with that: an implementation needn't.
 */
interface FileStore {
    /** The files and folders directly inside [dir]; empty when [dir] doesn't exist. */
    @Throws(Exception::class)
    fun list(dir: String): List<FileEntry>

    /**
     * Up to [maxBytes] bytes of the file at [path], starting at byte
     * [offset]: fewer at the end of the file, none past it. Null when the
     * file doesn't exist.
     */
    @Throws(Exception::class)
    fun read(path: String, offset: Long, maxBytes: Int): ByteArray?

    /** Adds [bytes] at the end of the file at [path], creating it, and its folders, when missing. */
    @Throws(Exception::class)
    fun append(path: String, bytes: ByteArray)

    /** Replaces the file at [path] with [bytes], creating it, and its folders, when missing. */
    @Throws(Exception::class)
    fun write(path: String, bytes: ByteArray)

    /** Deletes the file at [path]. Nothing happens when it doesn't exist. */
    @Throws(Exception::class)
    fun delete(path: String)
}

/** One entry of [FileStore.list]. [size] is in bytes, and 0 for a folder. */
data class FileEntry(val name: String, val size: Long, val isDirectory: Boolean)
