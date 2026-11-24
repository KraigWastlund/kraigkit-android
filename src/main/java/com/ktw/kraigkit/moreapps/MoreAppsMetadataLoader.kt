package com.ktw.kraigkit.moreapps

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/** Live store fields for one id (iOS `MoreAppsLiveMetadata`). [found] is false when the lookup had no results. */
data class MoreAppsLiveMetadata(
    val found: Boolean,
    val name: String? = null,
    val tagline: String? = null,
    val averageUserRating: Double? = null,
    val userRatingCount: Int? = null,
    val primaryGenreId: Int? = null,
    val primaryGenreName: String? = null,
)

class MoreAppsLoaded(val metadata: MoreAppsLiveMetadata, val image: ByteArray?)

/** One stored lookup and when it was fetched (epoch ms). */
class MoreAppsStoredRecord(val metadata: MoreAppsLiveMetadata, val image: ByteArray?, val fetchedAtMs: Long)

interface MoreAppsCacheStore {
    fun read(key: String): MoreAppsStoredRecord?
    fun write(key: String, record: MoreAppsStoredRecord)
}

class InMemoryMoreAppsCacheStore : MoreAppsCacheStore {
    private val map = ConcurrentHashMap<String, MoreAppsStoredRecord>()
    override fun read(key: String) = map[key]
    override fun write(key: String, record: MoreAppsStoredRecord) { map[key] = record }
}

/** iOS's disk cache: `<dir>/<key>.json` and `<key>.img`, with a memory layer in front. */
class FileMoreAppsCacheStore(private val directory: File) : MoreAppsCacheStore {
    private val memory = InMemoryMoreAppsCacheStore()

    override fun read(key: String): MoreAppsStoredRecord? {
        memory.read(key)?.let { return it }
        val json = runCatching { JSONObject(File(directory, "$key.json").readText()) }.getOrNull() ?: return null
        fun JSONObject.str(k: String) = if (isNull(k)) null else optString(k).ifEmpty { null }
        fun JSONObject.num(k: String) = if (isNull(k) || !has(k)) null else (opt(k) as? Number)?.toDouble()
        val metadata = MoreAppsLiveMetadata(
            found = json.optBoolean("found"),
            name = json.str("name"),
            tagline = json.str("tagline"),
            averageUserRating = json.num("averageUserRating"),
            userRatingCount = json.num("userRatingCount")?.toInt(),
            primaryGenreId = json.num("primaryGenreId")?.toInt(),
            primaryGenreName = json.str("primaryGenreName"),
        )
        val image = runCatching { File(directory, "$key.img").readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() }
        return MoreAppsStoredRecord(metadata, image, json.optLong("fetchedAt")).also { memory.write(key, it) }
    }

    override fun write(key: String, record: MoreAppsStoredRecord) {
        memory.write(key, record)
        runCatching {
            directory.mkdirs()
            val m = record.metadata
            val json = JSONObject()
                .put("found", m.found)
                .put("name", m.name)
                .put("tagline", m.tagline)
                .put("averageUserRating", m.averageUserRating)
                .put("userRatingCount", m.userRatingCount)
                .put("primaryGenreId", m.primaryGenreId)
                .put("primaryGenreName", m.primaryGenreName)
                .put("fetchedAt", record.fetchedAtMs)
            File(directory, "$key.json").writeText(json.toString())
            val img = File(directory, "$key.img")
            if (record.image != null && record.image.isNotEmpty()) img.writeBytes(record.image) else img.delete()
        }
    }
}

/**
 * iOS `MoreAppsMetadataLoader`: looks up an App Store listing and keeps the record, plus its icon,
 * for a day ([REFRESH_INTERVAL_MS]). A failed fetch keeps the last record; with no record the row
 * keeps the host's supplied fields. Blocking: call [load] off the main thread.
 */
class MoreAppsMetadataLoader(
    private val store: MoreAppsCacheStore,
    private val now: () -> Long = System::currentTimeMillis,
    private val maxAgeMs: Long = REFRESH_INTERVAL_MS,
    private val fetch: (String) -> ByteArray? = ::httpsGet,
) {
    /** Any cached record for this id and locale, even a stale one. No network. */
    fun cached(appStoreId: String, locale: MoreAppsLookupLocale): MoreAppsLoaded? {
        val key = AppStoreArtworkLookup.cacheKey(appStoreId, locale.country, locale.language) ?: return null
        return store.read(key)?.let { MoreAppsLoaded(it.metadata, it.image) }
    }

    fun load(appStoreId: String, locale: MoreAppsLookupLocale): MoreAppsLoaded? {
        val key = AppStoreArtworkLookup.cacheKey(appStoreId, locale.country, locale.language) ?: return null
        val stored = store.read(key)
        if (stored != null && !needsRefresh(stored.fetchedAtMs, now(), maxAgeMs)) {
            return MoreAppsLoaded(stored.metadata, stored.image)
        }
        val fallback = stored?.let { MoreAppsLoaded(it.metadata, it.image) }
        val url = AppStoreArtworkLookup.lookupURL(appStoreId, locale.country, locale.language) ?: return fallback
        val payload = runCatching { fetch(url) }.getOrNull() ?: return fallback
        val parsed = AppStoreArtworkLookup.record(payload.toString(Charsets.UTF_8)) ?: return fallback
        val image = parsed.artworkURL?.takeIf { parsed.found }
            ?.let { runCatching { fetch(it) }.getOrNull() }
            ?.takeIf(AppStoreArtworkLookup::looksLikeImage)
        val metadata = MoreAppsLiveMetadata(
            found = parsed.found,
            name = parsed.trackName,
            tagline = parsed.tagline,
            averageUserRating = parsed.averageUserRating,
            userRatingCount = parsed.userRatingCount,
            primaryGenreId = parsed.primaryGenreId,
            primaryGenreName = parsed.primaryGenreName,
        )
        store.write(key, MoreAppsStoredRecord(metadata, image, now()))
        return MoreAppsLoaded(metadata, image)
    }

    companion object {
        const val REFRESH_INTERVAL_MS: Long = 24L * 60 * 60 * 1000

        /** True when the last successful fetch is missing or at least [maxAgeMs] old. */
        fun needsRefresh(fetchedAtMs: Long?, nowMs: Long, maxAgeMs: Long = REFRESH_INTERVAL_MS): Boolean =
            fetchedAtMs == null || nowMs - fetchedAtMs >= maxOf(maxAgeMs, 0)

        /** HTTPS GET; null on any failure or a non-2xx / empty response. */
        fun httpsGet(url: String): ByteArray? {
            if (!url.startsWith("https://", ignoreCase = true)) return null
            val connection = URL(url).openConnection() as HttpURLConnection
            return try {
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                if (connection.responseCode !in 200..299) null
                else connection.inputStream.use { it.readBytes() }.takeIf { it.isNotEmpty() }
            } catch (_: Exception) {
                null
            } finally {
                connection.disconnect()
            }
        }
    }
}
