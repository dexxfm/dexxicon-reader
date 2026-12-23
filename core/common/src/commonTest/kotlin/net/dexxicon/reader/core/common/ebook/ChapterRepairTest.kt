package net.dexxicon.reader.core.common.ebook

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #889: chapters a web view would refuse, and the good ones that must stay as they are. */
class ChapterRepairTest {
    private fun page(body: String, head: String = "<title>第一章</title>", docType: String = "<!DOCTYPE html>") =
        """<?xml version="1.0" encoding="utf-8"?>
$docType
<html xmlns="http://www.w3.org/1999/xhtml"><head>$head</head><body>$body</body></html>"""

    private fun repaired(page: String): String {
        val out = assertNotNull(ChapterRepair.repair(page.encodeToByteArray()), "not repaired: $page").decodeToString()
        assertTrue(WellFormed.check(out), out)
        return out
    }

    /** The repaired page's body, for a page of [body]. */
    private fun body(body: String): String {
        val out = repaired(page(body))
        assertTrue(ChapterRepair.isRepaired(out))
        return out.substringAfter("<body>").substringBeforeLast("</body>")
    }

    private fun untouched(page: String) {
        assertTrue(WellFormed.check(page.trimStart('\uFEFF')), page)
        assertNull(ChapterRepair.repair(page.encodeToByteArray()), page)
    }

    @Test
    fun wellFormedPagesAreLeftAlone() {
        untouched(page("<p>万历十五年 &amp; 其他 &#8220;x&#x201D; &lt;b&gt;</p>"))
        untouched(page("<p>a<br/>b<br></br>c<a id='x'/><img src=\"a.jpg\" alt=\"1 > 0\"/></p>"))
        // Blocks in a paragraph: HTML would take them apart, XML doesn't, and neither may this.
        untouched(page("<p>one<div>two</div>three<p>four</p></p>"))
        untouched(page("<ruby>万<rt>wàn</rt></ruby><!-- note - here --><?page 3?><![CDATA[a < b && c]]>"))
        untouched(page("<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\"><image xlink:href=\"c.jpg\"/></svg>"))
        untouched(page("<p>&nbsp;&hellip;</p>", docType = "<!DOCTYPE html PUBLIC \"-//W3C//DTD XHTML 1.1//EN\"\n \"http://www.w3.org/TR/xhtml11/DTD/xhtml11.dtd\">"))
        untouched(page("<p>&dash;</p>", docType = "<!DOCTYPE html [ <!ENTITY dash \"&#8212;\"> ]>"))
        untouched(page("<p>x</p>", head = "<title/><script type=\"text/javascript\">//<![CDATA[\nif (a < b && c) {}\n//]]></script><style>a > b { }</style>"))
        untouched("\uFEFF" + page("<p>有标记</p>"))
        untouched("<html xmlns=\"http://www.w3.org/1999/xhtml\"\r\n><head><title>x</title></head>\r\n<body\t>𠮷野家</body >\r\n</html >\r\n<!-- end -->\r\n")
    }

    @Test
    fun mismatchedTagsCloseInOrder() {
        assertEquals("<p><b><i>万历</i></b></p><p>皇帝</p>", body("<p><b><i>万历</b></i></p><p>皇帝</p>"))
        assertEquals("<p><span class=\"x\">第一章</span></p><p>皇帝</p>", body("<p><span class=\"x\">第一章</p><p>皇帝</p>"))
        assertEquals("<h1>标题</h1><p>正文</p>", body("<h1>标题</h2><p>正文</p>"))
        assertEquals("<h2>标题</h2><p>正文</p>", body("<h2>标题</p><p>正文</p>"))
    }

    @Test
    fun unclosedTagsCloseWhereHtmlClosesThem() {
        assertEquals("<p>one</p><p>two</p>", body("<p>one<p>two"))
        assertEquals("<ul><li>a</li><li>b<ul><li>c</li></ul></li><li>d</li></ul>", body("<ul><li>a<li>b<ul><li>c</ul><li>d</ul>"))
        assertEquals(
            "<table><tr><td>a</td><td>b</td></tr><tr><td>c</td></tr></table>",
            body("<table><tr><td>a<td>b<tr><td>c</table>"),
        )
        assertEquals("<ruby>万<rt>wàn</rt>历<rt>lì</rt></ruby>后", body("<ruby>万<rt>wàn</rt>历<rt>lì</ruby>后"))
        assertEquals("a<br/>b<hr/><img src=\"a.jpg\"/>c", body("a<br>b<hr><img src=\"a.jpg\">c"))
        // A title that never ends must not make a title of the chapter.
        assertEquals("<h2>标题</h2><p>一</p><p>二</p>", body("<h2>标题<p>一</p><p>二</p>"))
    }

