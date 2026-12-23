package net.dexxicon.reader.feature.reader.epub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.datastore.ReadAlongSentence
import net.dexxicon.reader.core.model.HighlightStyle
import net.dexxicon.reader.core.model.NarrationClip
import net.dexxicon.reader.core.model.NarrationPlaylist
import net.dexxicon.reader.core.serverapi.epub.MediaOverlays
import net.dexxicon.reader.shared.reader.readalong.ReadAlongController
import net.dexxicon.reader.shared.reader.readalong.ReadAlongScripts
import net.dexxicon.reader.shared.reader.readaloud.ReadAloudScripts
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

/**
 * Turns to [clip]'s sentence unless it's already on screen. issue #805 — [turn] makes the page
 * change (with a curl, when page turns curl).
 */
@OptIn(ExperimentalReadiumApi::class)
internal suspend fun EpubNavigatorFragment.followNarration(
    publication: Publication,
    clip: NarrationClip,
    turn: suspend (move: () -> Unit) -> Unit = { it() },
) {
    val locator = publication.narrationLocator(clip) ?: return
    val here = NarrationPlaylist.normalizeHref(currentLocator.value.href.toString())
    val fragment = clip.fragment
    if (here == NarrationPlaylist.normalizeHref(clip.textHref) && fragment != null) {
        if (ReadAlongScripts.isTrue(evaluateJavascript(ReadAlongScripts.isVisible(fragment)))) return
    }
    turn { go(locator, animated = false) }
}

/**
 * issue #805 — whether the sentence read aloud ([locator]) starts on the page showing: true or
 * false, or null when that can't be told (its text isn't found in the page as given).
 */
@OptIn(ExperimentalReadiumApi::class)
internal suspend fun EpubNavigatorFragment.readAloudOnScreen(locator: Locator): Boolean? {
    // A sentence in another chapter is never on the page showing.
    if (!sameResource(currentLocator.value.href.toString(), locator.href.toString())) return false
    val highlight = locator.text.highlight?.takeIf { it.isNotBlank() } ?: return null
    val selector = locator.locations.otherLocations["cssSelector"] as? String
    val script = readAloudOnScreenScript(selector, locator.text.before.orEmpty(), highlight)
    val answer = runCatching { evaluateJavascript(script) }.getOrNull()?.trim()
    return when (answer) {
        "true" -> true
        "false" -> false
        else -> null
    }
}

/** issue #805 — whether two hrefs name the same file of the book (anchors and queries aside). */
internal fun sameResource(a: String, b: String): Boolean =
    a.substringBefore('#').substringBefore('?') == b.substringBefore('#').substringBefore('?')

/**
 * issue #805 — a script answering whether the text [highlight] (after [before], when that's found
 * too) in the element at [selector] starts on screen. Spaces are compared as single spaces, as
 * Readium's text to speech gives them.
 */
internal fun readAloudOnScreenScript(selector: String?, before: String, highlight: String): String = """
    (function(sel, before, hl) {
      try {
        var norm = function(s) { return s.replace(/\s+/g, ' '); };
        hl = norm(hl).trim();
        before = norm(before);
        if (!hl) return null;
        var root = (sel && document.querySelector(sel)) || document.body;
        var walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, null);
        var chars = [], nodes = [], offsets = [], space = false;
        while (walker.nextNode()) {
          var n = walker.currentNode, v = n.nodeValue;
          for (var i = 0; i < v.length; i++) {
            var c = v.charAt(i);
            if (/\s/.test(c)) { if (space) continue; c = ' '; space = true; } else { space = false; }
            chars.push(c); nodes.push(n); offsets.push(i);
          }
        }
        var text = chars.join('');
        var at = -1;
        if (before) {
          var b = text.indexOf(before + hl);
          if (b >= 0) at = b + before.length;
        }
        if (at < 0) at = text.indexOf(hl);
        if (at < 0) return null;
        var range = document.createRange();
        range.setStart(nodes[at], offsets[at]);
        range.setEnd(nodes[at], offsets[at] + 1);
        var w = window.innerWidth, h = window.innerHeight, rects = range.getClientRects();
        for (var j = 0; j < rects.length; j++) {
          var r = rects[j];
          if (r.right > 0 && r.left < w && r.bottom > 0 && r.top < h) return true;
        }
        return false;
      } catch (e) {
        return null;
      }
    })(${kotlinx.serialization.json.JsonPrimitive(selector.orEmpty()).toString()}, ${kotlinx.serialization.json.JsonPrimitive(before).toString()}, ${kotlinx.serialization.json.JsonPrimitive(highlight).toString()})
""".trimIndent()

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
                val bytes = resource.read().getOrNull()
                withContext(Dispatchers.Default) { bytes?.decodeToString() }
            } finally {
                resource.close()
            }
        },
        labels = labels,
    )
}

/** issue #611 — the decoration group the sentence read aloud is drawn in. */
internal const val READ_ALOUD_GROUP = "readaloud"

/** issue #870 — the decoration group Read Along (AI)'s sentence is drawn in. */
internal const val READ_ALONG_AI_GROUP = "readalongai"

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
    val selector = ReadAlongScripts.result(runCatching { evaluateJavascript(ReadAloudScripts.SELECTION_BLOCK) }.getOrNull())
        ?: return selected
    return selected.copy(
        locations = selected.locations.copy(
            otherLocations = selected.locations.otherLocations + ("cssSelector" to selector),
        ),
    )
}

/** "Read from here" for read-along: the narrated sentence the selection is in (its file and id). */
@OptIn(ExperimentalReadiumApi::class)
internal suspend fun EpubNavigatorFragment.narrationAtSelection(controller: ReadAlongController): Pair<String, String>? {
    val href = currentLocator.value.href.toString()
    val ids = controller.playlist.fragmentsIn(href)
    if (ids.isEmpty()) return null
    val id = ReadAlongScripts.result(evaluateJavascript(ReadAlongScripts.atSelection(ids))) ?: return null
    return href to id
}
