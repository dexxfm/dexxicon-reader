package net.dexxicon.reader.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class EpubCoverPageTest {

    private fun page(body: String, head: String = "<title>Cover</title>") =
        """<?xml version="1.0" encoding="UTF-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head>$head</head><body>$body</body></html>"""

    @Test
    fun `an image-only cover page keeps to one column`() {
        val out = epubCoverAlone(page("""<div class="cover"><img src="cover.jpg" alt="The Lighthouse"/></div>"""))
        assertThat(out).isNotNull()
        assertThat(out).contains("column-count:1!important")
        // The rule goes at the end of the head, after the book's own styles.
        assertThat(out!!.indexOf("dexxicon-cover-alone")).isLessThan(out.indexOf("</head>"))
        assertThat(out.indexOf("dexxicon-cover-alone")).isGreaterThan(out.indexOf("<title>"))
    }

    @Test
    fun `an svg-wrapped cover counts, namespace prefixes and all`() {
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" viewBox="0 0 600 900">""" +
            """<svg:image width="600" height="900" xlink:href="cover.jpeg"/></svg>"""
        assertThat(epubCoverAlone(page(svg))).isNotNull()
        assertThat(epubCoverAlone(page("""<IMG SRC="c.jpg"/>""").replace("</head>", "</HEAD>"))).isNotNull()
    }

    @Test
    fun `a cover with its title on it is still a cover`() {
        assertThat(epubCoverAlone(page("""<h1>The Lighthouse</h1><p>A novel</p><img src="cover.jpg"/>"""))).isNotNull()
    }

    @Test
    fun `a chapter with a picture is not a cover`() {
        val prose = (1..6).joinToString("") { "<p>The rain had not stopped for three days, and the keeper counted the drops.</p>" }
        assertThat(epubCoverAlone(page("""<h2>Chapter 1</h2><img src="map.png"/>$prose"""))).isNull()
    }

    @Test
    fun `a title page without an image is left alone`() {
        assertThat(epubCoverAlone(page("<h1>The Lighthouse</h1><p>Test Author</p>"))).isNull()
    }

    @Test
    fun `long styles and scripts in the head don't count as text`() {
        val head = "<title>Cover</title><style>" + "body { margin: 0; padding: 0 } ".repeat(40) + "</style>"
        assertThat(epubCoverAlone(page("""<img src="cover.jpg"/>""", head))).isNotNull()
    }

    @Test
    fun `it is added once and never without a head`() {
        val once = epubCoverAlone(page("""<img src="cover.jpg"/>"""))!!
        assertThat(epubCoverAlone(once)).isNull()
        assertThat(epubCoverAlone("""<html><body><img src="cover.jpg"/></body></html>""")).isNull()
    }
}
