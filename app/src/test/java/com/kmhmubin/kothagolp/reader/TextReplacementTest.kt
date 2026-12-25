package com.kmhmubin.kothagolp.reader

import com.kmhmubin.kothagolp.ui.screens.reader.logic.ChapterLoader
import org.junit.Assert.assertEquals
import org.junit.Test

class TextReplacementTest {
    @Test
    fun `replaces text but never tags or attributes`() {
        val html = """<p class="Lin">Lin Feng smiled.</p><p>Lin Feng left.</p>"""
        val out = ChapterLoader.applyReplacements(html, listOf("Lin Feng" to "Leo"))
        assertEquals("""<p class="Lin">Leo smiled.</p><p>Leo left.</p>""", out)
    }

    @Test
    fun `no rules returns input untouched`() {
        val html = "<p>a &amp; b</p>"
        assertEquals(html, ChapterLoader.applyReplacements(html, emptyList()))
        assertEquals(html, ChapterLoader.applyReplacements(html, listOf("" to "x")))
    }
}
