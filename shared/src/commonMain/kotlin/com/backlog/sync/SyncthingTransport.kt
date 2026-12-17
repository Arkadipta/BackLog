package com.backlog.sync

import com.backlog.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.CoroutineContext

/**
 * Sync through a folder that Syncthing shares between devices (spec, Sync ›
 * Phase 2; D28). There's no server: every device writes only its own files,
 * and reads everyone else's.
 *
 * **Files.** A device writes into `backlog-sync/<its device id>/`, so
 * Syncthing never sees two devices write one file and makes no conflict
 * copies. A file is `<date>-<n>.ndjson`: the device's UTC date when it began
 * the file, and a number that goes up by one with each file begun that day.
 * Files sort by (date, n). Each line is one change as JSON, with the Worker's
 * names (`tbl`, `row_id`, `field`, `value`, `hlc`, `base_hlc`; worker/API.md),
 * and `value` sealed by the engine's codec (D18), so the folder never holds
 * plaintext. Files are only appended to. A new one begins on a new date, past
 * [maxFileBytes], and after a file that doesn't end in a whole line (an
 * append cut short), so no line is ever garbled.
 *
 * **Snapshots.** Once a week ([snapshotDue]) the device writes its whole state
 * as `<date>-<n>.snapshot.ndjson`, which ends with a line
 * `{"snapshot_end":<changes>}`, then deletes all its older files: the
 * snapshot holds everything they did. A snapshot is never appended to.
 *
 * **Reading.** The pull cursor keeps, for every other device:
 * - `base`: the newest of its snapshots read to the end. Its files up to there
 *   are covered and ignored.
 * - `files`: how many bytes of each later file have been read. Only whole
 *   lines are read (D28), because Syncthing can deliver a file while it's
 *   being written; the rest waits for its newline.
 * - `snapshot`, `snapshot_offset`: a newer snapshot read partway, when a page
 *   filled up in it.
 *
 * Every file after `base` keeps its own offset, so a file that arrives late,
 * or grows after a later one arrived, is still read in full. A newer snapshot
 * is read only once its last line is there, and then replaces `base`. Until
 * then its device's files are read as before, even while the deletions that
 * followed it arrive first. Applying a change twice is harmless, so overlaps
 * between files and snapshots cost nothing but time.
 *
 * Pushing never fails for a stamp ([PushResult.ACCEPTED] always) and there's
 * no server clock, so D17's skew check doesn't apply. Purging (D27) isn't
 * supported: a tombstone stays in the snapshots.
 *
 * @param files the shared folder.
 * @param deviceId this device's id: the folder it writes.
 * @param io where the blocking [files] calls run.
 * @param pageSize the most changes one pull returns.
 */
