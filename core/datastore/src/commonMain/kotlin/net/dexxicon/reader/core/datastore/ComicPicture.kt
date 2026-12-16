package net.dexxicon.reader.core.datastore

/** issue #622 — how strongly Sharpen or Reduce noise works on a comic page. */
enum class ComicPictureLevel { OFF, LOW, HIGH }

/**
 * issue #622 — the picture clean-up for poor comic scans, done to each page after it's decoded:
 * trim the empty borders, then reduce noise, restore faded colours, and sharpen, in that order.
 */
data class ComicPicture(
    val trimBorders: Boolean = false,
    val restoreFaded: Boolean = false,
    val sharpen: ComicPictureLevel = ComicPictureLevel.OFF,
    val reduceNoise: ComicPictureLevel = ComicPictureLevel.OFF,
) {
    /** Whether the page is shown as it is. */
    val isOriginal: Boolean get() = this == ORIGINAL

    /** Saved as one short string, e.g. `trim,restore,sharpen=LOW,noise=HIGH` (`""` for the original). */
    fun encode(): String = buildList {
        if (trimBorders) add("trim")
        if (restoreFaded) add("restore")
        if (sharpen != ComicPictureLevel.OFF) add("sharpen=${sharpen.name}")
        if (reduceNoise != ComicPictureLevel.OFF) add("noise=${reduceNoise.name}")
    }.joinToString(",")

    companion object {
        val ORIGINAL = ComicPicture()

        /** Reads [encode]'s string back; anything it doesn't know is left off. */
        fun decode(encoded: String): ComicPicture {
            val parts = encoded.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            fun level(name: String) = parts.firstOrNull { it.startsWith("$name=") }
                ?.substringAfter('=')
                ?.let { value -> ComicPictureLevel.entries.firstOrNull { it.name == value } }
                ?: ComicPictureLevel.OFF
            return ComicPicture(
                trimBorders = "trim" in parts,
                restoreFaded = "restore" in parts,
                sharpen = level("sharpen"),
                reduceNoise = level("noise"),
            )
        }
    }
}

/** issue #622 — what a comic's picture settings are used for ("Use for"). */
enum class ComicPictureScope { COMIC, SERIES, ALL }

/**
 * issue #622 — the picture settings a comic uses, and where they come from: the comic's own, its
 * series', or the ones for all comics (most specific first). [hasSeries] says whether "This
 * series" can be chosen.
 */
data class ComicPictureChoice(
    val picture: ComicPicture = ComicPicture.ORIGINAL,
    val scope: ComicPictureScope = ComicPictureScope.SERIES,
    val hasSeries: Boolean = true,
)

/**
 * issue #622 — the settings in effect for one comic: its own ([comic]), else its series'
 * ([series], only when it has one), else all comics' ([all]), else the original page. Settings
 * that haven't been saved anywhere yet will go to the series (or the comic, without one).
 */
fun resolveComicPicture(
    comic: ComicPicture?,
    series: ComicPicture?,
    all: ComicPicture?,
    hasSeries: Boolean,
): ComicPictureChoice = when {
    comic != null -> ComicPictureChoice(comic, ComicPictureScope.COMIC, hasSeries)
    hasSeries && series != null -> ComicPictureChoice(series, ComicPictureScope.SERIES, hasSeries)
    all != null -> ComicPictureChoice(all, ComicPictureScope.ALL, hasSeries)
    else -> ComicPictureChoice(
        ComicPicture.ORIGINAL,
        if (hasSeries) ComicPictureScope.SERIES else ComicPictureScope.COMIC,
        hasSeries,
    )
}

/** issue #622 — the saved settings a change writes ([write], null for none) and removes. */
data class ComicPictureEdit(
    val writeComic: ComicPicture? = null,
    val writeSeries: ComicPicture? = null,
    val writeAll: ComicPicture? = null,
    val removeComic: Boolean = false,
    val removeSeries: Boolean = false,
)

/**
 * issue #622 — saving [picture] for [scope] while reading one comic. The comic's own settings
 * win over its series', which win over all comics', so choosing a wider scope also drops this
 * comic's narrower ones (otherwise they'd still be in effect here): This series removes the
 * comic's own, All comics removes the comic's and its series'. Without a series, This series
 * counts as This comic.
 */
fun comicPictureEdit(picture: ComicPicture, scope: ComicPictureScope, hasSeries: Boolean): ComicPictureEdit =
    when (if (scope == ComicPictureScope.SERIES && !hasSeries) ComicPictureScope.COMIC else scope) {
        ComicPictureScope.COMIC -> ComicPictureEdit(writeComic = picture)
        ComicPictureScope.SERIES -> ComicPictureEdit(writeSeries = picture, removeComic = true)
        ComicPictureScope.ALL -> ComicPictureEdit(writeAll = picture, removeComic = true, removeSeries = hasSeries)
    }
