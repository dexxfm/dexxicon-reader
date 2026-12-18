package net.dexxicon.reader.core.model.stats

/** issue #800 — the two Stats tabs whose cards can be arranged. */
enum class StatsCardTab { ME, SERVER }

/**
 * issue #800 — every card the Stats tabs can show, by tab. Declaration order within a tab is the
 * card's usual place, the order a new install shows. Names are stored, so never rename one.
 */
enum class StatsCard(val tab: StatsCardTab, val title: String) {
    PROGRESS(StatsCardTab.ME, "Progress"),
    YEAR_TILES(StatsCardTab.ME, "This year and best month"),
    FINISHED_PER_MONTH(StatsCardTab.ME, "Finished per month"),
    READING_HISTORY(StatsCardTab.ME, "Reading history"),
    CAWPILE(StatsCardTab.ME, "CAWPILE"),
    GOAL(StatsCardTab.ME, "Reading goal"),
    READING_TIME(StatsCardTab.ME, "Reading time"),
    RECENT_SESSIONS(StatsCardTab.ME, "Recent sessions"),
    RHYTHM(StatsCardTab.ME, "When you read"),
    FUNNEL(StatsCardTab.ME, "How far you get"),
    LATENCY(StatsCardTab.ME, "Time to finish"),
    GENRE_TIME(StatsCardTab.ME, "Time by genre"),
    RATINGS(StatsCardTab.ME, "Your ratings"),
    PAGE_TURNERS(StatsCardTab.ME, "Page-turners"),

    LIBRARY_TOTALS(StatsCardTab.SERVER, "Books on the server"),
    FORMATS(StatsCardTab.SERVER, "Formats"),
    TOP_AUTHORS(StatsCardTab.SERVER, "Top authors"),
    GENRES(StatsCardTab.SERVER, "Genres"),
    PUBLICATION_YEARS(StatsCardTab.SERVER, "Publication years"),
    ;

    companion object {
        /** A tab's cards in their usual order. */
        fun of(tab: StatsCardTab): List<StatsCard> = entries.filter { it.tab == tab }

        /**
         * The cards Stats had before cards could be arranged (2.5.0). Any other card is marked
         * NEW in Arrange Stats until Arrange Stats has been opened once with it there.
         */
        val BEFORE_ARRANGING: Set<StatsCard> = entries.toSet() - setOf(READING_HISTORY, CAWPILE)
    }
}

/**
 * issue #800 — one tab's arrangement: every card of [tab] exactly once in [order], with the
 * [hidden] ones switched off. Stored like Arrange Home's: `PROGRESS,!FUNNEL,…`.
 */
data class StatsCardOrder(
    val tab: StatsCardTab,
    val order: List<StatsCard> = StatsCard.of(tab),
    val hidden: Set<StatsCard> = emptySet(),
) {
    /** The switched-on cards, in order. */
    val shown: List<StatsCard> get() = order.filter { it !in hidden }

    fun moved(from: Int, to: Int): StatsCardOrder {
        if (from !in order.indices || to !in order.indices || from == to) return this
        return copy(order = order.toMutableList().apply { add(to, removeAt(from)) })
    }

    fun withOrder(newOrder: List<StatsCard>): StatsCardOrder =
        if (newOrder.toSet() == order.toSet() && newOrder.size == order.size) copy(order = newOrder) else this

    fun withVisibility(card: StatsCard, visible: Boolean): StatsCardOrder =
        copy(hidden = if (visible) hidden - card else hidden + card)

    fun encode(): String = order.joinToString(",") { if (it in hidden) "!${it.name}" else it.name }

    companion object {
        /**
         * Tolerant of anything a stored value could hold: unknown names, cards of the other tab
         * and repeats are dropped. A card missing from it (one added in a later version) goes
         * back in its usual place, after the card it usually follows, switched on.
         */
        fun decode(tab: StatsCardTab, raw: String?): StatsCardOrder {
            if (raw.isNullOrBlank()) return StatsCardOrder(tab)
            val order = mutableListOf<StatsCard>()
            val hidden = mutableSetOf<StatsCard>()
            raw.split(',').map { it.trim() }.forEach { token ->
                val name = token.removePrefix("!")
                val card = StatsCard.entries.firstOrNull { it.name == name && it.tab == tab } ?: return@forEach
                if (card in order) return@forEach
                order += card
                if (token.startsWith("!")) hidden += card
            }
            val usual = StatsCard.of(tab)
            usual.forEachIndexed { i, card ->
                if (card in order) return@forEachIndexed
                val before = usual.subList(0, i).lastOrNull { it in order }
                order.add(if (before == null) 0 else order.indexOf(before) + 1, card)
            }
            return StatsCardOrder(tab, order, hidden)
        }
    }
}

/**
 * issue #800 — fills two columns with [cards] in order, left then right, as a wide screen shows
 * the Stats cards.
 */
fun <T> twoColumns(cards: List<T>): Pair<List<T>, List<T>> =
    cards.filterIndexed { i, _ -> i % 2 == 0 } to cards.filterIndexed { i, _ -> i % 2 == 1 }
