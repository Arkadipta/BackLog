package com.backlog.time

import kotlinx.datetime.IllegalTimeZoneException
import kotlinx.datetime.TimeZone

/** The IANA zone [id], or null for one this device doesn't know (a synced value can be anything). */
internal fun timeZoneOrNull(id: String): TimeZone? = try {
    TimeZone.of(id)
} catch (_: IllegalTimeZoneException) {
    null
}
