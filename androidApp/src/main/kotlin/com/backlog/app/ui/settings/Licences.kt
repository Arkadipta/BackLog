package com.backlog.app.ui.settings

import android.content.res.Resources
import com.backlog.app.R
import org.json.JSONArray
import org.json.JSONObject

/** A licence, with its [text], or only a [url] for terms that are published online. */
data class Licence(val name: String, val url: String?, val text: String?)

/** Third-party code in the app. [inGoogles] is code inside Google's own libraries. */
data class Library(
    val id: String,
    val name: String,
    val version: String?,
    val description: String?,
    val website: String?,
    val licences: List<Licence>,
    val inGoogles: Boolean,
)

/** The two lists that the build writes (androidApp/build.gradle.kts, 8.6). */
fun Resources.libraries(): List<Library> =
    parseLibraries(raw(R.raw.aboutlibraries), inGoogles = false) + parseLibraries(raw(R.raw.google_notices), inGoogles = true)

private fun Resources.raw(id: Int) = openRawResource(id).bufferedReader().use { it.readText() }

internal fun parseLibraries(json: String, inGoogles: Boolean): List<Library> {
    val root = JSONObject(json)
    val licences = root.getJSONObject("licenses").let { all ->
        all.keys().asSequence().associateWith { key ->
            val licence = all.getJSONObject(key)
            Licence(licence.getString("name"), licence.text("url"), licence.text("content"))
        }
    }
    return root.getJSONArray("libraries").objects().map { library ->
        val own = library.getJSONArray("licenses").let { ids -> (0 until ids.length()).map { licences.getValue(ids.getString(it)) } }
        Library(
            id = library.getString("uniqueId"),
            name = library.text("name") ?: library.getString("uniqueId"),
            version = library.text("artifactVersion"),
            description = library.text("description"),
            website = library.text("website"),
            // A library with its own text in licences/ also keeps its POM's licence, which has none.
            licences = own.filter { it.text != null }.ifEmpty { own },
            inGoogles = inGoogles,
        )
    }.sortedBy { it.name.lowercase() }
}

private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

private fun JSONObject.text(key: String) = if (isNull(key)) null else getString(key).trim('\n').ifBlank { null }

/**
 * A licence's paragraphs, for a narrow screen. Their texts are wrapped at
 * about 80 columns, so a long line runs on into the next. A short one ends
 * where it did, as a heading or an address does. Spaces that justify a line go.
 */
internal fun String.paragraphs(): List<String> =
    replace("\r\n", "\n").split(Regex("\n[ \t]*\n")).map { paragraph ->
        val lines = paragraph.lines().map { it.trim().replace(SPACES, " ") }.filter { it.isNotEmpty() }
        buildString {
            lines.forEachIndexed { index, line ->
                append(line)
                if (index < lines.lastIndex) append(if (line.length < SHORT_LINE || line.endsWith("==")) '\n' else ' ')
            }
        }
    }.filter { it.isNotEmpty() }

private const val SHORT_LINE = 50
private val SPACES = Regex(" {2,}")
