package net.dexxicon.reader.core.model

/**
 * issue #495 — a book whose EPUB carries narration (EPUB 3 media overlays), as BookOrbit lists
 * it: the file's `mediaOverlay` says it has some, and how long it runs.
 */
data class ReadAlongInfo(
    val fileId: Long,
    val durationSeconds: Double?,
    /** The whole EPUB, narration included: what the reader opens and "Book and narration" saves. */
    val href: String,
    val sizeBytes: Long?,
    /** The same EPUB without its audio ("Book only"); narration then plays from the server. */
    val textOnlyHref: String,
    /**
     * issue #529 — the narration is only inside the EPUB (its SMIL and audio, as Storyteller makes
     * them), read on the device: there's no server playlist or stream. [textOnlyHref] is then the
     * book's plain ebook, with no narration at all, or [href] itself when it has none.
     */
    val embedded: Boolean = false,
    /** What [textOnlyHref] weighs, when it's a file of its own ([embedded]). */
    val textOnlyBytes: Long? = null,
) {
    /** Whether "Book only" is a different, narration-free file to offer. */
    val hasTextOnly: Boolean get() = textOnlyHref != href
}

/** One sentence of narration: where its text is, and which stretch of which audio file reads it. */
data class NarrationClip(
    /** The text document, as a path from the EPUB's root (`OEBPS/text/ch1.xhtml`). */
    val textHref: String,
    /** The `id` of the element holding the sentence, without the `#`. */
    val fragment: String?,
    /** The audio file, as a path from the EPUB's root. */
    val audioHref: String,
    val begin: Double,
    /** Null when the SMIL leaves it open: the clip then runs to the next one, or the file's end. */
    val end: Double?,
    /** The reading-order item [textHref] is, counted from 0. */
    val sectionIndex: Int,
)

/** A chapter's worth of narration, for the bar's title. */
data class NarrationSection(
    val index: Int,
    val href: String,
    val label: String?,
)

/** Where narration is: a clip, and how far into the book's narration that is. */
data class NarrationPosition(
    val clipIndex: Int,
    /** Seconds of narration before this point, across the whole book. */
    val seconds: Double,
    /** 0.0–1.0 of the whole narration. */
    val fraction: Double,
)

/**
 * issue #495 — every sentence of a book's narration in reading order, from BookOrbit's
 * media-overlay playlist or the EPUB's own SMIL files. Pure, so the timing rules are tested once
 * for both platforms.
 */
