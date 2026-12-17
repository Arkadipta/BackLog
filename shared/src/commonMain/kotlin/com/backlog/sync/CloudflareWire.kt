package com.backlog.sync

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The Worker's JSON bodies (worker/API.md). Unknown fields are ignored both
 * ways, so either side can add fields later.
 */
internal object CloudflareWire {
    val json = Json {
        ignoreUnknownKeys = true
        // `base_hlc: null` goes out explicitly; API.md allows it or its absence.
        explicitNulls = true
        encodeDefaults = true
    }

    @Serializable
    data class PushChange(
        val tbl: String,
        @SerialName("row_id") val rowId: String,
        val field: String,
        val value: String,
        val hlc: String,
        @SerialName("base_hlc") val baseHlc: String? = null,
    )

    @Serializable
    data class PushRequest(val changes: List<PushChange>)

    @Serializable
    data class PushResponse(
        val results: List<String>,
        @SerialName("max_seq") val maxSeq: Long,
        @SerialName("server_time") val serverTime: Long? = null,
    )

    @Serializable
    data class PulledChange(
        val seq: Long,
        val tbl: String,
        @SerialName("row_id") val rowId: String,
        val field: String,
        val value: String,
        val hlc: String,
        @SerialName("base_hlc") val baseHlc: String? = null,
    )

    @Serializable
    data class PullResponse(
        val changes: List<PulledChange>,
        @SerialName("next_seq") val nextSeq: Long,
        val more: Boolean,
        @SerialName("max_seq") val maxSeq: Long,
        @SerialName("server_time") val serverTime: Long? = null,
    )

    @Serializable
    data class PingResponse(
        val ok: Boolean,
        @SerialName("server_time") val serverTime: Long? = null,
    )

    @Serializable
    data class RowRef(val tbl: String, @SerialName("row_id") val rowId: String)

    @Serializable
    data class PurgeGroup(
        val tbl: String,
        @SerialName("row_id") val rowId: String,
        @SerialName("deleted_hlc") val deletedHlc: String?,
        val with: List<RowRef>,
    )

    @Serializable
    data class PurgeRequest(val groups: List<PurgeGroup>)

    @Serializable
    data class PurgeResponse(
        val results: List<String>,
        @SerialName("purge_seq") val purgeSeq: Long,
        @SerialName("server_time") val serverTime: Long? = null,
    )

    @Serializable
    data class Device(
        @SerialName("device_id") val deviceId: String,
        val name: String? = null,
        @SerialName("last_pull_seq") val lastPullSeq: Long? = null,
        @SerialName("last_seen_at") val lastSeenAt: Long,
    )

    @Serializable
    data class DevicesResponse(
        val devices: List<Device>,
        val horizon: Long,
        @SerialName("purge_seq") val purgeSeq: Long,
        @SerialName("server_time") val serverTime: Long? = null,
    )

    @Serializable
    data class ForgetRequest(@SerialName("device_id") val deviceId: String)

    @Serializable
    data class ForgetResponse(
        val forgotten: Boolean,
        @SerialName("server_time") val serverTime: Long? = null,
    )

    @Serializable
    data class ErrorBody(
        val error: String,
        val message: String? = null,
        val limit: String? = null,
        @SerialName("retry_at") val retryAt: Long? = null,
        @SerialName("max_seq") val maxSeq: Long? = null,
        /** `resync_required` only: `replaced` or `purged` (6.1). */
        val reason: String? = null,
        @SerialName("purge_seq") val purgeSeq: Long? = null,
    )

    const val RESULT_ACCEPTED = "accepted"
    const val RESULT_STALE = "stale"
    const val RESULT_CLOCK_SKEW = "clock_skew"

    const val PURGE_PURGED = "purged"
    const val PURGE_KEPT = "kept"

    const val RESYNC_PURGED = "purged"
}
