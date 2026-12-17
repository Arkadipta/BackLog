package com.backlog.sync

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import io.ktor.http.encodeURLParameter
import io.ktor.http.fromHttpToGmtDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException

/**
 * The Cloudflare Worker + D1 relay (spec, Sync › Phase 1), over HTTPS with
 * Ktor. worker/API.md is the contract: this side sends what it asks for and
 * maps every status it lists to a [SyncFailure].
 *
 * The pull cursor is the Worker's `seq`, as a decimal string. It purges
 * tombstones (6.1) and keeps the devices it waits for (D27).
 *
 * @param baseUrl the Worker's origin, such as `https://backlog.example.workers.dev`.
 * @param authToken the bearer token (D18: derived from the master secret from 3.3).
 * @param deviceId this device's id, sent as `X-BackLog-Device` for the
 *   Worker's `devices` table (D16). The HLC device id.
 * @param deviceName read before each request, sent as `X-BackLog-Device-Name`
 *   when it isn't blank.
 * @param pageSize the pull `limit`, 1–500. Tests make it small.
 */
internal class CloudflareTransport(
    baseUrl: String,
    internal val authToken: String,
    private val deviceId: String,
    private val deviceName: () -> String? = { null },
    private val client: HttpClient = platformHttpClient(::configureClient),
    private val pageSize: Int = MAX_BATCH,
) : SyncTransport {
    init {
        require(pageSize in 1..MAX_BATCH) { "pageSize must be 1..$MAX_BATCH: $pageSize" }
    }

    private val base = baseUrl.trimEnd('/')
    private val json = CloudflareWire.json

    override val id: String = ID
    override val maxPushBatch: Int = MAX_BATCH
    override val maxClockAheadMillis: Long = MAX_SKEW_MS

    override suspend fun push(batch: List<Change>): PushResponse {
        require(batch.size <= MAX_BATCH) { "at most $MAX_BATCH changes per push: ${batch.size}" }
        val body = CloudflareWire.PushRequest(
            batch.map { CloudflareWire.PushChange(it.tbl, it.rowId, it.field, it.value, it.hlc.encode(), it.baseHlc?.encode()) },
        )
        val response = call {
            client.post("$base/v1/push") {
                headers()
                setBody(TextContent(json.encodeToString(CloudflareWire.PushRequest.serializer(), body), ContentType.Application.Json))
            }
        }
        val parsed = parse(response, CloudflareWire.PushResponse.serializer())
        if (parsed.results.size != batch.size) {
            throw SyncFailure.Protocol("push: ${parsed.results.size} results for ${batch.size} changes")
        }
        val results = parsed.results.map {
            when (it) {
                CloudflareWire.RESULT_ACCEPTED -> PushResult.ACCEPTED
                CloudflareWire.RESULT_STALE -> PushResult.STALE
                CloudflareWire.RESULT_CLOCK_SKEW -> PushResult.CLOCK_SKEW
                else -> throw SyncFailure.Protocol("push: unknown result '$it'")
            }
        }
        return PushResponse(results, parsed.serverTime)
    }

    override suspend fun pull(cursor: String?): PullPage {
        val since = cursor?.toLongOrNull()?.takeIf { it >= 0 } ?: 0L
        val response = call {
            client.get("$base/v1/pull") {
                headers()
                parameter("since", since)
                parameter("limit", pageSize)
            }
        }
        val parsed = parse(response, CloudflareWire.PullResponse.serializer())
        val changes = parsed.changes.map {
            val hlc = Hlc.decodeOrNull(it.hlc) ?: throw SyncFailure.Protocol("pull: bad hlc '${it.hlc}'")
            val baseHlc = it.baseHlc?.let { b -> Hlc.decodeOrNull(b) ?: throw SyncFailure.Protocol("pull: bad base_hlc '$b'") }
            Change(it.tbl, it.rowId, it.field, it.value, hlc, baseHlc)
        }
        if (parsed.nextSeq < since || (parsed.more && parsed.nextSeq == since)) {
            throw SyncFailure.Protocol("pull: next_seq ${parsed.nextSeq} after since $since, more=${parsed.more}")
        }
        return PullPage(changes, parsed.nextSeq.toString(), parsed.more, parsed.serverTime)
    }

    override suspend fun purge(groups: List<PurgeGroup>): List<Boolean> {
        require(groups.size <= maxPurgeGroups) { "at most $maxPurgeGroups groups per purge: ${groups.size}" }
        val body = CloudflareWire.PurgeRequest(
            groups.map { g ->
                CloudflareWire.PurgeGroup(g.root.tbl, g.root.rowId, g.deletedHlc?.encode(), g.with.map { CloudflareWire.RowRef(it.tbl, it.rowId) })
            },
        )
        val response = call {
            client.post("$base/v1/purge") {
                headers()
                setBody(TextContent(json.encodeToString(CloudflareWire.PurgeRequest.serializer(), body), ContentType.Application.Json))
            }
        }
        val parsed = parse(response, CloudflareWire.PurgeResponse.serializer())
        if (parsed.results.size != groups.size) {
            throw SyncFailure.Protocol("purge: ${parsed.results.size} results for ${groups.size} groups")
        }
        return parsed.results.map {
            when (it) {
                CloudflareWire.PURGE_PURGED -> true
                CloudflareWire.PURGE_KEPT -> false
                else -> throw SyncFailure.Protocol("purge: unknown result '$it'")
            }
        }
    }

    override suspend fun devices(): List<SyncedDevice> {
        val response = call { client.get("$base/v1/devices") { headers() } }
        return parse(response, CloudflareWire.DevicesResponse.serializer()).devices.map {
            SyncedDevice(it.deviceId, it.name, it.lastSeenAt, it.lastPullSeq, isThisDevice = it.deviceId == deviceId)
        }
    }

    override suspend fun forgetDevice(deviceId: String): Boolean {
        val body = CloudflareWire.ForgetRequest(deviceId)
        val response = call {
            client.post("$base/v1/devices/forget") {
                headers()
                setBody(TextContent(json.encodeToString(CloudflareWire.ForgetRequest.serializer(), body), ContentType.Application.Json))
            }
        }
        return parse(response, CloudflareWire.ForgetResponse.serializer()).forgotten
    }

    /** `GET /v1/ping`, for "Test connection" (D19). Returns the server's clock, UTC ms. */
    suspend fun ping(): Long? {
        val response = call { client.get("$base/v1/ping") { headers() } }
        return parse(response, CloudflareWire.PingResponse.serializer()).serverTime
    }

    fun close() = client.close()

    private fun HttpRequestBuilder.headers() {
        header(HttpHeaders.Authorization, "Bearer $authToken")
        header(HEADER_DEVICE, deviceId)
        // Cut to the Worker's limit, without splitting a surrogate pair.
        val name = deviceName()?.trim()?.take(MAX_NAME_LENGTH)?.let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
        if (!name.isNullOrEmpty()) header(HEADER_DEVICE_NAME, name.encodeURLParameter())
    }

    /** Runs a request; anything thrown on the way, other than cancellation, is a network failure. */
    private suspend fun call(request: suspend () -> HttpResponse): HttpResponse = try {
        request()
    } catch (e: CancellationException) {
        // Ktor reports some timeouts as cancellation; only a cancelled caller rethrows.
        if (!currentCoroutineContext().isActive) throw e
        throw SyncFailure.Network(e.message ?: "request cancelled", e)
    } catch (e: Exception) {
        throw SyncFailure.Network(e.message ?: e::class.simpleName ?: "network error", e)
    }

    private suspend fun <T> parse(response: HttpResponse, serializer: KSerializer<T>): T {
        val text = try {
            response.bodyAsText()
        } catch (e: CancellationException) {
            if (!currentCoroutineContext().isActive) throw e
            throw SyncFailure.Network(e.message ?: "response cancelled", e)
        } catch (e: Exception) {
            throw SyncFailure.Network(e.message ?: "reading the response failed", e)
        }
        val status = response.status.value
        if (status == 200) {
            return try {
                json.decodeFromString(serializer, text)
            } catch (e: SerializationException) {
                throw SyncFailure.Protocol("unreadable $status response: ${e.message}")
            } catch (e: IllegalArgumentException) {
                throw SyncFailure.Protocol("unreadable $status response: ${e.message}")
            }
        }
        throw failure(status, text, response)
    }

    private fun failure(status: Int, text: String, response: HttpResponse): SyncFailure {
        val body = try {
            json.decodeFromString(CloudflareWire.ErrorBody.serializer(), text)
        } catch (_: Exception) {
            null
        }
        val code = body?.error
        val detail = listOfNotNull("HTTP $status", code, body?.message).joinToString(": ")
        return when {
            status == 401 -> SyncFailure.Unauthorized(detail)
            status == 409 && code == "resync_required" -> SyncFailure.ResyncRequired(detail, purged = body?.reason == CloudflareWire.RESYNC_PURGED)
            status == 429 -> SyncFailure.RateLimited(retryAt(body, response), detail)
            status == 500 && code == "not_configured" -> SyncFailure.NotConfigured(detail)
            status >= 500 -> SyncFailure.Server(detail)
            else -> SyncFailure.Protocol(detail)
        }
    }

    /** `retry_at` from the body, else `Retry-After` (an HTTP date or seconds), else the next 00:00 UTC by `Date`. */
    private fun retryAt(body: CloudflareWire.ErrorBody?, response: HttpResponse): Long {
        body?.retryAt?.let { return it }
        val serverNow = response.headers[HttpHeaders.Date]?.let(::httpDateOrNull) ?: response.responseTime.timestamp
        response.headers[HttpHeaders.RetryAfter]?.let { header ->
            header.trim().toLongOrNull()?.let { return serverNow + it * 1000 }
            httpDateOrNull(header)?.let { return it }
        }
        return nextUtcMidnight(serverNow)
    }

    private fun httpDateOrNull(text: String): Long? = try {
        text.fromHttpToGmtDate().timestamp
    } catch (_: Exception) {
        null
    }

    companion object {
        const val ID = "cloudflare"

        /** API.md: at most 500 changes per push and per pull page. */
        const val MAX_BATCH = 500

        /** API.md: a stamp more than 5 minutes ahead of the Worker's clock is refused. */
        const val MAX_SKEW_MS = 5 * 60_000L

        const val HEADER_DEVICE = "X-BackLog-Device"
        const val HEADER_DEVICE_NAME = "X-BackLog-Device-Name"

        /** API.md: the name is 1–100 characters once decoded. */
        const val MAX_NAME_LENGTH = 100

        private const val DAY_MS = 86_400_000L

        fun nextUtcMidnight(now: Long): Long = (now.floorDiv(DAY_MS) + 1) * DAY_MS

        /** Timeouts for every request. A sync cycle can wait, but not forever. */
        fun configureClient(config: HttpClientConfig<*>) = with(config) {
            expectSuccess = false
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                requestTimeoutMillis = 60_000
                socketTimeoutMillis = 30_000
            }
        }
    }
}

/** An HTTP client on the platform's engine: OkHttp on Android and the JVM, Darwin (NSURLSession) on macOS. */
internal expect fun platformHttpClient(configure: (HttpClientConfig<*>) -> Unit): HttpClient
