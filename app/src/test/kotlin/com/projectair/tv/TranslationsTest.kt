package com.projectair.tv

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Every text shown to the user must exist in all seven languages, with the
 * same placeholders: a missing key falls back to English on the projector,
 * and a missing placeholder crashes the screen that formats it.
 */
class TranslationsTest {

    private val resDir = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }

    private val languages = listOf("pl", "de", "fr", "es", "it", "nl")

    @Test
    fun `every language has exactly the English keys`() {
        val english = strings("values").keys
        for (language in languages) {
            val translated = strings("values-$language").keys
            assertEquals("missing in values-$language", emptySet<String>(), english - translated)
            assertEquals("not in English but in values-$language", emptySet<String>(), translated - english)
        }
    }

    @Test
    fun `every translation has the English placeholders`() {
        val english = strings("values")
        for (language in languages) {
            for ((key, text) in strings("values-$language")) {
                val expected = placeholders(english[key] ?: continue)
                assertEquals("placeholders of $key in values-$language", expected, placeholders(text))
            }
        }
    }

    @Test
    fun `placeholders are found`() {
        assertEquals(listOf("%1\$d", "%2\$s"), placeholders("a %2\$s b %1\$d c 100%%"))
        assertTrue(placeholders("no placeholder").isEmpty())
    }

    /** Translatable strings of one resource directory, by name. */
    private fun strings(dir: String): Map<String, String> {
        val file = File(resDir, "$dir/strings.xml")
        assertTrue("$file exists", file.isFile)
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = document.getElementsByTagName("string")
        val result = LinkedHashMap<String, String>()
        for (i in 0 until nodes.length) {
            val element = nodes.item(i) as Element
            if (element.getAttribute("translatable") == "false") continue
            result[element.getAttribute("name")] = element.textContent
        }
        return result
    }

    private fun placeholders(text: String): List<String> =
        PLACEHOLDER.findAll(text.replace("%%", "")).map { it.value }.sorted().toList()

    private companion object {
        val PLACEHOLDER = Regex("%(\\d+\\$)?[-#+ 0,(]*\\d*(\\.\\d+)?[a-zA-Z]")
    }
}
