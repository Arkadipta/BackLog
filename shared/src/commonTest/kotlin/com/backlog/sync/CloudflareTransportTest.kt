package com.backlog.sync

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [CloudflareTransport] against literal bodies from worker/API.md, so a
 * renamed field can't hide behind the fake Worker sharing its classes.
 */
class CloudflareTransportTest {
    private val devA = "0193a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b"
    private val hlc = "1796457052000-0000-$devA"

    private class Recorder(val status: Int, val body: String, val headers: Map<String, String> = emptyMap()) {
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            respond(body, HttpStatusCode.fromValue(status), headersOf(*(mapOf(HttpHeaders.ContentType to "application/json") + headers).map { it.key to listOf(it.value) }.toTypedArray()))
        }
        val last get() = requests.last()
    }

    private fun transport(r: Recorder, name: String? = "Mac", pageSize: Int = 500) =
        CloudflareTransport("https://w.example.dev/", "tok", devA, { name }, HttpClient(r.engine) { CloudflareTransport.configureClient(this) }, pageSize)

    private fun throwing(e: Throwable) = CloudflareTransport(
        "https://w.example.dev",
        "tok",
        devA,
        client = HttpClient(MockEngine { throw e }) { CloudflareTransport.configureClient(this) },
    )

    @Test
    fun pushSendsApiShapedChangesAndReadsResults() = runTest {
        val r = Recorder(200, """{ "results": ["accepted", "stale", "clock_skew"], "max_seq": 42, "server_time": 1796457052431, "later": 1 }""")
        val notes = Change("task", "r1", "notes_md", "\"text\"", Hlc.decode(hlc), Hlc.decode("1796457051000-0002-$devA"))
        val response = transport(r).push(
            listOf(
                Change("task", "r1", "title", "\"Buy milk\"", Hlc.decode(hlc)),
                notes,
                Change("list", "l1", "name", "null", Hlc.decode(hlc)),
            ),
        )
        assertEquals(listOf(PushResult.ACCEPTED, PushResult.STALE, PushResult.CLOCK_SKEW), response.results)
        assertEquals(1796457052431, response.serverTime)

        val req = r.last
        assertEquals(HttpMethod.Post, req.method)
        assertEquals("https://w.example.dev/v1/push", req.url.toString())
        assertEquals("Bearer tok", req.headers[HttpHeaders.Authorization])
        assertEquals(devA, req.headers["X-BackLog-Device"])
        assertEquals("Mac", req.headers["X-BackLog-Device-Name"])
        val body = req.body as TextContent
        assertEquals("application/json", body.contentType.withoutParameters().toString())
        val changes = Json.parseToJsonElement(body.text).jsonObject["changes"]!!.jsonArray
        val first = changes[0].jsonObject
        assertEquals(setOf("tbl", "row_id", "field", "value", "hlc", "base_hlc"), first.keys)
        assertEquals("\"Buy milk\"", first["value"]!!.jsonPrimitive.content)
        assertEquals(hlc, first["hlc"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, first["base_hlc"])
        assertEquals("1796457051000-0002-$devA", changes[1].jsonObject["base_hlc"]!!.jsonPrimitive.content)
        // A cleared field is the JSON text "null", never JSON null.
        assertEquals("null", changes[2].jsonObject["value"]!!.jsonPrimitive.content)
        assertTrue(changes[2].jsonObject["value"]!!.jsonPrimitive.isString)
    }

    @Test
    fun pullSendsSinceAndLimitAndReadsAPage() = runTest {
        val r = Recorder(
            200,
            """
            {
              "changes": [
                { "seq": 41, "tbl": "task", "row_id": "r1", "field": "title", "value": "\"Buy milk\"", "hlc": "$hlc", "base_hlc": null },
                { "seq": 43, "tbl": "task", "row_id": "r1", "field": "notes_md", "value": "\"n\"", "hlc": "$hlc", "base_hlc": "1796457051000-0002-$devA", "extra": true }
              ],
              "next_seq": 43, "more": true, "max_seq": 50, "server_time": 1796457052478
            }
            """.trimIndent(),
        )
        val page = transport(r, pageSize = 2).pull("40")
        assertEquals("/v1/pull", r.last.url.encodedPath)
        assertEquals("40", r.last.url.parameters["since"])
        assertEquals("2", r.last.url.parameters["limit"])
        assertEquals(HttpMethod.Get, r.last.method)
        assertEquals("43", page.cursor)
        assertTrue(page.more)
        assertEquals(1796457052478, page.serverTime)
        assertEquals(listOf("title", "notes_md"), page.changes.map { it.field })
        assertEquals("\"Buy milk\"", page.changes[0].value)
        assertNull(page.changes[0].baseHlc)
        assertEquals(Hlc.decode("1796457051000-0002-$devA"), page.changes[1].baseHlc)

        // A null cursor bootstraps from 0.
        transport(r).pull(null)
        assertEquals("0", r.last.url.parameters["since"])
        assertEquals("500", r.last.url.parameters["limit"])
    }

    @Test
    fun purgeSendsGroupsAndReadsResults() = runTest {
        val r = Recorder(200, """{ "results": ["purged", "kept"], "purge_seq": 5, "server_time": 1796457052431 }""")
        val gone = transport(r).purge(
            listOf(
                PurgeGroup(RowRef("task", "t1"), Hlc.decode(hlc), listOf(RowRef("task_context", "l1"), RowRef("task_field", "f1"))),
                PurgeGroup(RowRef("list", "x"), null, emptyList()),
            ),
        )
        assertEquals(listOf(true, false), gone)
        assertEquals(HttpMethod.Post, r.last.method)
        assertEquals("/v1/purge", r.last.url.encodedPath)
        assertEquals(devA, r.last.headers["X-BackLog-Device"])
        val groups = Json.parseToJsonElement((r.last.body as TextContent).text).jsonObject["groups"]!!.jsonArray
        assertEquals(
            Json.parseToJsonElement(
                """{ "tbl": "task", "row_id": "t1", "deleted_hlc": "$hlc", "with": [ { "tbl": "task_context", "row_id": "l1" }, { "tbl": "task_field", "row_id": "f1" } ] }""",
            ),
            groups[0],
        )
        assertEquals(JsonNull, groups[1].jsonObject["deleted_hlc"])

        val bad = Recorder(200, """{ "results": ["maybe"], "purge_seq": 5 }""")
        assertIs<SyncFailure.Protocol>(assertFailsWith<SyncFailure> { transport(bad).purge(listOf(PurgeGroup(RowRef("list", "x"), null, emptyList()))) })
    }

    @Test
    fun devicesAndForgetFollowTheContract() = runTest {
        val list = Recorder(
            200,
            """{ "devices": [ { "device_id": "$devA", "name": "Mac", "last_pull_seq": 41, "last_seen_at": 1796457000000 },
                { "device_id": "phone-1", "name": null, "last_pull_seq": null, "last_seen_at": 1796450000000 } ],
                "horizon": 0, "purge_seq": 0, "server_time": 1796457052431 }""",
        )
        assertEquals(
            listOf(
                SyncedDevice(devA, "Mac", 1796457000000, 41, isThisDevice = true),
                SyncedDevice("phone-1", null, 1796450000000, null, isThisDevice = false),
            ),
            transport(list).devices(),
        )
        assertEquals(HttpMethod.Get, list.last.method)
        assertEquals("/v1/devices", list.last.url.encodedPath)

        val forget = Recorder(200, """{ "forgotten": true, "server_time": 1796457052431 }""")
        assertTrue(transport(forget).forgetDevice("phone-1"))
        assertEquals(HttpMethod.Post, forget.last.method)
        assertEquals("/v1/devices/forget", forget.last.url.encodedPath)
        assertEquals(Json.parseToJsonElement("""{ "device_id": "phone-1" }"""), Json.parseToJsonElement((forget.last.body as TextContent).text))
    }

    @Test
    fun theDeviceNameIsPercentEncodedAndOmittedWhenBlank() = runTest {
        val r = Recorder(200, """{"ok":true,"server_time":5}""")
        assertEquals(5, transport(r, name = "Arkadipta’s Mac / 2").ping())
        assertEquals("Arkadipta%E2%80%99s%20Mac%20%2F%202", r.last.headers["X-BackLog-Device-Name"])
        transport(r, name = "  ").ping()
        assertNull(r.last.headers["X-BackLog-Device-Name"])
        // Cut to the Worker's 100 characters, never inside a surrogate pair.
        transport(r, name = "a".repeat(99) + "😀").ping()
        assertEquals("a".repeat(99), r.last.headers["X-BackLog-Device-Name"])
    }

    @Test
    fun statusesMapToFailureKinds() = runTest {
        suspend fun failure(status: Int, body: String, headers: Map<String, String> = emptyMap()) =
            assertFailsWith<SyncFailure> { transport(Recorder(status, body, headers)).pull("0") }

        assertIs<SyncFailure.Unauthorized>(failure(401, """{"error":"unauthorized"}"""))
        // Without a reason (a Worker before 6.1) it's a replaced database.
        assertEquals(false, assertIs<SyncFailure.ResyncRequired>(failure(409, """{"error":"resync_required","max_seq":3}""")).purged)
        assertEquals(false, assertIs<SyncFailure.ResyncRequired>(failure(409, """{"error":"resync_required","reason":"replaced","max_seq":3,"purge_seq":0}""")).purged)
        assertEquals(true, assertIs<SyncFailure.ResyncRequired>(failure(409, """{"error":"resync_required","reason":"purged","max_seq":6,"purge_seq":5}""")).purged)
        assertIs<SyncFailure.NotConfigured>(failure(500, """{"error":"not_configured"}"""))
        assertIs<SyncFailure.Server>(failure(500, """{"error":"internal"}"""))
        assertIs<SyncFailure.Server>(failure(503, """{"error":"overloaded"}""", mapOf("Retry-After" to "10")))
        assertIs<SyncFailure.Server>(failure(502, "<html>Bad gateway</html>"))
        assertIs<SyncFailure.Protocol>(failure(400, """{"error":"bad_request","message":"since"}"""))
        assertIs<SyncFailure.Protocol>(failure(404, """{"error":"not_found"}"""))
        assertIs<SyncFailure.Protocol>(failure(200, """{"changes": "nope"}"""))
        assertIs<SyncFailure.Protocol>(failure(200, "not json"))
        // A 409 without the code isn't a resync.
        assertIs<SyncFailure.Protocol>(failure(409, """{"error":"other"}"""))
    }

    @Test
    fun theDailyLimitCarriesItsRetryTime() = runTest {
        suspend fun retryAt(body: String, headers: Map<String, String>) =
            assertIs<SyncFailure.RateLimited>(assertFailsWith<SyncFailure> { transport(Recorder(429, body, headers)).pull("0") }).retryAt

        val midnight = 1796515200000 // Sun, 06 Dec 2026 00:00:00 GMT
        // API.md's body.
        assertEquals(midnight, retryAt("""{"error":"d1_daily_limit","limit":"write","retry_at":$midnight}""", mapOf("Retry-After" to "Sun, 06 Dec 2026 00:00:00 GMT")))
        // Without retry_at: the Retry-After date, then seconds, then the next midnight by Date.
        assertEquals(midnight, retryAt("""{"error":"d1_daily_limit"}""", mapOf("Retry-After" to "Sun, 06 Dec 2026 00:00:00 GMT")))
        assertEquals(1796457052000 + 60_000, retryAt("{}", mapOf("Retry-After" to "60", "Date" to "Sat, 05 Dec 2026 07:50:52 GMT")))
        assertEquals(midnight, retryAt("{}", mapOf("Date" to "Sat, 05 Dec 2026 07:50:52 GMT")))
    }

    @Test
    fun contractBreachesAreProtocolErrors() = runTest {
        // Too few results for the batch.
        val one = Change("task", "r1", "title", "\"x\"", Hlc.decode(hlc))
        assertIs<SyncFailure.Protocol>(assertFailsWith<SyncFailure> { transport(Recorder(200, """{"results":[],"max_seq":1}""")).push(listOf(one)) })
        assertIs<SyncFailure.Protocol>(assertFailsWith<SyncFailure> { transport(Recorder(200, """{"results":["maybe"],"max_seq":1}""")).push(listOf(one)) })
        // A malformed stamp in a pull.
        val badHlc = """{"changes":[{"seq":1,"tbl":"task","row_id":"r","field":"title","value":"\"x\"","hlc":"nope"}],"next_seq":1,"more":false,"max_seq":1}"""
        assertIs<SyncFailure.Protocol>(assertFailsWith<SyncFailure> { transport(Recorder(200, badHlc)).pull("0") })
        // `more` without progress would loop forever.
        val stuck = """{"changes":[],"next_seq":7,"more":true,"max_seq":9}"""
        assertIs<SyncFailure.Protocol>(assertFailsWith<SyncFailure> { transport(Recorder(200, stuck)).pull("7") })
    }

    @Test
    fun aRequestThatGetsNoAnswerIsANetworkFailure() = runTest {
        val e = assertFailsWith<SyncFailure> { throwing(IllegalStateException("offline")).pull(null) }
        assertIs<SyncFailure.Network>(e)
        assertEquals(SyncErrorKind.NETWORK, e.kind)
    }

    @Test
    fun nextUtcMidnight() {
        assertEquals(1796515200000, CloudflareTransport.nextUtcMidnight(1796457052000))
        assertEquals(1796515200000 + 86_400_000, CloudflareTransport.nextUtcMidnight(1796515200000))
    }
}
