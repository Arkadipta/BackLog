package com.backlog.app.sync

import com.backlog.sync.SyncSecret
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import java.util.Locale

/**
 * D19's pairing link, `backlog://pair?u=<worker url>&k=<secret>`: what the
 * Mac's QR code holds. A Mac that syncs only through Syncthing leaves out
 * `u` (6.3): then [workerUrl] is null. Not a data class, so nothing prints
 * the secret.
 *
 * The app doesn't register the scheme with Android. Any web page could then
 * open a link that pairs the phone with a stranger's Worker.
 */
class PairingLink(val workerUrl: String?, val secret: SyncSecret) {
    companion object {
        /** Null unless [text] is a pairing link with a well-formed secret, and a usable address if it has one. */
        fun parse(text: String): PairingLink? {
            val uri = uri(text.trim()) ?: return null
            if (uri.scheme != "backlog" || uri.host != "pair") return null
            val values = uri.rawQuery.orEmpty().split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
            return try {
                PairingLink(
                    workerUrl = values["u"]?.let { normalizeWorkerAddress(URLDecoder.decode(it, "UTF-8")) ?: return null },
                    secret = SyncSecret.parse(values["k"] ?: return null),
                )
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}

/**
 * `https://host[:port]` with no path, by the Mac's rules (`WorkerAddress`), or
 * null. Plain `http` only to this device, for a `wrangler dev` Worker through
 * `adb reverse`; only debug builds may then connect.
 */
internal fun normalizeWorkerAddress(text: String): String? {
    val trimmed = text.trim()
    val uri = uri(if ("://" in trimmed) trimmed else "https://$trimmed") ?: return null
    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    if (uri.rawQuery != null || uri.rawFragment != null || uri.rawUserInfo != null) return null
    if (uri.rawPath.orEmpty() !in listOf("", "/")) return null
    val local = host == "localhost" || host == "127.0.0.1"
    if (scheme != "https" && !(scheme == "http" && local)) return null
    if ('.' !in host && !local) return null
    return "$scheme://$host" + if (uri.port >= 0) ":${uri.port}" else ""
}

private fun uri(text: String): URI? = try {
    URI(text)
} catch (_: URISyntaxException) {
    null
}
