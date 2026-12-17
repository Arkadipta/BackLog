package com.backlog.sync

/**
 * What the sync engine is doing, for the sync dot (3.5) and Android's
 * settings (4.5). Times are UTC epoch ms.
 */
sealed interface SyncStatus {
    /** When the last cycle that finished without an error ended; null if none has yet. */
    val lastSuccessAt: Long?

    /** Not syncing, and the last cycle succeeded (or none has run). */
    data class Idle(override val lastSuccessAt: Long?) : SyncStatus

    /** A cycle is running. */
    data class Syncing(override val lastSuccessAt: Long?) : SyncStatus

    /**
     * The last cycle failed. Named `Failed`, not `Error`, so Swift's `Error` isn't shadowed.
     *
     * @property retryAt the earliest time an ordinary [SyncEngine.sync] will
     *   try again; calls before it return at once. Null means it won't until
     *   asked with `force` (the token was refused, or the server isn't set up).
     *   For [SyncErrorKind.RATE_LIMITED] even `force` waits.
     */
    data class Failed(
        val kind: SyncErrorKind,
        val message: String,
        val retryAt: Long?,
        override val lastSuccessAt: Long?,
    ) : SyncStatus
}

enum class SyncErrorKind {
    /** No connection, or no answer in time. Retried with backoff. */
    NETWORK,

    /** The server failed (5xx, D1 overloaded). Retried with backoff. */
    SERVER,

    /** D1's free-tier daily limit is used up: paused until 00:00 UTC (D17). */
    RATE_LIMITED,

    /** The token was refused: pairing needs fixing. Not retried until forced. */
    UNAUTHORIZED,

    /** The Worker has no `AUTH_TOKEN` secret. Not retried until forced. */
    NOT_CONFIGURED,

    /** The device's clock is so far off that re-stamping didn't help. Retried with backoff. */
    CLOCK_SKEW,

    /** A request or answer broke the wire contract. Retried after the longest backoff. */
    PROTOCOL,

    /** A synced value couldn't be decoded (3.3: decrypted). Retried after the longest backoff. */
    CODEC,

    /** Anything else, such as a database error. Retried after the longest backoff. */
    INTERNAL,
}

/** What one call to [SyncEngine.sync] did. Counts are fields, not tasks. */
data class SyncReport(
    /** False when the call returned without syncing: paused or backing off. */
    val ran: Boolean,
    /** Changes pulled from the server. */
    val pulled: Int,
    /** Pulled changes that won locally and were written. */
    val applied: Int,
    /** Changes pushed, after collapsing each field's edits to one (D12). */
    val pushed: Int,
    /** Pushed changes the server stored. */
    val accepted: Int,
    /** Fields given new stamps after a `clock_skew` (D17). */
    val restamped: Int,
    /** The status the call left. */
    val status: SyncStatus,
    /** Rows deleted for good: old tombstones purged, or rows the server purged while this device was away (6.1). */
    val purged: Int = 0,
) {
    internal companion object {
        fun skipped(status: SyncStatus) = SyncReport(false, 0, 0, 0, 0, 0, status)
    }
}

/**
 * A device the sync server knows (D16), which it waits for before purging a
 * tombstone (D27). Times are UTC epoch ms.
 *
 * @property lastSeenAt accurate to an hour (worker/API.md).
 * @property lastPullSeq how far it has pulled; null if it never has.
 * @property isThisDevice the device asking.
 */
data class SyncedDevice(
    val id: String,
    val name: String?,
    val lastSeenAt: Long,
    val lastPullSeq: Long?,
    val isThisDevice: Boolean,
)

/** What [SyncEngine.devices] found. */
sealed interface SyncedDevices {
    /** Most recently seen first. */
    data class Loaded(val devices: List<SyncedDevice>) : SyncedDevices

    /** The server couldn't be asked, or doesn't keep devices. */
    data class Failed(val kind: SyncErrorKind, val message: String) : SyncedDevices
}

/** What [SyncEngine.forgetDevice] did. */
sealed interface ForgetDeviceResult {
    /** The server no longer waits for the device. [existed] is false if it already didn't. */
    data class Forgotten(val existed: Boolean) : ForgetDeviceResult

    data class Failed(val kind: SyncErrorKind, val message: String) : ForgetDeviceResult
}

/** The ways a device can sync, one at a time (6.2): chosen in Settings, kept in `sync_state`. */
enum class SyncTransportKind(internal val id: String) {
    /** The Worker and D1 (3.1–3.5). */
    CLOUDFLARE(CloudflareTransport.ID),

    /** A folder that Syncthing shares between devices (6.2, D28). */
    SYNCTHING(SyncthingTransport.ID),
}