internal class SyncthingTransport(
    private val files: FileStore,
    private val deviceId: String,
    private val clock: Clock,
    private val io: CoroutineContext,
    private val pageSize: Int = MAX_BATCH,
    private val maxFileBytes: Long = MAX_FILE_BYTES,
    private val snapshotEveryDays: Int = SNAPSHOT_DAYS,
) : SyncTransport {
    init {
        require(Hlc.isValidDeviceId(deviceId)) { "not a device id: $deviceId" }
        require(pageSize in 1..MAX_BATCH) { "pageSize must be 1..$MAX_BATCH: $pageSize" }
    }

    override val id: String = ID
    override val maxPushBatch: Int = MAX_BATCH

    /** No server clock to be ahead of: nothing is refused for skew. */
    override val maxClockAheadMillis: Long = Long.MAX_VALUE

    // Push ----------------------------------------------------------------------

    override suspend fun push(batch: List<Change>): PushResponse {
        require(batch.size <= MAX_BATCH) { "at most $MAX_BATCH changes per push: ${batch.size}" }
        if (batch.isEmpty()) return PushResponse(emptyList(), serverTime = null)
        val bytes = lines(batch)
        folder {
            val own = logFiles(deviceId)
            val last = own.lastOrNull()
            val target = if (last != null && appendable(last)) last.name else nextName(own, snapshot = false)
            files.append(path(deviceId, target), bytes)
        }
        return PushResponse(List(batch.size) { PushResult.ACCEPTED }, serverTime = null)
    }

    /** Whether the next push may go on the end of [file]: today's, not full, and ending in a whole line. */
    private fun appendable(file: LogFile): Boolean {
        if (file.name.snapshot || file.name.date < today() || file.size >= maxFileBytes) return false
        if (file.size == 0L) return true
        val last = files.read(path(deviceId, file.name), file.size - 1, 1) ?: return false
        return last.size == 1 && last[0] == NEWLINE
    }

    /** The name after every one of [own]'s, dated today, or later if the clock went back. */
    private fun nextName(own: List<LogFile>, snapshot: Boolean): LogName {
        val last = own.lastOrNull()?.name
        val today = today()
        return if (last == null || last.date < today) LogName(today, 1, snapshot) else LogName(last.date, last.n + 1, snapshot)
    }

    // Snapshots -------------------------------------------------------------------

    /**
     * True once this device's oldest file is [snapshotEveryDays] days old and
     * it has written changes since its last snapshot.
     */
    override suspend fun snapshotDue(): Boolean = folder {
        val own = logFiles(deviceId)
        val oldest = own.firstOrNull()
        oldest != null &&
            own.any { !it.name.snapshot } &&
            epochDay(today()) - epochDay(oldest.name.date) >= snapshotEveryDays
    }

    /**
     * Writes [changes], this device's whole state with values encoded, as a
     * snapshot after its other files, then deletes those files.
     */
    override suspend fun writeSnapshot(changes: List<Change>) {
        val bytes = lines(changes) + "{\"$SNAPSHOT_END\":${changes.size}}\n".encodeToByteArray()
        folder {
            val own = logFiles(deviceId)
            files.write(path(deviceId, nextName(own, snapshot = true)), bytes)
            for (f in own) files.delete(path(deviceId, f.name))
        }
    }

    // Pull ------------------------------------------------------------------------

    override suspend fun pull(cursor: String?): PullPage = folder {
        val before = PullCursor.decode(cursor)
        val peers = files.list(ROOT)
            .filter { it.isDirectory && it.name != deviceId && Hlc.isValidDeviceId(it.name) }
            .map { it.name }
            .sorted()
        val page = Page(pageSize)
        // A device whose folder went is dropped; if it comes back, it's read from the start.
        val after = linkedMapOf<String, PeerCursor>()
        for (peer in peers) {
            val at = before.peers[peer] ?: PeerCursor()
            after[peer] = if (page.full) at else readPeer(peer, at, page)
        }
        PullPage(page.changes, PullCursor(peers = after).encode(), more = page.full, serverTime = null)
    }

    /** Reads [peer]'s new lines into [page], from [start], and returns where it got to. */
    private fun readPeer(peer: String, start: PeerCursor, page: Page): PeerCursor {
        val all = logFiles(peer)
        // Nothing yet, or a snapshot's deletions arrived before the snapshot: wait.
        if (all.isEmpty()) return start
        var base = start.base?.let(LogName::parse)
        var at = start
        if (base != null && all.last().name < base) {
            // Its files began again from below what was read (its folder was
            // lost): read them all.
            base = null
            at = PeerCursor()
        }

        // A newer snapshot, once whole, covers every file before it.
        val newest = all.lastOrNull { it.name.snapshot && (base == null || it.name > base) }
        if (newest != null && snapshotIsWhole(peer, newest)) {
            val from = if (at.snapshot == newest.name.text) at.snapshotOffset else 0L
            val read = readLines(path(peer, newest.name), from, page, snapshot = true)
            when {
                read.missing -> at = at.copy(snapshot = null, snapshotOffset = 0) // a newer one replaced it
                read.ended -> {
                    base = newest.name
                    at = PeerCursor(base = newest.name.text, files = at.files.filterKeys { k -> LogName.parse(k).let { it != null && it > newest.name } })
                }
                else -> {
                    at = at.copy(snapshot = newest.name.text, snapshotOffset = read.offset)
                    if (page.full) return at
                }
            }
        }

        // Every change file after the base, each from where it was left.
        val offsets = linkedMapOf<String, Long>()
        for (f in all) {
            if (f.name.snapshot || (base != null && f.name <= base)) continue
            val key = f.name.text
            val done = at.files[key] ?: 0L
            // Smaller than what was read: not the file that was read.
            val from = if (done > f.size) 0L else done
            if (page.full || from == f.size) {
                offsets[key] = from
                continue
            }
            val read = readLines(path(peer, f.name), from, page, snapshot = false)
            if (!read.missing) offsets[key] = read.offset
        }
        return at.copy(files = offsets)
    }

    /** Whether [file], a snapshot, has its last line: it's written whole, or not yet. */
    private fun snapshotIsWhole(peer: String, file: LogFile): Boolean {
        val n = minOf(file.size, TRAILER_PROBE_BYTES.toLong()).toInt()
        if (n < 2) return false
        val tail = files.read(path(peer, file.name), file.size - n, n) ?: return false
        if (tail.size != n || tail[n - 1] != NEWLINE) return false
        val last = tail.decodeToString(0, n - 1).substringAfterLast('\n')
        return TRAILER.matches(last)
    }

    private class Read(val offset: Long, val ended: Boolean = false, val missing: Boolean = false)

    /**
     * Reads whole lines of the file at [path] from byte [from] into [page]
     * until the page is full or only an unfinished line is left. [Read.ended]
     * when a snapshot's last line was read; [Read.missing] when the file
     * isn't there.
     */
    private fun readLines(path: String, from: Long, page: Page, snapshot: Boolean): Read {
        var offset = from
        var chunk = CHUNK_BYTES
        while (true) {
            val bytes = files.read(path, offset, chunk) ?: return Read(offset, missing = true)
            var start = 0
            for (i in bytes.indices) {
                if (bytes[i] != NEWLINE) continue
                when (val line = parse(bytes, start, i, path)) {
                    Line.End -> {
                        if (!snapshot) throw SyncFailure.Protocol("$path has a snapshot's last line but isn't a snapshot")
                        return Read(offset + i + 1, ended = true)
                    }
                    is Line.Item -> {
                        if (page.full) return Read(offset + start)
                        page.changes += line.change
                    }
                }
                start = i + 1
            }
            if (start == 0) {
                // Not one whole line in what was read.
                if (bytes.size < chunk) return Read(offset)
                if (chunk >= MAX_LINE_BYTES) throw SyncFailure.Protocol("$path has a line over $MAX_LINE_BYTES bytes")
                chunk *= 2
                continue
            }
            offset += start
            // The end of the file, perhaps with an unfinished line after it.
            if (bytes.size < chunk) return Read(offset)
        }
    }

    private sealed interface Line {
        data class Item(val change: Change) : Line

        data object End : Line
    }

    /** The line in [bytes] from [start] to [end], exclusive. Messages never quote it: it holds a sealed value. */
    private fun parse(bytes: ByteArray, start: Int, end: Int, path: String): Line {
        val text = try {
            bytes.decodeToString(start, end, throwOnInvalidSequence = true)
        } catch (e: CharacterCodingException) {
            throw SyncFailure.Protocol("$path has a line that isn't UTF-8")
        }
        val obj = try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (e: SerializationException) {
            null
        } ?: throw SyncFailure.Protocol("$path has a line that isn't a JSON object")
        if (SNAPSHOT_END in obj) return Line.End
        val wire = try {
            json.decodeFromJsonElement(WireChange.serializer(), obj)
        } catch (e: SerializationException) {
            throw SyncFailure.Protocol("$path has a line that isn't a change")
        } catch (e: IllegalArgumentException) {
            throw SyncFailure.Protocol("$path has a line that isn't a change")
        }
        val hlc = Hlc.decodeOrNull(wire.hlc) ?: throw SyncFailure.Protocol("$path has a change with a bad hlc")
        val base = wire.baseHlc?.let { Hlc.decodeOrNull(it) ?: throw SyncFailure.Protocol("$path has a change with a bad base_hlc") }
        return Line.Item(Change(wire.tbl, wire.rowId, wire.field, wire.value, hlc, base))
    }

    // Helpers ---------------------------------------------------------------------

    private class Page(val limit: Int) {
        val changes = mutableListOf<Change>()
        val full: Boolean get() = changes.size >= limit
    }

    private data class LogFile(val name: LogName, val size: Long)

    /** [device]'s files, oldest first. Anything else in its folder, such as Syncthing's temporary files, is left alone. */
    private fun logFiles(device: String): List<LogFile> =
        files.list("$ROOT/$device")
            .filter { !it.isDirectory }
            .mapNotNull { e -> LogName.parse(e.name)?.let { LogFile(it, e.size) } }
            .sortedBy { it.name }

    private fun path(device: String, name: LogName) = "$ROOT/$device/${name.text}"

    private fun lines(changes: List<Change>): ByteArray = buildString {
        for (c in changes) {
            append(json.encodeToString(WireChange.serializer(), WireChange(c.tbl, c.rowId, c.field, c.value, c.hlc.encode(), c.baseHlc?.encode())))
            append('\n')
        }
    }.encodeToByteArray()

    /** Today's UTC date, `YYYY-MM-DD`. */
    private fun today(): String = LocalDate.fromEpochDays(clock.nowMillis().floorDiv(DAY_MS).toInt()).toString()

    private fun epochDay(date: String): Long = LocalDate.parse(date).toEpochDays().toLong()

    /** Runs folder calls on [io]; a failure there is reported like a network error, and retried. */
    private suspend fun <T> folder(block: () -> T): T = withContext(io) {
        try {
            block()
        } catch (e: SyncFailure) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw SyncFailure.Network("the sync folder failed: ${e.message ?: e::class.simpleName}", e)
        }
    }

    internal companion object {
        const val ID = "syncthing"

        /** The folder inside the shared one (D28). */
        const val ROOT = "backlog-sync"

        const val MAX_BATCH = 500

        /** A file past this size isn't appended to again. */
        const val MAX_FILE_BYTES = 1L shl 20

        const val SNAPSHOT_DAYS = 7

        const val SNAPSHOT_END = "snapshot_end"

        private const val CHUNK_BYTES = 256 * 1024
        private const val MAX_LINE_BYTES = 64 * 1024 * 1024
        private const val TRAILER_PROBE_BYTES = 64
        private const val DAY_MS = 86_400_000L
        private const val NEWLINE = '\n'.code.toByte()
        private val TRAILER = Regex("""\{"$SNAPSHOT_END":\d+\}""")

        val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = false
        }
    }
}

