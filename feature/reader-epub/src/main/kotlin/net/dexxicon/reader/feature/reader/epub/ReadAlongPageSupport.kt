package net.dexxicon.reader.feature.reader.epub

import net.dexxicon.reader.core.datastore.ReadAlongSentence
import net.dexxicon.reader.core.model.HighlightStyle
import net.dexxicon.reader.core.model.NarrationClip
import net.dexxicon.reader.core.model.NarrationPlaylist
import net.dexxicon.reader.core.serverapi.epub.MediaOverlays
import net.dexxicon.reader.shared.reader.readalong.ReadAlongController
import net.dexxicon.reader.shared.reader.readalong.ReadAlongScripts
import org.readium.r2.navigator.Decoration
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication

/** issue #495 — the decoration group the sentence being read is drawn in. */
internal const val READ_ALONG_GROUP = "readalong"

/** The app's teal for the sentence being read: shaded on a dark page, on a light one, underlined. */
private const val SHADE_ON_DARK = 0xFF6FC2A9.toInt()
private const val SHADE_ON_LIGHT = 0xFF2E9E86.toInt()
private const val LINE_ON_DARK = 0xFF6FC2A9.toInt()
private const val LINE_ON_LIGHT = 0xFF00695C.toInt()

/** The reading-order locator for [clip]'s sentence: its document, pointed at its element. */
internal fun Publication.narrationLocator(clip: NarrationClip): Locator? {
    val target = NarrationPlaylist.normalizeHref(clip.textHref)
    val link = readingOrder.firstOrNull { NarrationPlaylist.normalizeHref(it.url().toString()) == target }
        ?: return null
    val base = locatorFromLink(link) ?: return null
    return base.copy(locations = base.locations.copy(fragments = listOfNotNull(clip.fragment)))
}

/** The decoration marking [clip]'s sentence in [style]; none when it's not to be shown. */
internal fun Publication.narrationDecorations(clip: NarrationClip?, style: ReadAlongSentence, darkPage: Boolean): List<Decoration> {
    if (clip == null || style == ReadAlongSentence.HIDDEN) return emptyList()
    val locator = narrationLocator(clip) ?: return emptyList()
    val decorationStyle = when (style) {
        ReadAlongSentence.UNDERLINED ->
            highlightStyle(if (darkPage) LINE_ON_DARK else LINE_ON_LIGHT, darkPage, HighlightStyle.UNDERLINE)
        else -> highlightStyle(if (darkPage) SHADE_ON_DARK else SHADE_ON_LIGHT, darkPage, HighlightStyle.HIGHLIGHT)
    }
    return listOf(Decoration(id = "readalong", locator = locator, style = decorationStyle))
}

/** Turns to [clip]'s sentence unless it's already on screen. */
@OptIn(ExperimentalReadiumApi::class)
internal suspend fun EpubNavigatorFragment.followNarration(publication: Publication, clip: NarrationClip) {
    val locator = publication.narrationLocator(clip) ?: return
    val here = NarrationPlaylist.normalizeHref(currentLocator.value.href.toString())
    val fragment = clip.fragment
    if (here == NarrationPlaylist.normalizeHref(clip.textHref) && fragment != null) {
        if (ReadAlongScripts.isTrue(evaluateJavascript(ReadAlongScripts.isVisible(fragment)))) return
    }
    go(locator, animated = false)
}

/**
 * Starts the narration from the page on screen: its first narrated sentence, or, on a page with
 * none (a title page, the contents), the next document that has some.
 */
@OptIn(ExperimentalReadiumApi::class)
internal suspend fun EpubNavigatorFragment.startNarrationHere(publication: Publication, controller: ReadAlongController) {
    val playlist = controller.playlist
    val href = currentLocator.value.href.toString()
    val ids = playlist.fragmentsIn(href)
    if (ids.isNotEmpty()) {
        val id = ReadAlongScripts.result(evaluateJavascript(ReadAlongScripts.firstVisible(ids)))
        controller.playFrom(href, id)
        return
    }
    val here = NarrationPlaylist.normalizeHref(href)
    val order = publication.readingOrder.map { NarrationPlaylist.normalizeHref(it.url().toString()) }
    val from = order.indexOf(here).coerceAtLeast(0)
    val next = order.drop(from).firstNotNullOfOrNull { playlist.clipFor(it) }
    controller.playFrom(next ?: 0)
}

/** "Read from here": the sentence the selection is in, else the next one after it. */
@OptIn(ExperimentalReadiumApi::class)
internal suspend fun EpubNavigatorFragment.startNarrationAtSelection(controller: ReadAlongController) {
    val href = currentLocator.value.href.toString()
    val ids = controller.playlist.fragmentsIn(href)
    if (ids.isEmpty()) return
    val id = ReadAlongScripts.result(evaluateJavascript(ReadAlongScripts.atSelection(ids))) ?: return
    controller.playFrom(href, id)
}

