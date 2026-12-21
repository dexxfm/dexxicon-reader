package net.dexxicon.reader.feature.reader.epub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.dexxicon.reader.shared.reader.readalong.ai.AiPagePlace
import net.dexxicon.reader.shared.reader.readalong.ai.BookSentence
import net.dexxicon.reader.shared.reader.readalong.ai.ReadAlongTimingsStore
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.content.Content
import org.readium.r2.shared.publication.services.content.TextContentTokenizer
import org.readium.r2.shared.publication.services.content.content
import org.readium.r2.shared.util.Language
import org.readium.r2.shared.util.tokenizer.TextUnit

/**
 * issue #870 — the book's sentences for Read Along (AI), as Readium's text to speech splits them
 * (so a sentence is shaded just as read aloud shades it), each with its locator. Read through the
 * whole book once (seconds for a long one) and kept ([ReadAlongTimingsStore]) for the next listen.
 */
@OptIn(ExperimentalReadiumApi::class)
internal suspend fun Publication.readAlongSentences(store: ReadAlongTimingsStore, bookKey: String): List<BookSentence> {
    val signature = readAlongSignature()
    store.sentences(bookKey, signature)?.let { return it }
    val found = withContext(Dispatchers.Default) { findSentences() }
    store.saveSentences(bookKey, signature, found)
    return found
}

/** The book's files, as one string: sentences kept for another version of it aren't used. */
private fun Publication.readAlongSignature(): String =
    // "2": sentences, not paragraphs (the first builds kept paragraphs).
    "2:${readingOrder.size}:${readingOrder.joinToString("|") { it.url().toString() }.hashCode()}:${metadata.identifier.orEmpty()}"

@OptIn(ExperimentalReadiumApi::class)
private suspend fun Publication.findSentences(): List<BookSentence> {
    val language = metadata.language ?: Language("en")
    val tokenizer = TextContentTokenizer(language, TextUnit.Sentence, false)
    val order = readingOrder.map { it.url().toString().substringBefore('#') }
    val iterator = content(null)?.iterator() ?: return emptyList()
    val out = ArrayList<BookSentence>()
    while (iterator.hasNext()) {
        kotlin.coroutines.coroutineContext.ensureActive()
        val element = iterator.next() as? Content.TextElement ?: continue
        // The tokenizer gives the paragraph back with one segment per sentence.
        val segments = tokenizer.tokenize(element).flatMap { (it as? Content.TextElement)?.segments.orEmpty() }
        for (segment in segments) {
            val text = segment.text.trim()
            if (text.isEmpty() || text.none { it.isLetterOrDigit() }) continue
            val locator = segment.locator
            val spine = order.indexOf(locator.href.toString().substringBefore('#')).coerceAtLeast(0)
            out += BookSentence(
                text = text,
                locator = locator.compact(text).toJSON().toString(),
                spine = spine,
                progression = locator.locations.progression ?: 0.0,
            )
        }
    }
    return out
}

/** The locator with only a little of the text around the sentence: enough to find it on the page. */
private fun Locator.compact(text: String): Locator = copy(
    text = Locator.Text(
        before = this.text.before?.takeLast(CONTEXT_CHARS),
        highlight = this.text.highlight ?: text,
        after = this.text.after?.take(CONTEXT_CHARS),
    ),
)

/** issue #870 — where the page is, for where Read Along (AI) starts: its file, how far through it, and the book. */
internal fun Publication.readAlongPlace(locator: Locator?): AiPagePlace? {
    locator ?: return null
    val order = readingOrder.map { it.url().toString().substringBefore('#') }
    val spine = order.indexOf(locator.href.toString().substringBefore('#')).coerceAtLeast(0)
    return AiPagePlace(
        spine = spine,
        progression = locator.locations.progression ?: 0.0,
        locatorJson = locator.toJSON().toString(),
        totalProgression = locator.locations.totalProgression,
    )
}

private const val CONTEXT_CHARS = 32
