package com.ktw.kraigkit.moreapps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Locale

/** [A29] live store metadata: the iTunes lookup parse and the day-long cache (fake clock). */
class MoreAppsMetadataLoaderTest {
    @get:Rule val temp = TemporaryFolder()

    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0, 0, 0, 0, 0, 0, 0, 0)
    private val locale = MoreAppsLookupLocale(country = "us", language = "en_us")
    private val lookupJson = """
        {"resultCount":1,"results":[{"trackName":"Dummy Live","description":"First sentence here. Second one.\nMore",
        "artworkUrl512":"https://example.com/icon.png","averageUserRating":4.7,"userRatingCount":12,
        "primaryGenreId":6014,"primaryGenreName":"Games"}]}
    """.trimIndent()

    private class Fetcher(val responses: Map<String, ByteArray?>) : (String) -> ByteArray? {
        val calls = mutableListOf<String>()
        override fun invoke(url: String): ByteArray? {
            calls += url
            return responses.entries.firstOrNull { url.startsWith(it.key) }?.value
        }
    }

    private fun fetcher() = Fetcher(mapOf("https://itunes.apple.com/lookup" to lookupJson.toByteArray(), "https://example.com/icon.png" to png))

    @Test
    fun lookupUrlAndCacheKey() {
        assertEquals("https://itunes.apple.com/lookup?id=123&country=de&lang=de_de", AppStoreArtworkLookup.lookupURL("id123", "DE", "de-DE"))
        assertNull(AppStoreArtworkLookup.lookupURL("abc", "us", "en"))
        assertEquals("123-us-en_us", AppStoreArtworkLookup.cacheKey("123", "us", "en_us"))
        val fromLocale = MoreAppsLookupLocale.from(Locale.forLanguageTag("pt-BR"))
        assertEquals("br", fromLocale.country)
        assertEquals("pt_br", fromLocale.language)
        assertEquals("us", MoreAppsLookupLocale.from(Locale.forLanguageTag("en")).country)
    }

    @Test
    fun parsesTheLookupRecord() {
        val record = AppStoreArtworkLookup.record(lookupJson)!!
        assertTrue(record.found)
        assertEquals("Dummy Live", record.trackName)
        assertEquals("First sentence here.", record.tagline)
        assertEquals("https://example.com/icon.png", record.artworkURL)
        assertEquals(4.7, record.averageUserRating!!, 1e-9)
        assertEquals(12, record.userRatingCount)
        assertEquals(6014, record.primaryGenreId)
        assertFalse(AppStoreArtworkLookup.record("""{"resultCount":0,"results":[]}""")!!.found)
        assertNull(AppStoreArtworkLookup.record("not json"))
        assertNull(AppStoreArtworkLookup.record("{}"))
    }

    @Test
    fun taglineIsTheFirstSentenceClipped() {
        assertEquals("Hello world.", AppStoreArtworkLookup.tagline("Hello world. Bye."))
        assertEquals("v1.2 is out!", AppStoreArtworkLookup.tagline("v1.2 is out! Yes"))
        assertEquals("aaa bbb…", AppStoreArtworkLookup.tagline("aaa bbb ccc", limit = 9))
    }

    @Test
    fun secondLoadWithin24HoursDoesNotRefetchAndAfter24HoursItDoes() {
        var now = 1_000_000L
        val fetch = fetcher()
        val loader = MoreAppsMetadataLoader(InMemoryMoreAppsCacheStore(), now = { now }, fetch = fetch)

        val first = loader.load("123", locale)!!
        assertEquals("Dummy Live", first.metadata.name)
        assertTrue(first.image!!.contentEquals(png))
        assertEquals(2, fetch.calls.size) // lookup + icon

        now += MoreAppsMetadataLoader.REFRESH_INTERVAL_MS - 1
        assertEquals(first.metadata, loader.load("123", locale)!!.metadata)
        assertEquals(2, fetch.calls.size)

        now += 1
        loader.load("123", locale)
        assertEquals(4, fetch.calls.size)
    }

    @Test
    fun failedFetchKeepsTheOldRecordAndNoRecordMeansFallback() {
        var now = 0L
        var online = true
        val good = fetcher()
        val loader = MoreAppsMetadataLoader(InMemoryMoreAppsCacheStore(), now = { now }, fetch = { if (online) good(it) else null })
        assertNull(loader.cached("123", locale))
        loader.load("123", locale)
        online = false
        now += MoreAppsMetadataLoader.REFRESH_INTERVAL_MS * 3
        assertEquals("Dummy Live", loader.load("123", locale)?.metadata?.name)
        // Never fetched and offline: nothing live, the row keeps the supplied fields.
        assertNull(loader.load("456", locale))
        assertNull(loader.load("not-a-number", locale))
    }

    @Test
    fun nonImageIconIsDropped() {
        val fetch = Fetcher(mapOf("https://itunes.apple.com/lookup" to lookupJson.toByteArray(), "https://example.com/icon.png" to "<html>".toByteArray()))
        val loaded = MoreAppsMetadataLoader(InMemoryMoreAppsCacheStore(), now = { 0L }, fetch = fetch).load("123", locale)!!
        assertNull(loaded.image)
        assertTrue(loaded.metadata.found)
    }

    @Test
    fun diskCacheSurvivesANewLoader() {
        var now = 5_000L
        val dir = temp.newFolder("moreapps")
        val fetch = fetcher()
        MoreAppsMetadataLoader(FileMoreAppsCacheStore(dir), now = { now }, fetch = fetch).load("123", locale)
        now += 60_000
        val fresh = MoreAppsMetadataLoader(FileMoreAppsCacheStore(dir), now = { now }, fetch = fetch)
        val warm = fresh.cached("123", locale)
        assertNotNull(warm)
        assertEquals(MoreAppsLiveMetadata(true, "Dummy Live", "First sentence here.", 4.7, 12, 6014, "Games"), warm!!.metadata)
        assertTrue(warm.image!!.contentEquals(png))
        fresh.load("123", locale)
        assertEquals(2, fetch.calls.size)
    }
}
