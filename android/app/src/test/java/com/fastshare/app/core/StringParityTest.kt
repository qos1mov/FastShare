package com.fastshare.app.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** values/ and values-uz/ must carry the same translatable keys with the same placeholders. */
class StringParityTest {
    private data class Entry(val translatable: Boolean, val body: String)

    private val entry = Regex("""<(string|plurals)\s+name="([^"]+)"([^>]*)>(.*?)</\1>""", RegexOption.DOT_MATCHES_ALL)
    private val placeholder = Regex("""%(\d+\$)?[sdf]""")

    private fun res(dir: String): File = listOf(
        File("src/main/res/$dir/strings.xml"),
        File("app/src/main/res/$dir/strings.xml")
    ).first { it.isFile }

    private fun parse(dir: String): Map<String, Entry> = entry.findAll(res(dir).readText()).associate { m ->
        m.groupValues[2] to Entry(!m.groupValues[3].contains("translatable=\"false\""), m.groupValues[4])
    }

    @Test
    fun uzbekHasExactlyTheTranslatableKeys() {
        val en = parse("values").filterValues { it.translatable }
        val uz = parse("values-uz")
        assertTrue("expected strings in values/", en.size > 50)
        assertEquals("missing in values-uz", emptySet<String>(), en.keys - uz.keys)
        assertEquals("extra in values-uz", emptySet<String>(), uz.keys - en.keys)
    }

    @Test
    fun placeholdersMatch() {
        val en = parse("values").filterValues { it.translatable }
        val uz = parse("values-uz")
        for ((key, e) in en) {
            val want = placeholder.findAll(e.body).map { it.value }.sorted().toList()
            val got = placeholder.findAll(uz.getValue(key).body).map { it.value }.sorted().toList()
            assertEquals(key, want, got)
        }
    }
}
