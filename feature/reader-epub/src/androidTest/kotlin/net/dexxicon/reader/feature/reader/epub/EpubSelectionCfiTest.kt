package net.dexxicon.reader.feature.reader.epub

import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import net.dexxicon.reader.core.serverapi.annotation.epubSelectionCfiScript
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
