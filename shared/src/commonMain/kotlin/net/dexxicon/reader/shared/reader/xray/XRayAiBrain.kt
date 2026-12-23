package net.dexxicon.reader.shared.reader.xray

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.dexxicon.reader.core.common.Logger

/**
 * issue #811, part 2 — X-Ray with the phone's own AI ([model]): each piece of the book is read for
 * its people, places and terms, with a short note on each from that piece, tied to its page. The
 * card's "Summary so far" is written on tap from the notes before the reader's page only.
 *
 * A model can answer badly. A bad answer is asked for once more; after that, the piece is read the
 * plain way ([XRayNameFinder]), so it isn't lost. A model that's busy is waited for; one that's out
 * of its daily allowance, gone, or refused for being in the background pauses the reading
 * ([XRayBrainPaused]), which the engine picks up again later.
 */
class XRayAiBrain(
    private val model: XRayModel,
    private val wait: suspend (Long) -> Unit = { delay(it) },
) : XRayBrain {
    override val id: String = "ai-${model.id}-$PROMPT_VERSION"
    // Asked each time: built-in AI still to be downloaded (#844) only knows its limit once it's here.
    override val chunkChars: Int get() = chunkCharsFor(model.contextTokens, model.maxOutputTokens)
    override val summaries: Boolean = true

    /** One call at a time: a summary waits for the piece being read, not the other way round. */
    private val calls = Mutex()

    override suspend fun read(chunk: XRayChunk, known: List<XRayKnown>): XRayRead = readPart(chunk, known, splits = 0)

    private suspend fun readPart(chunk: XRayChunk, known: List<XRayKnown>, splits: Int): XRayRead {
        val prompt = XRayPrompts.read(chunk.text, known)
        repeat(ATTEMPTS) { attempt ->
            val answer = try {
                call(XRayTask.READ, XRayPrompts.readInstructions(model.structured), prompt)
            } catch (e: XRayModelException) {
                when (e.error) {
                    XRayModelError.TOO_LONG -> return if (splits < MAX_SPLITS) halves(chunk, known, splits) else plain(chunk)
                    XRayModelError.BACKGROUND, XRayModelError.QUOTA, XRayModelError.UNAVAILABLE -> throw XRayBrainPaused(e.error, e)
                    // Busy past waiting, refused, or failed: a bad answer.
                    else -> null
                }
            }
            val read = answer?.let { XRayAnswers.read(it, chunk, known) }
            if (read != null) return read
            Logger.w(TAG, "X-Ray: no usable answer for chunk ${chunk.chapter}.${chunk.index} (try ${attempt + 1})")
        }
        return plain(chunk)
    }

    /** The two halves of a piece too long for the model, each read on its own. */
    private suspend fun halves(chunk: XRayChunk, known: List<XRayKnown>, splits: Int): XRayRead {
        val text = chunk.text
        val ranges = XRayChunks.split(text, text.length / 2 + 1)
        val reads = ranges.map { range ->
            val part = XRayChunk(
                chapter = chunk.chapter,
                index = chunk.index,
                text = text.substring(range.first, range.last + 1),
                firstPage = XRayAnswers.pageAt(chunk, range.first),
                lastPage = XRayAnswers.pageAt(chunk, range.last),
            )
            readPart(part, known, splits + 1)
        }
        return XRayRead(reads.flatMap { it.found }, reads.flatMap { it.notes })
    }

    private fun plain(chunk: XRayChunk): XRayRead = XRayRead(XRayNameFinder.find(chunk.text))

    /**
     * issue #852 — the summary, or why there isn't one. Notes too long for the model are cut to
     * half (the first and the newest kept, [XRayPrompts.summary]) up to [SUMMARY_SHRINKS] times; an
     * empty answer is asked for once more. Anything else fails at once with its reason.
     */
    override suspend fun summary(name: String, kind: XRayKind, notes: List<XRayNote>): XRaySummary {
        if (notes.isEmpty()) return XRaySummary.Failed(XRaySummaryProblem.NOT_ENOUGH)
        var maxChars = notesChars(model.contextTokens)
        var shrinks = 0
        var empty = 0
        while (true) {
            val prompt = XRayPrompts.summary(name, kind, notes, maxChars)
            val answer = try {
                call(XRayTask.SUMMARY, XRayPrompts.SUMMARY_INSTRUCTIONS, prompt)
            } catch (e: XRayModelException) {
                if (e.error == XRayModelError.TOO_LONG && shrinks < SUMMARY_SHRINKS) {
                    shrinks++
                    maxChars /= 2
                    continue
                }
                Logger.w(TAG, "X-Ray: no summary for $name: ${e.error} ${e.message.orEmpty()}")
                return XRaySummary.Failed(XRaySummaryProblem.of(e.error))
            }
            XRayAnswers.summary(answer)?.let { return XRaySummary.Text(it) }
            if (++empty >= ATTEMPTS) {
                Logger.w(TAG, "X-Ray: no summary for $name: no usable answer")
                return XRaySummary.Failed(XRaySummaryProblem.FAILED)
            }
        }
    }

    /** The model's answer; a busy model is waited for a few times first. */
    private suspend fun call(task: XRayTask, instructions: String, prompt: String): String {
        var busy = 0
        while (true) {
            try {
                return calls.withLock { model.generate(task, instructions, prompt) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: XRayModelException) {
                if (e.error != XRayModelError.BUSY || busy >= BUSY_TRIES) throw e
                wait(e.retryAfterMs?.coerceIn(BUSY_WAIT_MS, MAX_WAIT_MS) ?: (BUSY_WAIT_MS shl busy))
                busy++
            } catch (e: Exception) {
                throw XRayModelException(XRayModelError.OTHER, e.message, cause = e)
            }
        }
    }

    companion object {
        /** Goes up when the prompts change enough that books should be read again. */
        const val PROMPT_VERSION = 1
        private const val TAG = "XRay"
        private const val ATTEMPTS = 2
        private const val MAX_SPLITS = 3
        private const val SUMMARY_SHRINKS = 2
        private const val BUSY_TRIES = 4
        private const val BUSY_WAIT_MS = 1_000L
        private const val MAX_WAIT_MS = 30_000L

        /**
         * Characters per token, counted low on purpose: English is nearer four, and a model that's
         * given too much says so ([XRayModelError.TOO_LONG]) and the piece is halved.
         */
        const val CHARS_PER_TOKEN = 3

        /** The instructions, the known names and the JSON shape, in tokens, kept free in every call. */
        const val PROMPT_TOKENS = 600

        /** How much of the book one answer can cover: about 16 characters of book per token of answer. */
        const val BOOK_CHARS_PER_ANSWER_TOKEN = 16

        private const val MIN_CHUNK = 1_500
        private const val MAX_CHUNK = 12_000

        /**
         * How much of the book one call reads, from what the model takes: the room left after the
         * prompt and the answer, and no more than an answer can cover, in steps of 500 characters
         * (so a small change in what the model reports doesn't read every book again).
         */
        fun chunkCharsFor(contextTokens: Int, maxOutputTokens: Int): Int {
            val room = (contextTokens - maxOutputTokens - PROMPT_TOKENS) * CHARS_PER_TOKEN
            val answer = maxOutputTokens * BOOK_CHARS_PER_ANSWER_TOKEN
            val size = minOf(room, answer, MAX_CHUNK)
            return (size / 500 * 500).coerceAtLeast(MIN_CHUNK)
        }

        /** How much of the notes a summary's prompt can hold. */
        fun notesChars(contextTokens: Int): Int = ((contextTokens - SUMMARY_TOKENS - PROMPT_TOKENS) * CHARS_PER_TOKEN).coerceAtLeast(1_000)

        /** Room kept for a summary's answer. */
        const val SUMMARY_TOKENS = 300
    }
}

/**
 * The AI couldn't go on for now: [reason] is [XRayModelError.BACKGROUND] (carry on once the app is
 * back on screen), or [XRayModelError.QUOTA] or [XRayModelError.UNAVAILABLE] (stop until the book
 * is opened again).
 */
class XRayBrainPaused(val reason: XRayModelError, cause: Throwable? = null) : Exception("X-Ray paused: $reason", cause)

/** issue #811 — what X-Ray asks the AI. Pure, so it's tested on its own. */
object XRayPrompts {
    private const val ROLE = "You help a reader keep track of a novel or other book."

    const val READ_INSTRUCTIONS = ROLE +
        " You are given a passage. List the people, places and terms named in it: characters, named places, and" +
        " the special words of the book's world, such as groups, titles, objects or customs." +
        " Write each name exactly as the passage does. Leave out \"the\" and words like Mr or Captain unless the" +
        " passage always uses them with the name. Don't list pronouns, everyday words, or the author." +
        " For each name, write a note: one short sentence, in your own words and not quoted, on what this passage" +
        " tells about who or what it is (role, traits, ties to others, what happens to it). Use this passage only." +
        " Leave the note empty when the passage tells nothing new about it."

    const val READ_FORMAT =
        " Answer only with JSON, in this form: {\"names\":[{\"name\":\"...\",\"kind\":\"person\",\"note\":\"...\"}]}." +
        " kind is person, place or term."

    fun readInstructions(structured: Boolean): String = if (structured) READ_INSTRUCTIONS else READ_INSTRUCTIONS + READ_FORMAT

    /** The most known names listed, and how much room they take. */
    const val MAX_KNOWN = 40
    const val MAX_KNOWN_CHARS = 800

    /** The passage, after the names known so far that come up in it, so their spelling and kind stay the same. */
    fun read(text: String, known: List<XRayKnown>): String {
        val listed = knownIn(text, known)
        return buildString {
            if (listed.isNotEmpty()) {
                append("Names already known in this book (use the same spelling): ")
                append(listed.joinToString(", ") { "${it.name} (${kindWord(it.kind)})" })
                append(".\n\n")
            }
            append("Passage:\n")
            append(text.trim())
        }
    }

    /** The known names that come up in [text], longest first, within [MAX_KNOWN] and [MAX_KNOWN_CHARS]. */
    fun knownIn(text: String, known: List<XRayKnown>): List<XRayKnown> {
        val out = mutableListOf<XRayKnown>()
        var chars = 0
        for (k in known.distinctBy { it.name }.sortedByDescending { it.name.length }) {
            if (out.size >= MAX_KNOWN) break
            if (k.name.isBlank() || !text.contains(k.name)) continue
            chars += k.name.length + 12
            if (chars > MAX_KNOWN_CHARS) break
            out += k
        }
        return out
    }

    const val SUMMARY_INSTRUCTIONS = ROLE +
        " Write a short summary of one person, place or term from notes taken while reading:" +
        " who or what it is, and what has happened with it so far." +
        " Combine the notes in your own words, without repeating them word for word." +
        " Use only what the notes say, and add nothing else." +
        " Two or three sentences of plain text. No heading, no list."

    /**
     * The name and its notes, in the book's order. When they don't all fit in [maxChars], the first
     * (how it came in) and the newest are kept.
     */
    fun summary(name: String, kind: XRayKind, notes: List<XRayNote>, maxChars: Int): String {
        val texts = notes.sortedBy { it.page }.map { it.text.trim() }.filter { it.isNotEmpty() }.distinct()
        val kept = ArrayDeque<String>()
        var used = texts.firstOrNull()?.length ?: 0
        for (text in texts.drop(1).asReversed()) {
            if (used + text.length + 3 > maxChars) break
            used += text.length + 3
            kept.addFirst(text)
        }
        val lines = listOfNotNull(texts.firstOrNull()) + kept
        return buildString {
            append("$name is ${article(kind)} in the book. Notes, in the order they come in the book:\n")
            lines.forEach { append("- ").append(it).append('\n') }
        }.trimEnd()
    }

    private fun article(kind: XRayKind): String = when (kind) {
        XRayKind.PERSON -> "a person"
        XRayKind.PLACE -> "a place"
        XRayKind.TERM -> "a term"
        XRayKind.NAME -> "a name"
    }

    private fun kindWord(kind: XRayKind): String = when (kind) {
        XRayKind.PERSON -> "person"
        XRayKind.PLACE -> "place"
        XRayKind.TERM -> "term"
        XRayKind.NAME -> "name"
    }
}

/** issue #811 — what the AI answered, made safe: only names that are in the passage, short notes, pages. */
object XRayAnswers {
    private val JSON = Json { isLenient = true; ignoreUnknownKeys = true }

    const val MAX_NAME_CHARS = 60
    const val MAX_NAME_WORDS = 6
    const val MAX_NOTE_CHARS = 240
    const val MAX_SUMMARY_CHARS = 700

    /**
     * The names and notes in [answer], a JSON answer for [chunk]; null when there's nothing usable
     * in it (not JSON at all). An answer cut off part way keeps the names it got through. A name
     * that isn't in the passage is dropped (the model made it up); one known by another case takes
     * the known spelling.
     */
    fun read(answer: String, chunk: XRayChunk, known: List<XRayKnown>): XRayRead? {
        val entries = entries(answer) ?: return null
        val text = chunk.text
        val found = linkedMapOf<String, XRayFound>()
        val notes = mutableListOf<XRayChunkNote>()
        for (entry in entries) {
            val name = nameIn(entry.name, text, known) ?: continue
            val kind = kindOf(entry.kind)
            val offsets = offsets(text, name)
            if (offsets.isEmpty()) continue
            if (name !in found) {
                found[name] = XRayFound(name, kind = kind, sure = true, times = offsets.size, midSentence = offsets.size)
            }
            val note = noteOf(entry.note, name)
            if (note != null) notes += XRayChunkNote(name, note, pageAt(chunk, offsets.last()))
        }
        return XRayRead(found.values.toList(), notes)
    }

    /** A summary's answer as the card shows it: one paragraph, no heading or quotes, cut at a sentence. */
    fun summary(answer: String): String? {
        var text = answer.replace("```", " ").replace(Regex("\\s+"), " ").trim()
        text = text.removePrefix("Summary so far:").removePrefix("Summary:").trim()
        text = text.trim('"', '“', '”', '*', ' ')
        if (text.isEmpty()) return null
        if (text.length > MAX_SUMMARY_CHARS) {
            val cut = text.substring(0, MAX_SUMMARY_CHARS)
            val end = cut.lastIndexOfAny(charArrayOf('.', '!', '?'))
            text = if (end > MAX_SUMMARY_CHARS / 2) cut.substring(0, end + 1) else cut.trimEnd() + "…"
        }
        return text
    }

    /** The page [offset] of [chunk]'s text is on, by where it is between the chunk's first and last page. */
    fun pageAt(chunk: XRayChunk, offset: Int): Int {
        val span = chunk.lastPage - chunk.firstPage
        if (span <= 0 || chunk.text.isEmpty()) return chunk.firstPage
        return chunk.firstPage + (span.toLong() * offset.coerceIn(0, chunk.text.length) / chunk.text.length).toInt()
    }

    internal data class Entry(val name: String, val kind: String?, val note: String?)

    /**
     * Every entry with a name in [answer]: each `{...}` holding one is read on its own, so an
     * answer that stops part way, or wraps the JSON in words or a code block, still gives what it
     * finished. Null when there's no JSON to read; empty when it's an empty list.
     */
    internal fun entries(answer: String): List<Entry>? {
        val objects = objects(answer)
        val entries = mutableListOf<Entry>()
        var json = false
        for (raw in objects) {
            val element = runCatching { JSON.parseToJsonElement(raw) }.getOrNull() as? JsonObject ?: continue
            json = true
            if (element.containsKey("names")) continue
            val name = string(element, "name", "n") ?: continue
            entries += Entry(name, string(element, "kind", "k", "type"), string(element, "note", "notes", "description", "d"))
        }
        if (!json && EMPTY_LIST.containsMatchIn(answer)) json = true
        return if (json) entries else null
    }

    private val EMPTY_LIST = Regex("(\"names\"\\s*:\\s*\\[\\s*])|(^\\s*\\[\\s*]\\s*$)")

    private fun string(obj: JsonObject, vararg keys: String): String? {
        for (key in keys) {
            val value: JsonElement = obj[key] ?: continue
            return when (value) {
                is JsonPrimitive -> value.content.takeIf { value.isString || it != "null" }
                is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.content }.joinToString(" ")
                else -> null
            }
        }
        return null
    }

    /** Each complete `{...}` in [text], inner ones too, with strings (and their escapes) skipped over. */
    private fun objects(text: String): List<String> {
        val out = mutableListOf<String>()
        val starts = ArrayDeque<Int>()
        var inString = false
        var escaped = false
        for (i in text.indices) {
            val c = text[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> starts.addLast(i)
                '}' -> starts.removeLastOrNull()?.let { out += text.substring(it, i + 1) }
            }
        }
        return out
    }

    /** person, place, term, as the model may put them. */
    fun kindOf(kind: String?): XRayKind {
        val k = kind?.trim()?.lowercase() ?: return XRayKind.NAME
        return when {
            k in PEOPLE || k.startsWith("person") || k.startsWith("character") -> XRayKind.PERSON
            k in PLACES || k.startsWith("place") || k.startsWith("location") -> XRayKind.PLACE
            k in TERMS || k.startsWith("term") -> XRayKind.TERM
            else -> XRayKind.NAME
        }
    }

    private val PEOPLE = setOf("p", "people", "human", "animal", "creature", "god", "deity")
    private val PLACES = setOf("l", "pl", "places", "city", "town", "country", "region", "building", "planet", "world")
    private val TERMS = setOf(
        "t", "terms", "thing", "object", "item", "group", "organization", "organisation", "faction", "concept",
        "title", "custom", "event", "ship", "vehicle", "language", "species", "other",
    )

    /**
     * [raw] as it is in [text]: the known spelling when it differs only by case, else as the passage
     * writes it. Null when it isn't in the passage, or isn't a name (a common word, too long).
     */
    internal fun nameIn(raw: String, text: String, known: List<XRayKnown>): String? {
        var name = raw.replace(Regex("\\s+"), " ").trim().trim('"', '\'', '“', '”', '‘', '’', '.', ',', ';', ':', '*', '(', ')')
        if (name.startsWith("the ", ignoreCase = true)) name = name.substring(4).trim()
        // "Old Hessa" is Hessa, as the plain finder has it.
        if (' ' in name && name.substringBefore(' ') in XRayNameFinder.SOFT_TITLES) name = name.substringAfter(' ').trim()
        if (name.length < 2 || name.length > MAX_NAME_CHARS) return null
        if (name.split(' ').size > MAX_NAME_WORDS) return null
        if (!name.any { it.isLetter() }) return null
        if (name in XRayNameFinder.COMMON || name in XRayNameFinder.TITLES) return null
        known.firstOrNull { it.name.equals(name, ignoreCase = true) }?.let { k ->
            if (offsets(text, k.name).isNotEmpty()) return k.name
        }
        // issue #897 — a script without capitals (Chinese, Arabic): the model's word is taken for it.
        if (name.none(XRayScripts::isCased)) return name.takeIf { it !in CASELESS_COMMON && offsets(text, it).isNotEmpty() }
        // A name has a capital: "road" and "figs" aren't names. A known one in lower case (a glossary's
        // "salt guild") was matched above.
        if (name.any { it.isUpperCase() } && offsets(text, name).isNotEmpty()) return name
        // As the passage writes it, when the model changed only the case ("SALT GUILD", "kesh").
        val match = Regex(pattern(name), RegexOption.IGNORE_CASE).findAll(text)
            .firstOrNull { XRayScripts.wholeWord(text, it.range.first, it.range.last + 1) } ?: return null
        val written = match.value.replace(Regex("\\s+"), " ")
        if (!written.first().isUpperCase() || written in XRayNameFinder.COMMON) return null
        return written
    }

    /** Where [name] comes up in [text] as a whole word. */
    internal fun offsets(text: String, name: String): List<Int> {
        if (name.isEmpty()) return emptyList()
        return Regex(pattern(name)).findAll(text).filter { XRayScripts.wholeWord(text, it.range.first, it.range.last + 1) }.map { it.range.first }.toList()
    }

    /** [name]'s words, any spaces between. */
    private fun pattern(name: String): String = name.split(' ').filter { it.isNotEmpty() }.joinToString("\\s+") { Regex.escape(it) }

    /** Pronouns of two characters or more, in Chinese and Japanese. */
    private val CASELESS_COMMON = setOf(
        "我们", "你们", "他们", "她们", "它们", "我們", "你們", "他們", "她們", "它們", "自己", "咱们", "大家", "别人", "別人",
        "彼女", "私たち", "彼ら", "自分", "あなた", "わたし", "みんな",
    )

    private fun noteOf(raw: String?, name: String): String? {
        val note = raw?.replace(Regex("\\s+"), " ")?.trim()?.trim('"', '“', '”') ?: return null
        if (note.length < 3 || note.equals(name, ignoreCase = true)) return null
        if (note.lowercase().trimEnd('.') in EMPTY_NOTES) return null
        if (note.length <= MAX_NOTE_CHARS) return note
        val cut = note.substring(0, MAX_NOTE_CHARS)
        return cut.substring(0, cut.lastIndexOf(' ').takeIf { it > MAX_NOTE_CHARS / 2 } ?: cut.length).trimEnd(',', ';', ' ') + "…"
    }

    private val EMPTY_NOTES = setOf("none", "n/a", "na", "nothing", "no note", "empty", "unknown", "not mentioned", "null")
}

/** issue #811 — which brain reads a book: the phone's own AI when it has one, else the plain one. */
object XRayBrains {
    fun pick(model: XRayModel?): XRayBrain = if (model != null) XRayAiBrain(model) else XRayPlainBrain()

    /** Whether [brainId] is one of the AI brains (not the plain one). */
    fun isAi(brainId: String): Boolean = brainId.startsWith("ai-")

    /**
     * Whether [saved] can be carried on (or shown) with [brain], for the book whose signature is
     * [book]. Another brain reads the book again: a book read without AI is read again once the
     * phone has it. But a whole book the AI read is kept while the AI isn't there (turned off for a
     * while), rather than read again the plain way.
     */
    fun fits(saved: XRaySaved, brain: XRayBrain, book: String): Boolean {
        if (saved.book != book) return false
        // issue #897 — a whole book without one name, from before X-Ray could read its language: read it again.
        if (saved.finished && saved.names.isEmpty() && saved.noCapitals == null) return false
        if (saved.brain == brain.id && saved.chunkChars == brain.chunkChars) return true
        return saved.finished && isAi(saved.brain) && !isAi(brain.id)
    }
}
