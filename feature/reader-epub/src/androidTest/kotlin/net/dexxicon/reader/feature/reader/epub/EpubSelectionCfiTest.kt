package net.dexxicon.reader.feature.reader.epub

import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import net.dexxicon.reader.core.serverapi.annotation.EPUB_SOURCE_NEEDED
import net.dexxicon.reader.core.serverapi.annotation.epubSelectionCfiScript
import net.dexxicon.reader.core.serverapi.annotation.epubVisibleTextRangeScript
import net.dexxicon.reader.shared.reader.epub.epubChapterBarScript
import org.json.JSONTokener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EpubSelectionCfiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var webView: WebView

    @Before
    fun createWebView() {
        instrumentation.runOnMainSync {
            webView = WebView(instrumentation.targetContext)
            webView.settings.javaScriptEnabled = true
            webView.layout(0, 0, 320, 240)
        }
    }

    @After
    fun destroyWebView() {
        instrumentation.runOnMainSync { webView.destroy() }
    }

    @Test
    fun mapsDuplicateTextThroughDisplayWrappersAndDecorations() {
        val source = chapter("<p>same</p><p>same</p>")
        load("<p>same</p><p><span id='selected'>same</span></p><div id='readium-decoration'></div>")
        evaluate("""
            (function() {
                const text = document.querySelector('#selected').firstChild;
                const range = document.createRange();
                range.setStart(text, 0); range.setEnd(text, 4);
                const selection = window.getSelection();
                selection.removeAllRanges(); selection.addRange(range);
                window.__dexxiconHighlightRanges = { saved: range.cloneRange() };
                selection.removeAllRanges();
            })()
        """.trimIndent())

        assertEquals("epubcfi(/6/4!/4/4,/1:0,/1:4)", capture(source, "same", "saved"))
    }

    @Test
    fun mapsElementBoundariesAcrossTextNodes() {
        val source = chapter("<p>a<em>b</em>c</p>")
        load("<p id='selected'>a<em>b</em>c</p>")
        evaluate("""
            (function() {
                const range = document.createRange();
                range.selectNodeContents(document.querySelector('#selected'));
                const selection = window.getSelection();
                selection.removeAllRanges(); selection.addRange(range);
            })()
        """.trimIndent())

        assertEquals("epubcfi(/6/4!/4/2,/1:0,/3:1)", capture(source, "abc"))
    }

    @Test
    fun refusesChangedBodyTextEvenWhenSelectedTextMatches() {
        val source = chapter("<p>same</p><p>original</p>")
        load("<p id='selected'>same</p><p>changed</p>")
        evaluate("""
            (function() {
                const range = document.createRange();
                range.selectNodeContents(document.querySelector('#selected'));
                const selection = window.getSelection();
                selection.removeAllRanges(); selection.addRange(range);
            })()
        """.trimIndent())

        assertEquals("null", evaluate(epubSelectionCfiScript(source, 4, "same")))
    }

    @Test
    fun mapsFirstVisibleTextToAStartPoint() {
        val source = chapter("<p>hidden</p><p>visible text</p>")
        load("<p style='display:none'>hidden</p><p>visible text</p>")
        val text = JSONTokener(evaluate(epubVisibleTextRangeScript("position"))).nextValue() as String

        assertEquals("v", text)
        assertEquals(
            "epubcfi(/6/4!/4/4/1:0)",
            JSONTokener(evaluate(epubSelectionCfiScript(source, 4, text, "position", point = true))).nextValue(),
        )
    }

    @Test
    fun ignoresAnOffscreenStartOfAVisibleElement() {
        val source = chapter("<p>first<br/>second</p>")
        load("<p style='margin:0;position:relative;top:-32px;line-height:24px'>first<br/>second</p>")
        val text = JSONTokener(evaluate(epubVisibleTextRangeScript("position"))).nextValue() as String
        assertEquals("s", text)
        assertEquals(
            "epubcfi(/6/4!/4/2/3:0)",
            JSONTokener(evaluate(epubSelectionCfiScript(source, 4, text, "position", point = true))).nextValue(),
        )
    }

    @Test
    fun findsTheVisibleCharacterInsideAnOffscreenTextNode() {
        val source = chapter("<p>ABCDEFGHIJKLMNOPQRSTUVWXYZ</p>")
        load("<p style='white-space:nowrap;position:relative;left:-100px;font:20px monospace'>ABCDEFGHIJKLMNOPQRSTUVWXYZ</p>")
        val expected = evaluate("""
            (function() {
                const node = document.querySelector('p').firstChild;
                const range = document.createRange();
                for (let i = 0; i < node.length; i++) {
                    range.setStart(node, i); range.setEnd(node, i + 1);
                    const rect = range.getBoundingClientRect();
                    if (rect.right > 0 && rect.left < innerWidth && rect.bottom > 0 && rect.top < innerHeight) return i;
                }
                return -1;
            })()
        """.trimIndent()).toInt()
        assertTrue("The paragraph must begin outside the viewport", expected > 0)
        val text = JSONTokener(evaluate(epubVisibleTextRangeScript("position"))).nextValue() as String
        assertEquals(
            "epubcfi(/6/4!/4/2/1:$expected)",
            JSONTokener(evaluate(epubSelectionCfiScript(source, 4, text, "position", point = true))).nextValue(),
        )
    }

    @Test
    fun positionsReuseTheChapterThePageAlreadyHolds() {
        val source = chapter("<p>hidden</p><p>visible text</p>")
        load("<p style='display:none'>hidden</p><p>visible text</p>")
        fun position(chapter: String?, step: Int = 4): Any? {
            val text = JSONTokener(evaluate(epubVisibleTextRangeScript("position"))).nextValue() as String
            return JSONTokener(evaluate(epubSelectionCfiScript(chapter, step, text, "position", point = true))).nextValue()
        }

        // Not sent yet: the page asks for it, and keeps the visible range for the retry.
        assertEquals(EPUB_SOURCE_NEEDED, position(null))
        assertEquals("epubcfi(/6/4!/4/4/1:0)", position(source))
        // Every later capture of this chapter goes without it.
        assertEquals("epubcfi(/6/4!/4/4/1:0)", position(null))
        // Another chapter's step doesn't use this chapter's copy.
        assertEquals(EPUB_SOURCE_NEEDED, position(null, step = 6))
    }

    @Test
    fun visiblePositionRefusesModifiedSourceText() {
        load("<p>changed</p>")
        val text = JSONTokener(evaluate(epubVisibleTextRangeScript("position"))).nextValue() as String
        assertEquals("null", evaluate(epubSelectionCfiScript(chapter("<p>original</p>"), 4, text, "position", point = true)))
    }

    @Test
    fun chapterBarResolvesNestedAndEscapedFragmentsAtVisibleText() {
        load("<h1 id='first' style='display:none'>First</h1><h2 id='part two'>Second</h2><p>Text</p>")
        val script = checkNotNull(epubChapterBarScript(
            listOf("other.xhtml#before", "chapter.xhtml#first", "chapter.xhtml#part%20two", "other.xhtml#after"),
            "chapter.xhtml",
        ))
        assertEquals("2", evaluate(script))
    }

    @Test
    fun chapterBarDoesNotGuessWhenAnEarlierAnchorIsMissing() {
        load("<p>Visible</p><h2 id='later' style='margin-top:300px'>Later</h2>")
        val script = checkNotNull(epubChapterBarScript(
            listOf("chapter.xhtml", "chapter.xhtml#missing", "chapter.xhtml#later"),
            "chapter.xhtml",
        ))
        assertEquals("null", evaluate(script))
    }

    @Test
    fun chapterBarKeepsPreviousEntryBeforeNextAnchor() {
        load("<h1 id='first'>First</h1><h2 id='next' style='margin-top:300px'>Next</h2>")
        val script = checkNotNull(epubChapterBarScript(
            listOf("chapter.xhtml#first", "chapter.xhtml#next"),
            "chapter.xhtml",
        ))
        assertEquals("0", evaluate(script))
    }

    @Test
    fun chapterBarRecognizesAnAnchorAfterAVisibleChapterHeading() {
        load("<p>Chapter 41</p><h1 id='chapter'>Chapter title</h1>")
        val script = checkNotNull(epubChapterBarScript(listOf("chapter.xhtml#chapter"), "chapter.xhtml"))
        assertEquals("0", evaluate(script))
    }

    @Test
    fun chapterBarRecognizesAnEmptyAnchorAfterAVisibleChapterHeading() {
        load("<p>Chapter 41</p><h1><a id='chapter'></a>Chapter title</h1>")
        val script = checkNotNull(epubChapterBarScript(listOf("chapter.xhtml#chapter"), "chapter.xhtml"))
        assertEquals("0", evaluate(script))
    }

    @Test
    fun chapterBarDoesNotAdvanceToAnOffscreenEmptyAnchor() {
        load("<h1 id='first'>First</h1><h1 style='margin-top:300px'><a id='next'></a>Next</h1>")
        val script = checkNotNull(epubChapterBarScript(listOf("chapter.xhtml#first", "chapter.xhtml#next"), "chapter.xhtml"))
        assertEquals("0", evaluate(script))
    }

    private fun capture(source: String, text: String, key: String? = null): String =
        JSONTokener(evaluate(epubSelectionCfiScript(source, 4, text, key))).nextValue() as String

    private fun chapter(body: String): String =
        """<html xmlns="http://www.w3.org/1999/xhtml"><head/><body>$body</body></html>"""

    private fun load(body: String) {
        val loaded = CountDownLatch(1)
        instrumentation.runOnMainSync {
            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    loaded.countDown()
                }
            }
            webView.loadDataWithBaseURL(null, "<html><head></head><body>$body</body></html>", "text/html", "UTF-8", null)
        }
        assertTrue("WebView did not load", loaded.await(15, TimeUnit.SECONDS))
    }

    private fun evaluate(script: String): String {
        val result = AtomicReference<String>()
        val finished = CountDownLatch(1)
        instrumentation.runOnMainSync {
            webView.evaluateJavascript(script) {
                result.set(it)
                finished.countDown()
            }
        }
        assertTrue("JavaScript did not finish", finished.await(15, TimeUnit.SECONDS))
        return result.get()
    }
}