class NarrationPlaylist(
    val clips: List<NarrationClip>,
    val sections: List<NarrationSection> = emptyList(),
    /** The narration's length when known, else the sum of the clips. */
    durationSeconds: Double? = null,
    /** How much the narration's audio weighs, when the server says: the EPUB less this is the book alone. */
    val audioBytes: Long? = null,
) {
    /** The audio files in the order narration first reaches them. */
    val audioHrefs: List<String> = clips.map { it.audioHref }.distinct()

    private val audioIndex: Map<String, Int> = audioHrefs.withIndex().associate { (i, h) -> h to i }

    /** Each clip's index in [clips], grouped by audio file and sorted by start, to find by time. */
    private val byAudio: List<List<Int>> = audioHrefs.indices.map { a ->
        clips.indices.filter { audioIndex[clips[it].audioHref] == a }.sortedBy { clips[it].begin }
    }

    /** How long each clip is: its own end, else up to the next clip in the same file. */
    private val lengths: List<Double> = clips.indices.map { i ->
        val clip = clips[i]
        val end = clip.end ?: nextInSameAudio(i)?.let { clips[it].begin }
        ((end ?: clip.begin) - clip.begin).coerceAtLeast(0.0)
    }

    /** Seconds of narration before each clip: the sum of the clips before it, as BookOrbit counts. */
    private val starts: List<Double> = buildList {
        var total = 0.0
        for (length in lengths) {
            add(total)
            total += length
        }
    }

    val durationSeconds: Double = durationSeconds?.takeIf { it > 0.0 } ?: lengths.sum()

    val isEmpty: Boolean get() = clips.isEmpty()

    fun audioIndexOf(clip: NarrationClip): Int = audioIndex[clip.audioHref] ?: 0

    /** Where the clip ends in its audio file, when that is known. */
    fun endOf(clipIndex: Int): Double? {
        val clip = clips.getOrNull(clipIndex) ?: return null
        return clip.end ?: nextInSameAudio(clipIndex)?.let { clips[it].begin }
    }

    /**
     * The clip being read at [seconds] into audio file [audioIndex]: the last clip of that file
     * that has begun, as long as it hasn't ended. Null in a gap the narration skips.
     */
    fun clipAt(audioIndex: Int, seconds: Double): Int? {
        val inFile = byAudio.getOrNull(audioIndex) ?: return null
        var low = 0
        var high = inFile.lastIndex
        var found = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (clips[inFile[mid]].begin <= seconds + EPSILON) {
                found = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        if (found < 0) return null
        val index = inFile[found]
        val end = endOf(index)
        return if (end == null || seconds < end - EPSILON) index else null
    }

    /** Where narration stands at [seconds] into audio file [audioIndex], within clip [clipIndex]. */
    fun positionOf(clipIndex: Int, seconds: Double): NarrationPosition {
        val clip = clips[clipIndex]
        val into = (seconds - clip.begin).coerceIn(0.0, lengths[clipIndex])
        val total = (starts[clipIndex] + into).coerceAtMost(durationSeconds)
        return NarrationPosition(clipIndex, total, if (durationSeconds > 0.0) total / durationSeconds else 0.0)
    }

    /** The clip at [seconds] of the whole narration (the inverse of [positionOf]). */
    fun clipAtNarrationTime(seconds: Double): Int? {
        if (clips.isEmpty()) return null
        val index = starts.indexOfLast { it <= seconds + EPSILON }
        return if (index < 0) 0 else index
    }

    /**
     * Whether playing on from the end of clip [from] reaches clip [from] + 1 by itself: the next
     * clip starts where this one stops, in the same file. When not (another file, or a stretch the
     * narration skips), the player has to be sent there.
     */
    fun followsOn(from: Int): Boolean {
        val next = clips.getOrNull(from + 1) ?: return true
        val clip = clips[from]
        if (clip.audioHref != next.audioHref) return false
        val end = endOf(from) ?: return true
        return kotlin.math.abs(next.begin - end) <= MAX_GAP
    }

    /** The first clip whose text is [href] and, when given, element [fragment]. */
    fun clipFor(href: String, fragment: String? = null): Int? {
        val path = normalizeHref(href)
        val inDoc = clips.indices.filter { normalizeHref(clips[it].textHref) == path }
        if (fragment == null) return inDoc.firstOrNull()
        return inDoc.firstOrNull { clips[it].fragment == fragment }
    }

    /** The fragment ids narrated in text document [href], in reading order. */
    fun fragmentsIn(href: String): List<String> {
        val path = normalizeHref(href)
        return clips.filter { normalizeHref(it.textHref) == path }.mapNotNull { it.fragment }
    }

    /** The label of the section clip [clipIndex] belongs to, when the book names it. */
    fun sectionLabel(clipIndex: Int): String? {
        val clip = clips.getOrNull(clipIndex) ?: return null
        return sections.firstOrNull { it.index == clip.sectionIndex }?.label
            ?: sections.lastOrNull { it.index <= clip.sectionIndex && it.label != null }?.label
    }

    /** The last clip of the section clip [clipIndex] is in, for "sleep at the end of this chapter". */
    fun lastClipOfSection(clipIndex: Int): Int {
        val section = clips.getOrNull(clipIndex)?.sectionIndex ?: return clipIndex
        var last = clipIndex
        while (clips.getOrNull(last + 1)?.sectionIndex == section) last++
        return last
    }

    private fun nextInSameAudio(clipIndex: Int): Int? {
        val inFile = byAudio.getOrNull(audioIndex[clips[clipIndex].audioHref] ?: return null) ?: return null
        val at = inFile.indexOf(clipIndex)
        return inFile.getOrNull(at + 1)
    }

    companion object {
        private const val EPSILON = 0.001

        /** Clips this close apart, or overlapping by this much (seconds), count as one run. */
        private const val MAX_GAP = 0.75

        /** A text or audio path as narration compares it: no leading `/`, `#` part or escapes. */
        fun normalizeHref(href: String): String =
            percentDecode(href.substringBefore('#').substringBefore('?').trimStart('/'))

        private fun percentDecode(value: String): String {
            if ('%' !in value) return value
            val bytes = ArrayList<Byte>(value.length)
            var i = 0
            while (i < value.length) {
                val c = value[i]
                val hex = if (c == '%' && i + 2 <= value.lastIndex) {
                    value.substring(i + 1, i + 3).toIntOrNull(16)
                } else null
                if (hex != null) {
                    bytes.add(hex.toByte())
                    i += 3
                } else {
                    c.toString().encodeToByteArray().forEach(bytes::add)
                    i++
                }
            }
            return bytes.toByteArray().decodeToString()
        }
    }
}