/**
 * issue #529 — the narration this EPUB carries itself (Media Overlays), read through Readium so a
 * streamed book works as well as a downloaded one; chapters named from the book's contents.
 */
internal suspend fun Publication.mediaOverlayPlaylist(): NarrationPlaylist? {
    val labels = mutableMapOf<String, String>()
    fun collect(links: List<org.readium.r2.shared.publication.Link>) {
        for (link in links) {
            val href = NarrationPlaylist.normalizeHref(link.url().toString())
            link.title?.takeIf { it.isNotBlank() }?.let { labels.putIfAbsent(href, it) }
            collect(link.children)
        }
    }
    collect(tableOfContents)
    return MediaOverlays.playlist(
        read = { path ->
            val resource = (org.readium.r2.shared.util.Url.fromDecodedPath(path) ?: org.readium.r2.shared.util.Url(path))
                ?.let(::get) ?: return@playlist null
            try {
                resource.read().getOrNull()?.decodeToString()
            } finally {
                resource.close()
            }
        },
        labels = labels,
    )
}

/** issue #611 — the decoration group the sentence read aloud is drawn in. */
internal const val READ_ALOUD_GROUP = "readaloud"

/** A sentence read aloud, as Readium's text to speech gave it (a locator's JSON). */
internal fun readAloudLocator(json: String?): Locator? =
    json?.let { runCatching { Locator.fromJSON(org.json.JSONObject(it)) }.getOrNull() }

/** issue #611 — the sentence read aloud, marked as read-along marks its sentence. */
internal fun readAloudDecorations(locatorJson: String?, style: ReadAlongSentence, darkPage: Boolean): List<Decoration> {
    if (style == ReadAlongSentence.HIDDEN) return emptyList()
    val locator = readAloudLocator(locatorJson) ?: return emptyList()
    val decorationStyle = when (style) {
        ReadAlongSentence.UNDERLINED ->
            highlightStyle(if (darkPage) LINE_ON_DARK else LINE_ON_LIGHT, darkPage, HighlightStyle.UNDERLINE)
        else -> highlightStyle(if (darkPage) SHADE_ON_DARK else SHADE_ON_LIGHT, darkPage, HighlightStyle.HIGHLIGHT)
    }
    return listOf(Decoration(id = "readaloud", locator = locator, style = decorationStyle))
}

/** issue #611 — where reading aloud starts from the page on screen: the first thing showing on it. */
@OptIn(ExperimentalReadiumApi::class)
internal suspend fun EpubNavigatorFragment.readAloudStart(): Locator =
    runCatching { firstVisibleElementLocator() }.getOrNull() ?: currentLocator.value

/**
 * issue #611 — "Read from here": the selection, which reading aloud starts at. Readium's text to
 * speech starts from an element (a CSS selector), which a selection's locator doesn't carry, so the
 * paragraph the selection starts in is found on the page and added.
 */
internal suspend fun EpubNavigatorFragment.readAloudAtSelection(): Locator? {
    val selected = runCatching { currentSelection()?.locator }.getOrNull() ?: return null
    val selector = ReadAlongScripts.result(runCatching { evaluateJavascript(SELECTION_BLOCK) }.getOrNull())
        ?: return selected
    return selected.copy(
        locations = selected.locations.copy(
            otherLocations = selected.locations.otherLocations + ("cssSelector" to selector),
        ),
    )
}

/** A CSS selector for the block (paragraph) the selection starts in. */
private val SELECTION_BLOCK = """(function() {
    const s = window.getSelection();
    if (!s || s.rangeCount < 1) return null;
    let n = s.getRangeAt(0).startContainer;
    if (n.nodeType !== 1) n = n.parentElement;
    while (n && n.parentElement && n.parentElement.tagName.toLowerCase() !== 'body' &&
           getComputedStyle(n).display.indexOf('inline') === 0) n = n.parentElement;
    const parts = [];
    while (n && n.nodeType === 1 && n.tagName.toLowerCase() !== 'html') {
        if (n.id) { parts.unshift('#' + CSS.escape(n.id)); return parts.join(' > '); }
        let i = 1;
        for (let c = n.previousElementSibling; c; c = c.previousElementSibling) i++;
        parts.unshift(n.tagName.toLowerCase() + ':nth-child(' + i + ')');
        n = n.parentElement;
    }
    parts.unshift('html');
    return parts.join(' > ');
})()"""

/** "Read from here" for read-along: the narrated sentence the selection is in (its file and id). */
@OptIn(ExperimentalReadiumApi::class)
internal suspend fun EpubNavigatorFragment.narrationAtSelection(controller: ReadAlongController): Pair<String, String>? {
    val href = currentLocator.value.href.toString()
    val ids = controller.playlist.fragmentsIn(href)
    if (ids.isEmpty()) return null
    val id = ReadAlongScripts.result(evaluateJavascript(ReadAlongScripts.atSelection(ids))) ?: return null
    return href to id
}