/** A file's name in a device's folder: `<date>-<n>.ndjson`, or `.snapshot.ndjson` for a snapshot. Sorts by (date, n). */
internal data class LogName(val date: String, val n: Int, val snapshot: Boolean) : Comparable<LogName> {
    val text: String get() = "$date-$n" + if (snapshot) SNAPSHOT_SUFFIX else SUFFIX

    override fun compareTo(other: LogName): Int = compareValuesBy(this, other, { it.date }, { it.n })

    override fun toString() = text

    companion object {
        private const val SUFFIX = ".ndjson"
        private const val SNAPSHOT_SUFFIX = ".snapshot.ndjson"
        private val PATTERN = Regex("""(\d{4}-\d{2}-\d{2})-([1-9][0-9]{0,8})(\.snapshot)?\.ndjson""")

        fun parse(name: String): LogName? {
            val m = PATTERN.matchEntire(name) ?: return null
            return LogName(m.groupValues[1], m.groupValues[2].toInt(), m.groupValues[3].isNotEmpty())
        }
    }
}

/** One change as a line in a Syncthing file: the Worker's names (worker/API.md). */
@Serializable
internal data class WireChange(
    val tbl: String,
    @SerialName("row_id") val rowId: String,
    val field: String,
    val value: String,
    val hlc: String,
    @SerialName("base_hlc") val baseHlc: String? = null,
)

