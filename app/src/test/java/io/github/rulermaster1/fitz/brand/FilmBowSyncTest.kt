package io.github.rulermaster1.fitz.brand

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * res/values/fitz_bow.xml is the single source of the bow-tie geometry (DESIGN §13). The Film Kit cannot read
 * Android resources, so film.js mirrors the strings in `const BOW`; this test keeps the two identical.
 */
class FilmBowSyncTest {
    private fun file(rel: String) = listOf(File(rel), File("app/$rel")).first { it.exists() }

    @Test fun filmKitMirrorsBowGeometry() {
        val xml = file("src/main/res/values/fitz_bow.xml").readText()
        val js = file("src/main/assets/film/film.js").readText()
        val res = Regex("""<string name="bow_(\w+)"[^>]*>([^<]+)</string>""").findAll(xml).associate { it.groupValues[1] to it.groupValues[2].trim() }
        val keys = mapOf("wing_l" to "wingL", "wing_r" to "wingR", "shade_l" to "shadeL", "shade_r" to "shadeR",
            "crease_l" to "creaseL", "crease_r" to "creaseR", "knot" to "knot", "band" to "band")
        val bowBlock = Regex("""const BOW = \{(.*?)\};""", RegexOption.DOT_MATCHES_ALL).find(js)?.groupValues?.get(1)
        assertTrue("film.js has no const BOW", bowBlock != null)
        val jsMap = Regex("""(\w+): '([^']+)'""").findAll(bowBlock!!).associate { it.groupValues[1] to it.groupValues[2] }
        for ((r, j) in keys) assertEquals("film.js BOW.$j must equal @string/bow_$r", res[r], jsMap[j])
    }
}
