package net.dexxicon.reader.feature.reader.epub

import java.io.IOException
import java.util.UUID
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.core.serverapi.annotation.EPUB_SOURCE_NEEDED
import net.dexxicon.reader.core.serverapi.annotation.EpubPackage
import net.dexxicon.reader.core.serverapi.annotation.epubPositionAnchor
import net.dexxicon.reader.core.serverapi.annotation.epubSelectionCfiScript
import net.dexxicon.reader.core.serverapi.annotation.epubVisibleTextRangeScript
import org.json.JSONException
import org.json.JSONTokener
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Url

internal class EpubPosition(private val publication: Publication) {
    private var cachedPackage: Pair<String, String>? = null
    private var cachedChapter: Pair<String, String>? = null

    private suspend fun resource(href: String): String? {
        val resource = Url(href)?.let(publication::get) ?: return null
        return try {
            val result = resource.read()
            result.getOrNull()?.decodeToString().also {
                if (it == null) Logger.w(TAG, "Could not read EPUB resource: ${result.failureOrNull()}")
            }
        } finally {
            resource.close()
        }
    }

    private suspend fun packageDocument(): Pair<String, String>? {
        cachedPackage?.let { return it }
        val container = resource("META-INF/container.xml") ?: return null
        val path = EpubPackage.rootFilePath(container) ?: return null
        return (path to (resource(path) ?: return null)).also { cachedPackage = it }
    }

    private suspend fun chapter(href: String): String? {
        cachedChapter?.takeIf { it.first == href }?.let { return it.second }
        return resource(href)?.also { cachedChapter = href to it }
    }

    suspend fun locate(cfi: String): Locator? {
        return try {
            val (path, xml) = packageDocument() ?: return null
            val spine = Regex("""^epubcfi\(/6/(\d+)""").find(cfi)?.groupValues?.get(1)?.toIntOrNull() ?: return null
            val href = EpubPackage.spineHref(xml, path, spine) ?: return null
            val link = publication.readingOrder.singleOrNull { it.href.toString().substringBefore('#') == href } ?: return null
            val chapter = chapter(href) ?: return null
            val anchor = epubPositionAnchor(cfi, chapter) ?: return null
            publication.locatorFromLink(link)?.copy(
                text = Locator.Text(before = anchor.before, highlight = anchor.text, after = anchor.after),
            )
        } catch (error: IOException) {
            Logger.w(TAG, "Could not resolve EPUB position: ${error.message}")
            null
        } catch (error: IllegalArgumentException) {
            Logger.w(TAG, "Invalid EPUB position: ${error.message}")
            null
        }
    }

    suspend fun capture(navigator: EpubNavigatorFragment, locator: Locator): String? {
        val key = UUID.randomUUID().toString()
        try {
            val (path, xml) = packageDocument() ?: return null
            val href = locator.href.toString()
            val step = EpubPackage.spineStep(xml, path, href) ?: return null
            if (navigator.currentLocator.value != locator) return null
            val result = navigator.evaluateJavascript(epubVisibleTextRangeScript(key)) ?: return null
            val text = JSONTokener(result).nextValue() as? String ?: return null
            // The page keeps the chapter once it has it: send it only the first time.
            var cfi = navigator.evaluateJavascript(epubSelectionCfiScript(null, step, text, key, point = true))
                ?.let { JSONTokener(it).nextValue() as? String }
            if (cfi == EPUB_SOURCE_NEEDED) {
                val chapter = chapter(href) ?: return null
                cfi = navigator.evaluateJavascript(epubSelectionCfiScript(chapter, step, text, key, point = true))
                    ?.let { JSONTokener(it).nextValue() as? String }
            }
            if (navigator.currentLocator.value != locator) return null
            return cfi?.takeIf { it != EPUB_SOURCE_NEEDED }
        } catch (error: IOException) {
            Logger.w(TAG, "Could not capture EPUB position: ${error.message}")
        } catch (error: IllegalArgumentException) {
            Logger.w(TAG, "Invalid EPUB position: ${error.message}")
        } catch (error: JSONException) {
            Logger.w(TAG, "Could not decode EPUB position")
        } finally {
            navigator.evaluateJavascript("delete window.__dexxiconHighlightRanges?.['$key']")
        }
        return null
    }

    private companion object {
        const val TAG = "EpubPosition"
    }
}
