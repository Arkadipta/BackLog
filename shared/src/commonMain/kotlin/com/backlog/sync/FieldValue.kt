package com.backlog.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * One synced field's value. SQLite columns here are TEXT or INTEGER, each
 * possibly NULL, so these three cases cover every field in [FieldRegistry].
 */
internal sealed interface FieldValue {
    data object Null : FieldValue

    data class Text(val value: String) : FieldValue

    data class Integer(val value: Long) : FieldValue

    /**
     * The value's JSON encoding, as stored in `change_log.value` and sent by
     * transports: a JSON string, a JSON integer, or `null`.
     */
    fun toJson(): String = when (this) {
        Null -> "null"
        is Text -> JsonPrimitive(value).toString()
        is Integer -> value.toString()
    }

    companion object {
        private val CANONICAL_INTEGER = Regex("-?(0|[1-9][0-9]*)")

        fun of(text: String?): FieldValue = if (text == null) Null else Text(text)

        fun of(number: Long?): FieldValue = if (number == null) Null else Integer(number)

        /**
         * Parses [toJson]'s output. Anything else (a malformed document, a
         * fraction, an exponent, a leading zero, a boolean, an array or an
         * object) gives null, and the caller falls back to the field's
         * default ([FieldSpec.coerce]).
         */
        fun fromJsonOrNull(json: String): FieldValue? {
            val element = try {
                Json.parseToJsonElement(json)
            } catch (_: IllegalArgumentException) {
                return null
            }
            return when {
                element is JsonNull -> Null
                element !is JsonPrimitive -> null
                element.isString -> Text(element.content)
                // Canonical integers only: longOrNull alone would also take "1e3".
                CANONICAL_INTEGER.matches(element.content) -> element.longOrNull?.let(::Integer)
                else -> null
            }
        }
    }
}
