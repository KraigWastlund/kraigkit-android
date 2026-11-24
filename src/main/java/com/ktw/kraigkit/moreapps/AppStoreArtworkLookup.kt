package com.ktw.kraigkit.moreapps

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * iOS `AppStoreArtworkLookup`: Apple's public lookup JSON (`itunes.apple.com/lookup`), which iOS
 * KraigMoreApps reads for a row's live name, short description, icon, genre and rating. Google Play
 * has no public lookup, so on Android only entries that open the App Store fallback are looked up.
 */
object AppStoreArtworkLookup {
    fun lookupURL(appStoreId: String, country: String, language: String): String? {
        val id = numericID(appStoreId) ?: return null
        return "https://itunes.apple.com/lookup?id=$id&country=${countryCode(country)}&lang=${languageCode(language)}"
    }

    /** Disk and memory key. A locale change does not reuse another country's record. */
    fun cacheKey(appStoreId: String, country: String, language: String): String? {
        val id = numericID(appStoreId) ?: return null
        return "$id-${countryCode(country)}-${languageCode(language)}"
    }

    fun countryCode(raw: String?): String {
        val letters = raw.orEmpty().trim().lowercase().filter { it in 'a'..'z' }
        return if (letters.length == 2) letters else "us"
    }

    fun languageCode(raw: String?): String {
        val cleaned = raw.orEmpty().trim().lowercase().replace('-', '_').filter { it in 'a'..'z' || it == '_' }.trim('_')
        return cleaned.ifEmpty { "en_us" }
    }

    /** One lookup payload. A `resultCount` of 0 is a record with `found == false`, not a failure. */
    fun record(json: String): AppStoreLookupRecord? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        if (!root.has("results") && !root.has("resultCount")) return null
        val results = root.optJSONArray("results") ?: JSONArray()
        val count = if (root.has("resultCount")) root.optInt("resultCount", results.length()) else results.length()
        val first = if (count > 0) results.optJSONObject(0) else null
        if (first == null) return AppStoreLookupRecord(found = false)
        val short = tagline(first.optString("description", ""))
        return AppStoreLookupRecord(
            found = true,
            trackName = first.text("trackName"),
            tagline = short.ifEmpty { null },
            artworkURL = listOf("artworkUrl512", "artworkUrl100").firstNotNullOfOrNull { httpsURL(first.text(it)) },
            averageUserRating = first.number("averageUserRating"),
            userRatingCount = first.number("userRatingCount")?.toInt(),
            primaryGenreId = first.number("primaryGenreId")?.toInt(),
            primaryGenreName = first.text("primaryGenreName"),
        )
    }

    /** First sentence of the first line, then at most [limit] characters on a word boundary. */
    fun tagline(description: String, limit: Int = 90): String {
        val trimmed = description.trim()
        if (trimmed.isEmpty()) return ""
        val firstLine = trimmed.lines().firstOrNull { it.isNotBlank() } ?: trimmed
        return clip(firstSentence(firstLine), limit)
    }

    fun firstSentence(text: String): String {
        for (i in text.indices) {
            if (text[i] in ".!?" && (i + 1 == text.length || text[i + 1].isWhitespace())) {
                return text.substring(0, i + 1).trim()
            }
        }
        return text.trim()
    }

    fun clip(text: String, limit: Int): String {
        if (text.length <= limit || limit <= 0) return text
        val prefix = text.substring(0, limit)
        val space = prefix.lastIndexOf(' ')
        if (space > 0) {
            val word = text.substring(0, space).trim()
            if (word.isNotEmpty()) return "$word…"
        }
        return prefix.trim() + "…"
    }

    fun looksLikeImage(data: ByteArray): Boolean {
        fun starts(vararg b: Int) = data.size >= b.size && b.indices.all { data[it] == b[it].toByte() }
        if (starts(0xFF, 0xD8, 0xFF) || starts(0x89, 0x50, 0x4E, 0x47) || starts(0x47, 0x49, 0x46, 0x38)) return true
        return data.size >= 12 && starts(0x52, 0x49, 0x46, 0x46) &&
            data[8] == 0x57.toByte() && data[9] == 0x45.toByte() && data[10] == 0x42.toByte() && data[11] == 0x50.toByte()
    }

    fun numericID(raw: String): String? {
        var value = raw.trim()
        if (value.lowercase().startsWith("id")) {
            val rest = value.drop(2)
            if (rest.isNotEmpty() && rest.all { it in '0'..'9' }) value = rest
        }
        return value.takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }
    }

    private fun httpsURL(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        val uri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return null
        return trimmed.takeIf { uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrEmpty() }
    }

    private fun JSONObject.text(key: String): String? =
        (opt(key) as? String)?.trim()?.ifEmpty { null }

    private fun JSONObject.number(key: String): Double? = (opt(key) as? Number)?.toDouble()
}

data class AppStoreLookupRecord(
    val found: Boolean,
    val trackName: String? = null,
    val tagline: String? = null,
    val artworkURL: String? = null,
    val averageUserRating: Double? = null,
    val userRatingCount: Int? = null,
    val primaryGenreId: Int? = null,
    val primaryGenreName: String? = null,
)

/** iOS `MoreAppsLookupLocale`: country and language sent to the lookup. Part of the cache key. */
data class MoreAppsLookupLocale(val country: String, val language: String) {
    companion object {
        fun from(locale: Locale): MoreAppsLookupLocale {
            val country = AppStoreArtworkLookup.countryCode(locale.country)
            val code = locale.language.lowercase().ifEmpty { "en" }
            return MoreAppsLookupLocale(country, AppStoreArtworkLookup.languageCode("${code}_$country"))
        }

        val device: MoreAppsLookupLocale get() = from(Locale.getDefault())
    }
}
