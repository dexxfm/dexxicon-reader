package net.dexxicon.reader.core.common.ebook

import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** issue #889: the check and the repair held against a real XML parser, over pages damaged at random. */
class ChapterRepairXmlTest {
    // No Chinese punctuation: Java still goes by XML's old list of what a name may hold, web views don't.
    private val page = """<?xml version="1.0" encoding="utf-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" lang="zh">
<head><title>第一章 &amp; 二</title><link rel="stylesheet" href="s.css"/><style>p > a { }</style></head>
<body class="b"><h1 id="t">第一章 万历皇帝</h1><!-- note -->
<div epub:type="chapter"><p>公元一五八七年<b>在<i>中国</i></b>为明万历十五年&#160;<a href="n.xhtml#a?x=1&amp;y=2">注</a></p>
<ul><li>一</li><li>二<br/>三</li></ul><table><tr><td>a</td><td>b</td></tr></table>
<p><ruby>万<rt>wàn</rt></ruby><img src='a "b".jpg' alt=""/><![CDATA[a < b]]></p>
<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1 1"><path d="M0 0"/><text>图</text></svg></div>
</body></html>"""

    private fun parses(page: String): Boolean = try {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        }
        factory.newDocumentBuilder().apply { setErrorHandler(DefaultHandler()) }.parse(InputSource(StringReader(page)))
        true
    } catch (_: org.xml.sax.SAXException) {
        false
    }

    @Test
    fun agreesWithAnXmlParser() {
        val random = Random(889)
        val junk = listOf("<", ">", "&", "\"", "'", "/", "</p>", "<p>", "</div>", "<b>", "<br>", "&nbsp;", "]]>", "-->", "<!--", "=", " ", "<万历>", "<?x", "\u0001", "x:y", "</")
        var broken = 0
        repeat(6_000) {
            val sb = StringBuilder(page)
            repeat(random.nextInt(1, 4)) {
                val at = random.nextInt(sb.length)
                when (random.nextInt(3)) {
                    0 -> sb.insert(at, junk.random(random))
                    1 -> sb.delete(at, minOf(sb.length, at + random.nextInt(1, 12)))
                    else -> sb.setCharAt(at, junk.random(random)[0])
                }
            }
            val damaged = sb.toString()
            val good = parses(damaged.trimStart())
            // Java overlooks a bad encoding name when it's given text rather than bytes.
            if (damaged.startsWith(page.substringBefore('\n'))) assertEquals(good, WellFormed.check(damaged), damaged)
            if (good) return@repeat
            broken++
            val out = assertNotNull(ChapterRepair.repair(damaged.encodeToByteArray()), damaged).decodeToString()
            assertTrue(parses(out), "$damaged\n=>\n$out")
            assertTrue(WellFormed.check(out))
        }
        assertTrue(broken > 3_000)
    }

    /** However the tags are damaged, the words stay. */
    @Test
    fun keepsTheText() {
        val random = Random(15)
        val tag = Regex("</?(?:p|b|i|li|ul|td|tr|div|h1|ruby|rt|a|table)(?: [^>]*)?>")
        val words = page.substringAfter("<body").replace(Regex("<!--.*?-->|<!\\[CDATA\\[|]]>"), "").let { it.substringAfter('>') }
            .replace(Regex("<[^>]*>|\\s"), "").replace("a<b", "")
        repeat(3_000) {
            val tags = tag.findAll(page).toList()
            val gone = List(random.nextInt(1, 5)) { tags.random(random) }.distinct().sortedByDescending { it.range.first }
            var damaged = page
            for (match in gone) damaged = damaged.replaceRange(match.range, if (random.nextBoolean()) "" else tags.random(random).value)
            val out = ChapterRepair.repair(damaged.encodeToByteArray())?.decodeToString() ?: damaged
            assertTrue(parses(out), "$damaged\n=>\n$out")
            val left = out.substringAfter("<body").replace(Regex("<!--.*?-->|<!\\[CDATA\\[|]]>"), "").substringAfter('>')
                .replace(Regex("<[^>]*>|\\s"), "")
            assertEquals(words, left, damaged)
        }
    }
}