/** [SyncthingTransport]'s pull cursor, as JSON. */
@Serializable
internal data class PullCursor(val v: Int = VERSION, val peers: Map<String, PeerCursor> = emptyMap()) {
    fun encode(): String = SyncthingTransport.json.encodeToString(serializer(), this)

    companion object {
        const val VERSION = 1

        /** Null, never pulled, is an empty cursor: everything is read. */
        fun decode(text: String?): PullCursor {
            if (text == null) return PullCursor()
            val cursor = try {
                SyncthingTransport.json.decodeFromString(serializer(), text)
            } catch (e: SerializationException) {
                throw SyncFailure.Protocol("the Syncthing pull cursor is damaged")
            } catch (e: IllegalArgumentException) {
                throw SyncFailure.Protocol("the Syncthing pull cursor is damaged")
            }
            if (cursor.v != VERSION) throw SyncFailure.Protocol("the Syncthing pull cursor is version ${cursor.v}, which this version of BackLog can't read")
            return cursor
        }
    }
}

/** Where reading one other device's files got to. See [SyncthingTransport]. */
@Serializable
internal data class PeerCursor(
    val base: String? = null,
    val snapshot: String? = null,
    @SerialName("snapshot_offset") val snapshotOffset: Long = 0,
    val files: Map<String, Long> = emptyMap(),
)
