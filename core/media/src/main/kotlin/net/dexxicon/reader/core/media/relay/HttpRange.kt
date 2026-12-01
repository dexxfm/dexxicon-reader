package net.dexxicon.reader.core.media.relay

/** A `Range` request: from [start] to [end], or the last [suffix] bytes. */
internal data class HttpRange(val start: Long?, val end: Long?, val suffix: Long? = null)

/** The bytes to send of something [total] long. */
internal sealed interface RangeAnswer {
    /** Everything: no range was asked for, or it can't be worked out. */
    data object Whole : RangeAnswer
    data class Part(val start: Long, val end: Long) : RangeAnswer {
        val length: Long get() = end - start + 1
    }
    data object Unsatisfiable : RangeAnswer
}

/**
 * Reads a `Range` header. Anything but one byte range is ignored, which HTTP allows: the whole
 * thing is sent instead.
 */
internal fun parseRange(header: String?): HttpRange? {
    val value = header?.trim() ?: return null
    if (!value.startsWith("bytes=", ignoreCase = true)) return null
    val spec = value.substring("bytes=".length).trim()
    if (',' in spec) return null
    val dash = spec.indexOf('-')
    if (dash < 0) return null
    val first = spec.substring(0, dash).trim()
    val last = spec.substring(dash + 1).trim()
    if (first.isEmpty()) {
        val suffix = last.toLongOrNull()?.takeIf { it >= 0 } ?: return null
        return HttpRange(start = null, end = null, suffix = suffix)
    }
    val start = first.toLongOrNull()?.takeIf { it >= 0 } ?: return null
    if (last.isEmpty()) return HttpRange(start, end = null)
    val end = last.toLongOrNull()?.takeIf { it >= start } ?: return null
    return HttpRange(start, end)
}

/** What [range] means for something [total] bytes long; [total] is null where it isn't known. */
internal fun answerRange(range: HttpRange?, total: Long?): RangeAnswer {
    if (range == null || total == null) return RangeAnswer.Whole
    if (range.suffix != null) {
        if (range.suffix == 0L || total == 0L) return RangeAnswer.Unsatisfiable
        return RangeAnswer.Part((total - range.suffix).coerceAtLeast(0L), total - 1)
    }
    val start = range.start ?: return RangeAnswer.Whole
    if (start >= total) return RangeAnswer.Unsatisfiable
    return RangeAnswer.Part(start, minOf(range.end ?: (total - 1), total - 1))
}
