package com.backlog.app

import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject

/**
 * The Worker, in memory on this device: the parts of worker/API.md that a
 * phone uses. Everything up to the socket is the app's own.
 */
class TestWorker(private val token: String) : Dispatcher() {
    private val server = MockWebServer()

    /** The newest change for each field, by its key. */
    private val state = LinkedHashMap<String, JSONObject>()
    private var seq = 0
    private val requests = mutableListOf<String>()

    /** The devices that sent a request, by id: their name and when (6.1). */
    private val devices = LinkedHashMap<String, Pair<String?, Long>>()

    /** Answers every request with this status and error code instead. */
    @Volatile var failure: Pair<Int, String>? = null

    val url: String by lazy { "http://127.0.0.1:${server.port}" }

    fun start() = apply {
        server.dispatcher = this
        server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
    }

    fun stop() = server.close()

    @Synchronized fun paths(): List<String> = requests.toList()
    @Synchronized fun values(): List<String> = state.values.map { it.getString("value") }

    /** The rows the Worker holds, as `tbl/row_id`. */
    @Synchronized fun rowKeys(): Set<String> = state.values.mapTo(HashSet()) { "${it.getString("tbl")}/${it.getString("row_id")}" }

    @Synchronized override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.url.encodedPath
        requests += path
        failure?.let { (code, error) -> return answer(code, JSONObject().put("error", error)) }
        if (request.headers["Authorization"] != "Bearer $token") return answer(401, JSONObject().put("error", "unauthorized"))
        request.headers["X-BackLog-Device"]?.let { devices[it] = request.headers["X-BackLog-Device-Name"]?.let { name -> java.net.URLDecoder.decode(name, "UTF-8") } to System.currentTimeMillis() }
        return when (path) {
            "/v1/ping" -> answer(200, JSONObject().put("ok", true))
            "/v1/push" -> push(JSONObject(request.body!!.utf8()).getJSONArray("changes"))
            "/v1/pull" -> pull(request.url.queryParameter("since")?.toInt() ?: 0, request.url.queryParameter("limit")?.toInt() ?: 500)
            "/v1/devices" -> listDevices()
            "/v1/devices/forget" ->
                answer(200, JSONObject().put("forgotten", devices.remove(JSONObject(request.body!!.utf8()).getString("device_id")) != null))
            else -> answer(404, JSONObject().put("error", "not_found"))
        }
    }

    private fun push(changes: JSONArray): MockResponse {
        val results = JSONArray()
        for (i in 0 until changes.length()) {
            val change = changes.getJSONObject(i)
            val key = listOf("tbl", "row_id", "field").joinToString("/") { change.getString(it) }
            val newer = state[key]?.let { change.getString("hlc") > it.getString("hlc") } ?: true
            if (newer) state[key] = change.put("seq", ++seq)
            results.put(if (newer) "accepted" else "stale")
        }
        return answer(200, JSONObject().put("results", results).put("max_seq", seq))
    }

    private fun pull(since: Int, limit: Int): MockResponse {
        val rows = state.values.filter { it.getInt("seq") > since }.sortedBy { it.getInt("seq") }
        val page = rows.take(limit)
        val body = JSONObject()
            .put("changes", JSONArray(page))
            .put("next_seq", page.lastOrNull()?.getInt("seq") ?: since)
            .put("more", rows.size > limit)
            .put("max_seq", seq)
        return answer(200, body)
    }

    /** Every device as never having pulled: what Settings shows doesn't depend on it. */
    private fun listDevices(): MockResponse {
        val list = JSONArray()
        for ((id, seen) in devices) {
            list.put(JSONObject().put("device_id", id).put("name", seen.first ?: JSONObject.NULL).put("last_pull_seq", JSONObject.NULL).put("last_seen_at", seen.second))
        }
        return answer(200, JSONObject().put("devices", list).put("horizon", 0).put("purge_seq", 0))
    }

    private fun answer(code: Int, body: JSONObject) = MockResponse.Builder()
        .code(code)
        .addHeader("Content-Type", "application/json; charset=utf-8")
        .body(body.put("server_time", System.currentTimeMillis()).toString())
        .build()
}
