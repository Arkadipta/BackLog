package com.backlog.sync

import com.backlog.time.TestClock
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.decodeURLQueryComponent
import io.ktor.http.headersOf
import io.ktor.http.toHttpDate
import io.ktor.util.date.GMTDate
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * worker/API.md in memory: the Worker and its D1 database, answering
 * [CloudflareTransport]'s requests through Ktor's [MockEngine]. It keeps one
 * winning change per field, stamps accepted ones with the next `seq`, and
 * refuses stamps more than 5 minutes ahead of [clock], as the Worker does.
 *
 * Tests can make requests fail ([pullFaults], [pushFaults], [down]), replace
 * the database ([recreate]) and read what was asked ([requests]).
 */
internal class FakeWorker(
    val clock: TestClock = TestClock(1_763_700_000_000),
    val token: String = "test-token",
) {
    data class Row(val change: Change, val seq: Long)

    /** One request as the Worker saw it. */
    data class Request(val method: String, val path: String, val since: Long?, val limit: Int?, val pushed: Int, val device: String?, val deviceName: String?)

    /** A canned failure. */
    sealed interface Fault {
        /** An HTTP answer with this status and JSON body. */
        data class Status(val code: Int, val body: String, val headers: Map<String, String> = emptyMap()) : Fault

        /** No answer at all: the request throws, as a dropped connection does. */
        data object Disconnect : Fault

        /** No failure: the request is served, so a later fault in the queue hits a later request. */
        data object Pass : Fault
    }

    val state = linkedMapOf<Triple<String, String, String>, Row>()
    var maxSeq = 0L
        private set

    /** The highest `seq` among purged rows (6.1): a cursor below it gets `resync_required`, reason `purged`. */
    var purgeSeq = 0L
        private set

    /** The purge age (API.md: 90 days); tests may shorten it, as `PURGE_AFTER_MS` does on a DEV_MODE Worker. */
    var purgeAfterMillis = 90 * 86_400_000L
    val requests = mutableListOf<Request>()

    /** `devices.last_pull_seq` by device (D16); a device seen but never pulling maps to null. */
    val lastPullSeq = mutableMapOf<String, Long?>()

    /** Failures for the next pulls and pushes, one per request, in order. */
    val pullFaults = ArrayDeque<Fault>()
    val pushFaults = ArrayDeque<Fault>()

    /** While set, every request fails this way. */
    var down: Fault? = null

    val engine = MockEngine { request -> handle(request) }

    fun client() = HttpClient(engine) { CloudflareTransport.configureClient(this) }

    fun transport(deviceId: String, deviceName: () -> String? = { null }, pageSize: Int = CloudflareTransport.MAX_BATCH, token: String = this.token) =
        CloudflareTransport("https://backlog.test/", token, deviceId, deviceName, client(), pageSize)

    /** The database is replaced, as if `wrangler d1` recreated it: everything, `seq` included, starts again. */
    fun recreate() {
        state.clear()
        maxSeq = 0
        purgeSeq = 0
        lastPullSeq.clear()
    }

    fun value(tbl: String, rowId: String, field: String): Change? = state[Triple(tbl, rowId, field)]?.change

    fun pulls() = requests.filter { it.path == "/v1/pull" }

    fun pushes() = requests.filter { it.path == "/v1/push" }

    fun purges() = requests.filter { it.path == "/v1/purge" }

    /** The rows the Worker holds, as `tbl/row_id`, without repeats. */
    fun rowKeys(): Set<String> = state.keys.mapTo(linkedSetOf()) { "${it.first}/${it.second}" }

    // The Worker -------------------------------------------------------------

    private fun MockRequestHandleScope.handle(request: HttpRequestData): HttpResponseData {
        val path = request.url.encodedPath
        val since = request.url.parameters["since"]?.toLong()
        val limit = request.url.parameters["limit"]?.toInt()
        val body = (request.body as? TextContent)?.text
        val pushReq = if (path == "/v1/push" && body != null) CloudflareWire.json.decodeFromString(CloudflareWire.PushRequest.serializer(), body) else null
        val device = request.headers[CloudflareTransport.HEADER_DEVICE]
        requests += Request(
            request.method.value, path, since, limit, pushReq?.changes?.size ?: 0,
            request.headers[CloudflareTransport.HEADER_DEVICE],
            request.headers[CloudflareTransport.HEADER_DEVICE_NAME]?.decodeURLQueryComponent(),
        )

        if (request.headers[HttpHeaders.Authorization] != "Bearer $token") {
            return reply(401, """{"error":"unauthorized"}""", mapOf(HttpHeaders.WWWAuthenticate to "Bearer"))
        }
        val fault = down ?: when (path) {
            "/v1/pull" -> pullFaults.removeFirstOrNull()
            "/v1/push" -> pushFaults.removeFirstOrNull()
            else -> null
        }
        when (fault) {
            null, Fault.Pass -> Unit
            Fault.Disconnect -> throw IllegalStateException("connection reset by fake")
            is Fault.Status -> return reply(fault.code, fault.body, fault.headers)
        }
        val now = clock.nowMillis()
        // D16: every request with the header records the device; a pull also its cursor.
        if (device != null && device !in lastPullSeq) lastPullSeq[device] = null
        return when {
            path == "/v1/ping" && request.method == HttpMethod.Get -> reply(200, """{"ok":true,"server_time":$now}""")
            path == "/v1/push" && request.method == HttpMethod.Post -> push(requireNotNull(pushReq), now)
            path == "/v1/pull" && request.method == HttpMethod.Get -> pull(device, since ?: 0, limit ?: 500, now)
            path == "/v1/purge" && request.method == HttpMethod.Post -> purge(
                CloudflareWire.json.decodeFromString(CloudflareWire.PurgeRequest.serializer(), requireNotNull(body)),
                now,
            )
            path == "/v1/devices" && request.method == HttpMethod.Get -> devices(now)
            path == "/v1/devices/forget" && request.method == HttpMethod.Post -> {
                val id = CloudflareWire.json.decodeFromString(CloudflareWire.ForgetRequest.serializer(), requireNotNull(body)).deviceId
                val existed = id in lastPullSeq
                lastPullSeq.remove(id)
                reply(200, """{"forgotten":$existed,"server_time":$now}""")
            }
            else -> reply(404, """{"error":"not_found"}""")
        }
    }

    /** The lowest cursor among known devices, a never-pulled one counting as 0 (worker/src/purge.ts). */
    fun horizon(): Long = lastPullSeq.values.minOfOrNull { it ?: 0L } ?: 0L

    private fun MockRequestHandleScope.purge(req: CloudflareWire.PurgeRequest, now: Long): HttpResponseData {
        val results = req.groups.map { g ->
            val keys = listOf(g.tbl to g.rowId) + g.with.map { it.tbl to it.rowId }
            val rows = state.entries.filter { (k, _) -> (k.first to k.second) in keys }
            val rootRows = state.keys.filter { it.first == g.tbl && it.second == g.rowId }
            val tombstone = state[Triple(g.tbl, g.rowId, "deleted_at")]?.change?.hlc
            val rootOk = rootRows.isEmpty() ||
                (g.deletedHlc != null && tombstone?.encode() == g.deletedHlc && tombstone.wallMillis <= now - purgeAfterMillis)
            val horizon = horizon()
            if (rootOk && rows.none { it.value.seq > horizon }) {
                purgeSeq = maxOf(purgeSeq, rows.maxOfOrNull { it.value.seq } ?: 0)
                for (r in rows.map { it.key }) state.remove(r)
                CloudflareWire.PURGE_PURGED
            } else {
                CloudflareWire.PURGE_KEPT
            }
        }
        return reply(200, CloudflareWire.json.encodeToString(CloudflareWire.PurgeResponse.serializer(), CloudflareWire.PurgeResponse(results, purgeSeq, now)))
    }

    private fun MockRequestHandleScope.devices(now: Long): HttpResponseData {
        val devices = lastPullSeq.map { (id, seq) -> CloudflareWire.Device(id, null, seq, now) }
        val body = CloudflareWire.DevicesResponse(devices, horizon(), purgeSeq, now)
        return reply(200, CloudflareWire.json.encodeToString(CloudflareWire.DevicesResponse.serializer(), body))
    }

    private fun MockRequestHandleScope.push(req: CloudflareWire.PushRequest, now: Long): HttpResponseData {
        if (req.changes.size > 500) return reply(400, """{"error":"bad_request","message":"too many changes"}""")
        val parsed = req.changes.map { c ->
            val hlc = Hlc.decodeOrNull(c.hlc) ?: return reply(400, """{"error":"bad_request","message":"bad hlc"}""")
            val base = c.baseHlc?.let { Hlc.decodeOrNull(it) ?: return reply(400, """{"error":"bad_request","message":"bad base_hlc"}""") }
            Change(c.tbl, c.rowId, c.field, c.value, hlc, base)
        }
        val results = parsed.map { c ->
            val key = Triple(c.tbl, c.rowId, c.field)
            val stored = state[key]
            when {
                c.hlc.wallMillis - now > CloudflareTransport.MAX_SKEW_MS -> CloudflareWire.RESULT_CLOCK_SKEW
                // String order is clock order (D11), as the Worker compares in SQL.
                stored == null || c.hlc.encode() > stored.change.hlc.encode() -> {
                    state[key] = Row(c, ++maxSeq)
                    CloudflareWire.RESULT_ACCEPTED
                }
                else -> CloudflareWire.RESULT_STALE
            }
        }
        val json = CloudflareWire.json.encodeToString(
            CloudflareWire.PushResponse.serializer(),
            CloudflareWire.PushResponse(results, maxSeq, now),
        )
        return reply(200, json)
    }

    private fun MockRequestHandleScope.pull(device: String?, since: Long, limit: Int, now: Long): HttpResponseData {
        if (since > maxSeq) {
            return reply(409, buildJsonObject { put("error", "resync_required"); put("reason", "replaced"); put("max_seq", maxSeq) }.toString())
        }
        // Behind a purge, only a device counted at a cursor at or below this one is safe (worker/src/sync.ts).
        val prior = device?.let { lastPullSeq[it] }
        if (since in 1 until purgeSeq && (prior == null || since < prior)) {
            if (device != null) lastPullSeq[device] = null
            return reply(
                409,
                buildJsonObject { put("error", "resync_required"); put("reason", "purged"); put("max_seq", maxSeq); put("purge_seq", purgeSeq) }.toString(),
            )
        }
        if (device != null) lastPullSeq[device] = since
        val rows = state.values.filter { it.seq > since }.sortedBy { it.seq }.take(limit + 1)
        val page = rows.take(limit)
        val response = CloudflareWire.PullResponse(
            changes = page.map {
                val c = it.change
                CloudflareWire.PulledChange(it.seq, c.tbl, c.rowId, c.field, c.value, c.hlc.encode(), c.baseHlc?.encode())
            },
            nextSeq = page.lastOrNull()?.seq ?: since,
            more = rows.size > limit,
            maxSeq = maxSeq,
            serverTime = now,
        )
        return reply(200, CloudflareWire.json.encodeToString(CloudflareWire.PullResponse.serializer(), response))
    }

    private fun MockRequestHandleScope.reply(code: Int, body: String, extra: Map<String, String> = emptyMap()): HttpResponseData {
        val headers = mapOf(
            HttpHeaders.ContentType to "application/json; charset=utf-8",
            HttpHeaders.Date to GMTDate(clock.nowMillis()).toHttpDate(),
        ) + extra
        return respond(body, HttpStatusCode.fromValue(code), headersOf(*headers.map { it.key to listOf(it.value) }.toTypedArray()))
    }

    companion object {
        /** The Worker's 429 body for the daily limit, with `retry_at` at the next 00:00 UTC. */
        fun dailyLimit(now: Long): Fault.Status {
            val at = CloudflareTransport.nextUtcMidnight(now)
            return Fault.Status(
                429,
                buildJsonObject {
                    put("error", "d1_daily_limit")
                    put("limit", JsonPrimitive("write"))
                    put("retry_at", at)
                }.toString(),
                mapOf(HttpHeaders.RetryAfter to GMTDate(at).toHttpDate()),
            )
        }

        val overloaded = Fault.Status(503, """{"error":"overloaded"}""", mapOf(HttpHeaders.RetryAfter to "10"))
        val internal = Fault.Status(500, """{"error":"internal"}""")
    }
}
