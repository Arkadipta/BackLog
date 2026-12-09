package com.backlog.sync

import kotlinx.coroutines.CancellationException

/**
 * What "Test connection" found (D19): whether the Worker answered `/v1/ping`
 * and accepted the token. See [com.backlog.LocalData.testCloudflare].
 */
sealed interface ConnectionTest {
    /** The Worker accepted the token. [serverTime] is its clock, UTC ms, if it sent one. */
    data class Connected(val serverTime: Long?) : ConnectionTest

    /** It didn't. [kind] says why, as for a sync cycle: [SyncErrorKind.UNAUTHORIZED] for a token it refused, [SyncErrorKind.NOT_CONFIGURED] before `wrangler secret put AUTH_TOKEN`. */
    data class Refused(val kind: SyncErrorKind, val message: String) : ConnectionTest
}

/** Pings the Worker; never throws, except to cancel. */
internal suspend fun CloudflareTransport.test(): ConnectionTest = try {
    ConnectionTest.Connected(ping())
} catch (e: CancellationException) {
    throw e
} catch (e: SyncFailure) {
    ConnectionTest.Refused(e.kind, e.message ?: e.kind.name)
} catch (e: Exception) {
    ConnectionTest.Refused(SyncErrorKind.INTERNAL, e.message ?: e::class.simpleName ?: "error")
}
