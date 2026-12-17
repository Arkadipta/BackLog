package com.backlog.sync

/**
 * How changes travel to and from other devices (spec, Architecture › `sync/`).
 * The merge is the same for every transport; only this part differs. Cloudflare
 * is the first ([CloudflareTransport]), then Syncthing ([SyncthingTransport],
 * 6.2); CalDAV (7.2) follows.
 *
 * Changes cross this interface as the device stores them: `value` is the
 * field's JSON text. Encryption ([ValueCodec]) happens in [SyncEngine], on
 * either side of it.
 *
 * Failures are thrown as [SyncFailure]. A transport never retries by itself;
 * [SyncEngine] decides when to try again.
 */
internal interface SyncTransport {
    /** The key of this transport's row in `sync_state`, such as `cloudflare`. */
    val id: String

    /** The most changes one [push] may carry. */
    val maxPushBatch: Int

    /**
     * How far ahead of the server's clock a stamp may be before [push]
     * answers [PushResult.CLOCK_SKEW]. The re-stamp after one (D17) stays
     * within it.
     */
    val maxClockAheadMillis: Long

    /** Sends at most [maxPushBatch] changes and says what became of each. */
    suspend fun push(batch: List<Change>): PushResponse

    /**
     * Fetches the next page after [cursor]. Cursors are opaque to the engine
     * and kept per transport in `sync_state`; null means never pulled, which
     * bootstraps.
     *
     * @throws SyncFailure.ResyncRequired when the server can't continue from
     *   [cursor]; the engine starts again from null and pushes everything.
     */
    suspend fun pull(cursor: String?): PullPage

    /**
     * Asks the server to purge each group (6.1, D27) and says, in order,
     * which are gone now: purged by this call or before it. A device drops
     * exactly those. Null when this transport doesn't purge.
     */
    suspend fun purge(groups: List<PurgeGroup>): List<Boolean>? = null

    /** The most groups, and rows across them, one [purge] may carry. */
    val maxPurgeGroups: Int get() = 100
    val maxPurgeRows: Int get() = 500

    /** The devices the server waits for before it purges (D27), or null when it keeps none. */
    suspend fun devices(): List<SyncedDevice>? = null

    /**
     * Stops the server waiting for [deviceId] before it purges ("Forget
     * device", D27). True if the server had it. Only transports whose
     * [devices] isn't null support it.
     */
    suspend fun forgetDevice(deviceId: String): Boolean = throw UnsupportedOperationException("$id keeps no devices")

    /**
     * Whether the transport wants this device's whole state now, to replace
     * what it pushed before (6.2: Syncthing's weekly snapshot). The engine
     * asks after each successful push.
     */
    suspend fun snapshotDue(): Boolean = false

    /**
     * Stores [changes], every field this device has with its value encoded,
     * in place of everything pushed before. Only called when [snapshotDue].
     */
    suspend fun writeSnapshot(changes: List<Change>) {}
}

/** What the server did with one pushed change, by position in the batch. */
internal enum class PushResult {
    /** Stored: it was newer than what the server had. */
    ACCEPTED,

    /** Not stored: the server already had this change or a newer one. */
    STALE,

    /** Not stored: stamped too far ahead of the server's clock (D17). */
    CLOCK_SKEW,
}

internal data class PushResponse(
    /** One per change pushed, in the same order. */
    val results: List<PushResult>,
    /** The server's clock as it answered, in UTC ms; null if it didn't say. */
    val serverTime: Long?,
)

internal data class PullPage(
    /** In the server's order. Their `value` is still encoded ([ValueCodec]). */
    val changes: List<Change>,
    /** Where the next pull continues: save it once [changes] are applied. */
    val cursor: String,
    /** True while there are more changes after this page. */
    val more: Boolean,
    /** The server's clock as it answered, in UTC ms; null if it didn't say. */
    val serverTime: Long?,
)

/**
 * Turns a change's value, the field's JSON text, into what the transport
 * carries, and back (D18). It gets the whole change because the seal covers
 * the rest of it: real sync uses [SealedValueCodec], which binds the value to
 * its field and its stamps. [Identity] is for tests that look at plain values.
 */
internal interface ValueCodec {
    /** [change]'s value, ready to send. */
    fun encode(change: Change): String

    /**
     * The JSON text inside a received [change], whose `value` is still encoded.
     *
     * @throws SyncFailure.Codec when it can't be decoded. It's never applied.
     */
    fun decode(change: Change): String

    object Identity : ValueCodec {
        override fun encode(change: Change) = change.value

        override fun decode(change: Change) = change.value
    }
}

/** A failed sync request, sorted by what the engine does next. */
internal sealed class SyncFailure(val kind: SyncErrorKind, message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** No answer: offline, DNS, timeout, connection reset. */
    class Network(message: String, cause: Throwable? = null) : SyncFailure(SyncErrorKind.NETWORK, message, cause)

    /** The server answered with an error that may pass (5xx, `overloaded`). */
    class Server(message: String) : SyncFailure(SyncErrorKind.SERVER, message)

    /** D1's daily limit is used up; nothing works until [retryAt] (UTC ms). */
    class RateLimited(val retryAt: Long, message: String) : SyncFailure(SyncErrorKind.RATE_LIMITED, message)

    /** The token was refused. */
    class Unauthorized(message: String) : SyncFailure(SyncErrorKind.UNAUTHORIZED, message)

    /** The server isn't set up (no `AUTH_TOKEN`). */
    class NotConfigured(message: String) : SyncFailure(SyncErrorKind.NOT_CONFIGURED, message)

    /** A request or answer that breaks the contract: a bug on one side. */
    class Protocol(message: String) : SyncFailure(SyncErrorKind.PROTOCOL, message)

    /** A value that can't be decoded: not sealed, damaged, or sealed with another key ([SealedValueCodec]). */
    class Codec(message: String, cause: Throwable? = null) : SyncFailure(SyncErrorKind.CODEC, message, cause)

    /** Changes still refused for clock skew after re-stamping (D17). */
    class ClockSkew(message: String) : SyncFailure(SyncErrorKind.CLOCK_SKEW, message)

    /**
     * The server can't continue from the cursor. Handled by the engine:
     * [purged] means the cursor fell behind a purge (6.1), so the device
     * rebases; otherwise the server's database was replaced, so it pushes
     * everything again.
     */
    class ResyncRequired(message: String, val purged: Boolean = false) : SyncFailure(SyncErrorKind.PROTOCOL, message)
}
