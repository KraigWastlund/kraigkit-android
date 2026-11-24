package com.ktw.kraigkit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * [A21]: the kit's own generic strings (What's New chrome, More Apps, feedback confirmations) ship in
 * English plus the 10 languages, with the iOS KraigKit text and the iOS translations, and never name
 * a host app (the host passes its own name and copy).
 */
class KitStringsTest {
    private val names = setOf(
        "kraigkit_whatsnew_title",
        "kraigkit_moreapps_title", "kraigkit_moreapps_open", "kraigkit_moreapps_view", "kraigkit_moreapps_none",
        "kraigkit_genre_games", "kraigkit_genre_entertainment", "kraigkit_genre_health_fitness",
        "kraigkit_genre_lifestyle", "kraigkit_genre_music", "kraigkit_genre_navigation",
        "kraigkit_genre_productivity", "kraigkit_genre_sports", "kraigkit_genre_travel", "kraigkit_genre_utilities",
        "kraigkit_feedback_sent", "kraigkit_feedback_error_code",
    )

    @Test
    fun everyLanguageHasEveryKitString() {
        assertEquals(11, folders.size)
        for (folder in folders) {
            val s = strings(folder)
            assertEquals(folder, names, s.keys)
            assertTrue(folder, s.values.all { it.isNotBlank() })
            assertTrue(folder, s.getValue("kraigkit_feedback_error_code").contains("%1\$s"))
        }
    }

    @Test
    fun englishIsTheIosKitCopy() {
        val en = strings("values")
        assertEquals("What's New", en["kraigkit_whatsnew_title"])
        assertEquals("More Apps", en["kraigkit_moreapps_title"])
        assertEquals("No other apps", en["kraigkit_moreapps_none"])
        assertEquals("Health & Fitness", en["kraigkit_genre_health_fitness"])
        assertEquals("Thanks! Feedback sent.", en["kraigkit_feedback_sent"])
        assertEquals("Error code: %1\$s", en["kraigkit_feedback_error_code"])
    }

    @Test
    fun translationsMatchIos() {
        assertEquals("Was ist neu", strings("values-de")["kraigkit_whatsnew_title"])
        assertEquals("新機能", strings("values-ja")["kraigkit_whatsnew_title"])
        assertEquals("Plus d’apps", strings("values-fr")["kraigkit_moreapps_title"])
        assertEquals("工具程式", strings("values-b+zh+Hant")["kraigkit_genre_utilities"])
        assertEquals("Código do erro: %1\$s", strings("values-pt-rBR")["kraigkit_feedback_error_code"])
        assertEquals("Спасибо! Отзыв отправлен.", strings("values-ru")["kraigkit_feedback_sent"])
    }

    @Test
    fun kitResourcesNeverDefaultToAHostName() {
        val res = File("src/main/res")
        assertTrue(res.isDirectory)
        val offenders = res.walkTopDown().filter { it.isFile }
            .filter { f -> f.readText().let { it.contains("Boing...") || it.contains("Boing", ignoreCase = true) } }
            .toList()
        assertTrue("host name in kit resources: $offenders", offenders.isEmpty())
        // No launcher / app name in the kit: the host owns its display name.
        for (folder in folders) assertFalse(folder, strings(folder).containsKey("app_name"))
    }

    @Test
    fun whatsNewViewDefaultsToTheKitTitle() {
        val view = File("src/main/java/com/ktw/kraigkit/whatsnew/WhatsNewView.kt").readText()
        assertTrue(view.contains("title: String = stringResource(R.string.kraigkit_whatsnew_title)"))
    }

    companion object {
        val folders = listOf(
            "values", "values-es", "values-pt-rBR", "values-fr", "values-de", "values-it",
            "values-ja", "values-ko", "values-b+zh+Hans", "values-b+zh+Hant", "values-ru",
        )

        fun strings(folder: String): Map<String, String> {
            val file = File("src/main/res/$folder/strings_kraigkit.xml")
            assertTrue("missing ${file.path}", file.exists())
            val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
            return (0 until nodes.length).associate { i ->
                val node = nodes.item(i)
                node.attributes.getNamedItem("name").nodeValue to node.textContent.replace("\\'", "'")
            }
        }
    }
}