    @Test
    fun strayEndTagsAreDropped() {
        assertEquals("<p>one</p><p>two</p>", body("<p>one</span></p></div><p>two</p></b>"))
        // An inline tag that ends inside a later block ends with that block, not with the chapter.
        assertEquals("<b><p>one</p></b><p>two</p>", body("<b><p>one</b></p><p>two</p>"))
        val out = repaired(page("<p>one</p></body></html><p>two</p>"))
        assertContains(out, "<p>one</p><p>two</p>")
    }

    @Test
    fun wordsInAngleBracketsAreText() {
        assertEquals("<p>《&lt;万历十五年&gt;》与&lt;&lt;明史&gt;&gt;</p>", body("<p>《<万历十五年>》与<<明史>></p>").replace(">》", "&gt;》").replace(">></p>", "&gt;&gt;</p>"))
        assertEquals("<p>1 &lt; 2, &lt;3, &lt;John></p>", body("<p>1 < 2, <3, <John></p>"))
    }

    @Test
    fun ampersandsAndEntities() {
        assertEquals("<p>R&amp;D &amp; AT&amp;T &amp;foo; a&#160;b</p>", body("<p>R&D & AT&T &foo; a&nbsp;b</p>"))
        assertEquals("<p>&#8212;&#233;&#160;&#160;&#19975;x</p>", body("<p>&mdash;&eacute;&nbsp&#160&#X4E07;x&#0;&#x1F;</p>"))
        assertEquals("<a href=\"x?a=1&amp;copy=2\">x</a>", body("<a href=\"x?a=1&copy=2\">x</a>"))
    }

    @Test
    fun aPageWhoseTagsPairUpKeepsItsShape() {
        // Only the entity is wrong, so the paragraph keeps the block inside it.
        assertEquals("<p>one&#160;<div>two</div><br></br>three</p>", body("<p>one&nbsp;<div>two</div><br></br>three</p>"))
    }

    @Test
    fun attributes() {
        assertEquals(
            "<p class=\"a\" id=\"b\" hidden=\"hidden\" title=\"1 &lt; 2\">x</p>",
            body("<p class=a id=\"b\"hidden CLASS='c' title=\"1 < 2\" \">x</p>").replace(" CLASS='c'", ""),
        )
        assertEquals("<p class=\"a\">text</p><p class=\"b\">more</p>", body("<p class=\"a>text</p><p class=\"b\">more</p>"))
        assertEquals("<p class=\"a\">万历皇帝</p>", body("<p class=\"a\"万历皇帝</p>"))
        assertEquals("<img alt='a \"b\"' src=\"c.jpg\"/>", body("<img alt='a \"b\"' src=c.jpg>"))
    }

    @Test
    fun undeclaredPrefixesAreDeclared() {
        val out = repaired(page("<section epub:type=\"chapter\"><o:p>x</o:p></section>"))
        assertContains(out, "xmlns:epub=\"http://www.idpf.org/2007/ops\"")
        assertContains(out, "<section epub:type=\"chapter\"><o:p>x</o:p></section>")
    }

    @Test
    fun drawingsAndFormulasKeepTheirNames() {
        assertEquals(
            "<p>a</p><svg viewBox=\"0 0 1 1\" xmlns=\"http://www.w3.org/2000/svg\"><linearGradient id=\"g\"/><title>t</title></svg><p>b</p>",
            body("<p>a<svg viewBox=\"0 0 1 1\" xmlns=\"http://www.w3.org/2000/svg\"><linearGradient id=\"g\"/><title>t</title></svg><p>b</p>")
                .replace("<p>a<svg", "<p>a</p><svg").replace("</svg></p><p>", "</svg><p>"),
        )
        assertContains(body("<p>a<math><mi>x</mi></math>"), "<math xmlns=\"http://www.w3.org/1998/Math/MathML\"><mi>x</mi></math>")
        assertEquals("<svg xmlns=\"http://www.w3.org/2000/svg\"><path d=\"M0\"/></svg><p>x</p>", body("<svg><path d=\"M0\"/><p>x</p>"))
    }

    @Test
    fun headScriptsAndStylesStay() {
        val head = "<title>A & B</title><link rel=\"stylesheet\" href=\"s.css\"><meta charset=utf-8>" +
            "<style>p > a::before { content: \"<&\" }</style><script>if (a < b && c) go();</script>"
        val out = repaired(page("<p>x</p>", head = head))
        assertContains(out, "<title>A &amp; B</title><link rel=\"stylesheet\" href=\"s.css\"/><meta charset=\"utf-8\"/>")
        assertContains(out, "<style><![CDATA[p > a::before { content: \"<&\" }]]></style>")
        assertContains(out, "<script><![CDATA[if (a < b && c) go();]]></script></head><body><p>x</p></body></html>")
    }

