package net.dexxicon.reader.core.model

import kotlin.math.roundToInt

/** issue #783 — which seven counts a CAWPILE rating names; only their names differ. */
enum class CawpileKind { FICTION, NONFICTION }

/**
 * issue #783 — a CAWPILE rating (BookOrbit 3.13.0): seven scores from 1 to 10, in the order
 * C, A, W, P, I, L, E, and their average, [score], which sets the stars.
 */
data class CawpileRating(
    val kind: CawpileKind,
    val scores: List<Int>,
    val score: Double = Cawpile.score(scores),
) {
    val stars: Int get() = Cawpile.stars(score)
}

/** issue #783 — CAWPILE's rules, the same as BookOrbit's own (`packages/types/src/cawpile.ts`). */
object Cawpile {
    const val SLOTS = 7
    const val MIN = 1
    const val MAX = 10

    /** The letters, in the order the scores are kept and sent. */
    val LETTERS: List<Char> = listOf('c', 'a', 'w', 'p', 'i', 'l', 'e')

    /** Whether [scores] is a full set: seven whole numbers from [MIN] to [MAX]. */
    fun isComplete(scores: List<Int?>): Boolean = scores.size == SLOTS && scores.all { it != null && it in MIN..MAX }

    /** The mean of the seven scores, rounded to one decimal (halves up, as BookOrbit's `Math.round`). */
    fun score(scores: List<Int>): Double {
        if (scores.isEmpty()) return 0.0
        return (scores.sum() * 10.0 / scores.size).roundToInt() / 10.0
    }

    /** The stars a score gives: 9.0 or more is 5, 7.0 is 4, 4.6 is 3, 2.3 is 2, anything else 1. */
    fun stars(score: Double): Int {
        val tenths = (score * 10).roundToInt()
        return when {
            tenths >= 90 -> 5
            tenths >= 70 -> 4
            tenths >= 46 -> 3
            tenths >= 23 -> 2
            else -> 1
        }
    }

    /** "8.4", "9.0": the score as BookOrbit shows it, always with one decimal. */
    fun format(score: Double): String {
        val tenths = (score * 10).roundToInt()
        return "${tenths / 10}.${tenths % 10}"
    }

    /**
     * The kind a book starts as in the editor, from its genres: Non-fiction when a genre names a
     * non-fiction subject (biography, history, science…) and none names fiction. A genre that
     * says fiction ("Historical Fiction", "Science Fiction") or is a story genre (fantasy,
     * romance…) keeps it Fiction, and so does a book with no genres.
     */
    fun kindFromGenres(genres: List<String>): CawpileKind {
        val words = genres.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        fun compact(g: String) = g.replace(" ", "").replace("-", "")
        fun saysFiction(g: String) = g.contains("fiction") && !compact(g).contains("nonfiction")
        fun nonFiction(g: String) = compact(g).contains("nonfiction") ||
            (!saysFiction(g) && NON_FICTION.any { g == it || g.startsWith("$it ") || g.endsWith(" $it") })
        val fiction = words.any { g -> saysFiction(g) || (!nonFiction(g) && (g.contains("novel") || FICTION.any { g.contains(it) })) }
        if (fiction) return CawpileKind.FICTION
        return if (words.any(::nonFiction)) CawpileKind.NONFICTION else CawpileKind.FICTION
    }

    private val FICTION = listOf(
        "fantasy", "romance", "mystery", "thriller", "horror", "crime fiction", "suspense", "dystopia",
        "adventure", "fairy tale", "poetry", "short stories", "graphic novel", "manga", "comic",
    )

    private val NON_FICTION = listOf(
        "biography", "autobiography", "memoir", "memoirs", "history", "science", "self-help", "self help",
        "philosophy", "politics", "business", "economics", "psychology", "true crime", "travel",
        "cooking", "cookbook", "cookbooks", "essays", "reference", "religion", "health", "education",
        "journalism", "nature", "mathematics", "technology", "computers", "programming", "parenting",
        "personal development", "productivity", "spirituality", "sociology", "law", "medicine",
        "art history", "music history", "language", "linguistics", "sports", "finance",
    )
}
