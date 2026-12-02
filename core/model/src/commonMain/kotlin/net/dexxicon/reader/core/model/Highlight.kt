package net.dexxicon.reader.core.model

/**
 * A highlight (optionally with a note) in one book. [locatorJson] is a Readium `Locator`
 * serialised to JSON — the position within the publication.
 */
data class Highlight(
    val id: String,
    val serverId: String,
    val bookId: String,
    val locatorJson: String,
    val progression: Double,
    val text: String,
    val note: String? = null,
    val color: HighlightColor = HighlightColor.YELLOW,
    val chapterTitle: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    /** Server annotation id once synced. */
    val remoteId: String? = null,
    /** Local edits not yet pushed. */
    val dirty: Boolean = true,
    /** issue #266 — a real EPUB CFI, for a highlight made outside this app (a server's web
     *  reader, KOReader) whose position isn't a Readium `Locator`. */
    val cfi: String? = null,
    /** issue #266 — the page the server says it's on (KOReader-synced highlights), if any. */
    val pageNumber: Int? = null,
    /** A BookOrbit create request may have succeeded without a response. */
    val bookOrbitCreatePending: Boolean = false,
    val bookOrbitUploadUnavailable: Boolean = false,
    val style: HighlightStyle = HighlightStyle.HIGHLIGHT,
)

enum class HighlightStyle(val serverValue: String, val label: String) {
    HIGHLIGHT("highlight", "Highlight"),
    UNDERLINE("underline", "Underline"),
    STRIKETHROUGH("strikethrough", "Strikethrough"),
    SQUIGGLY("squiggly", "Squiggly"),
    INVERT("invert", "Invert");

    companion object {
        fun fromServer(value: String?): HighlightStyle =
            entries.firstOrNull { it.serverValue == value } ?: HIGHLIGHT
    }
}

/** [label] is the colour's plain name, unique within each [palette]. */
enum class HighlightColor(val argb: Int, val serverHex: String, val label: String) {
    YELLOW(0xFFFACC15.toInt(), "#FACC15", "Yellow"),
    GREEN(0xFF34D399.toInt(), "#34D399", "Green"),
    BLUE(0xFF60A5FA.toInt(), "#60A5FA", "Blue"),
    PINK(0xFFF472B6.toInt(), "#F472B6", "Pink"),
    PURPLE(0xFFA78BFA.toInt(), "#A78BFA", "Purple"),
    BOOKORBIT_GREEN(0xFF4ADE80.toInt(), "#4ADE80", "Green"),
    BOOKORBIT_BLUE(0xFF38BDF8.toInt(), "#38BDF8", "Blue"),
    ORANGE(0xFFFB923C.toInt(), "#FB923C", "Orange"),
    RED(0xFFF87171.toInt(), "#F87171", "Red"),
    OLIVE(0xFF84CC16.toInt(), "#84CC16", "Olive"),
    CYAN(0xFF22D3EE.toInt(), "#22D3EE", "Cyan"),
    BOOKORBIT_PURPLE(0xFFC084FC.toInt(), "#C084FC", "Purple"),
    GRAY(0xFF9CA3AF.toInt(), "#9CA3AF", "Gray");

    companion object {
        /**
         * The colours the highlight editor offers: on a BookOrbit book its own ten
         * (`ANNOTATION_HIGHLIGHT_COLORS`, in its order), elsewhere the original five.
         */
        fun palette(serverType: ServerType?): List<HighlightColor> =
            if (serverType == ServerType.BOOKORBIT) {
                listOf(YELLOW, BOOKORBIT_GREEN, BOOKORBIT_BLUE, PINK, ORANGE, RED, OLIVE, CYAN, BOOKORBIT_PURPLE, GRAY)
            } else {
                listOf(YELLOW, GREEN, BLUE, PINK, PURPLE)
            }

        /** [palette], plus [current] when it isn't in it, so the editor still shows it selected. */
        fun choices(palette: List<HighlightColor>, current: HighlightColor): List<HighlightColor> =
            if (current in palette) palette else palette + current

        /**
         * The colour for a server's hex value — the exact one if available, otherwise the
         * nearest. Null or malformed → yellow.
         */
        fun fromHex(hex: String?): HighlightColor {
            entries.firstOrNull { it.serverHex.equals(hex, ignoreCase = true) }?.let { return it }
            val rgb = hex?.trim()?.removePrefix("#")?.takeIf { it.length == 6 }?.toIntOrNull(16) ?: return YELLOW
            return entries.minBy { distance(it.argb and 0xFFFFFF, rgb) }
        }

        private fun distance(a: Int, b: Int): Int {
            val dr = (a shr 16 and 0xFF) - (b shr 16 and 0xFF)
            val dg = (a shr 8 and 0xFF) - (b shr 8 and 0xFF)
            val db = (a and 0xFF) - (b and 0xFF)
            return dr * dr + dg * dg + db * db
        }
    }
}