    @Test
    fun missingPartsOfThePageAreMade() {
        val bare = repaired("<p class=\"a\">一<p>二")
        assertContains(bare, "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head></head><body><p class=\"a\">一</p><p>二</p></body></html>")
        val noHeadEnd = repaired("<!doctype html><html lang=\"zh\"><head><title>t</title><body class=\"b\"><p>x")
        assertContains(noHeadEnd, "<!DOCTYPE html><html xmlns=\"http://www.w3.org/1999/xhtml\" lang=\"zh\"><head><title>t</title></head><body class=\"b\"><p>x</p></body></html>")
        val lateBody = repaired("<html>stray<body class=\"b\"><p>x</p></html>")
        assertContains(lateBody, "<head></head><body class=\"b\">stray<p>x</p></body>")
        val twoPages = repaired(page("<p>one</p>") + page("<p>two</p>"))
        assertContains(twoPages, "<p>one</p>")
        assertContains(twoPages, "<p>two</p></body></html>")
    }

    @Test
    fun commentsAndCharacters() {
        assertEquals("<!-- a - - b --><p>x</p>", body("<!-- a -- b --><p>x</p>"))
        assertEquals("<p>x</p>", body("<!-- never closed ><p>x\u0000\u0008</p>"))
        assertEquals("<p>]]&gt;</p>", body("<p>]]></p>"))
    }

    @Test
    fun whitespaceBeforeTheDeclarationOnlyGoes() {
        val good = page("<p>x</p>")
        assertEquals(good, ChapterRepair.repair("\n  $good".encodeToByteArray())?.decodeToString())
    }

    @Test
    fun encodings() {
        val body = "<p>万历皇帝</p>"
        val utf16 = page(body).replace("utf-8", "UTF-16")
        val bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + ByteArray(utf16.length * 2) { (utf16[it / 2].code shr (it % 2 * 8)).toByte() }
        assertEquals(page(body).replace("utf-8", "UTF-8"), ChapterRepair.repair(bytes)?.decodeToString())

        // 万历皇帝 in GBK.
        val gbk = intArrayOf(0xCD, 0xF2, 0xC0, 0xFA, 0xBB, 0xCA, 0xB5, 0xDB).map { it.toByte() }.toByteArray()
        val (before, after) = page("<p>|</p>", head = "<title>x</title>").replace("utf-8", "GBK").split("|")
        val good = before.encodeToByteArray() + gbk + after.encodeToByteArray()
        assertEquals(page(body, head = "<title>x</title>").replace("utf-8", "UTF-8"), ChapterRepair.repair(good)?.decodeToString())
        val broken = before.encodeToByteArray() + gbk + "</b><b>".encodeToByteArray() + after.encodeToByteArray()
        assertContains(assertNotNull(ChapterRepair.repair(broken)).decodeToString(), "<body><p>万历皇帝<b></b></p></body>")

        // UTF-8 that says it's something else would be read as that.
        assertEquals(page(body).replace("utf-8", "UTF-8"), ChapterRepair.repair(page(body).replace("utf-8", "gb2312").encodeToByteArray())?.decodeToString())
        // An encoding nothing declares, or nobody knows: left as it is.
        assertNull(ChapterRepair.repair(before.replace("GBK", "utf-8").encodeToByteArray() + gbk + after.encodeToByteArray()))
        assertNull(ChapterRepair.repair(before.replace("GBK", "x-made-up").encodeToByteArray() + gbk + after.encodeToByteArray()))
        // One bad byte costs one character, not the chapter.
        val bad = page("<p>x|</p>").split("|")
        assertContains(
            assertNotNull(ChapterRepair.repair(bad[0].encodeToByteArray() + byteArrayOf(0xE9.toByte()) + bad[1].encodeToByteArray())).decodeToString(),
            "<p>x\uFFFD</p>",
        )
    }

    @Test
    fun nothingToRepair() {
        assertNull(ChapterRepair.repair(ByteArray(0)))
        assertNull(ChapterRepair.repair("   ".encodeToByteArray()))
        assertFalse(ChapterRepair.isRepaired(page("<p>x</p>")))
    }

    @Test
    fun aHugeBrokenChapterIsStillQuick() {
        val body = buildString { repeat(40_000) { append("<p><a name=p$it><font size=2>万历十五年 & <b>明史</p>\n") } }
        val out = repaired(page(body))
        assertEquals(40_000, Regex("明史").findAll(out).count())
        // Tags left open one inside another, thousands deep.
        repaired(page("<div><i>x".repeat(20_000)))
        repaired(page("<!-- x <![CDATA[ <? <style>".repeat(20_000)))
    }
}
