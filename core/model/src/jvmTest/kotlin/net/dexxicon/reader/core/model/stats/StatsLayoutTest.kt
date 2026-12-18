package net.dexxicon.reader.core.model.stats

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.model.stats.StatsCard.CAWPILE
import net.dexxicon.reader.core.model.stats.StatsCard.FINISHED_PER_MONTH
import net.dexxicon.reader.core.model.stats.StatsCard.FORMATS
import net.dexxicon.reader.core.model.stats.StatsCard.FUNNEL
import net.dexxicon.reader.core.model.stats.StatsCard.GENRES
import net.dexxicon.reader.core.model.stats.StatsCard.LIBRARY_TOTALS
import net.dexxicon.reader.core.model.stats.StatsCard.PAGE_TURNERS
import net.dexxicon.reader.core.model.stats.StatsCard.PROGRESS
import net.dexxicon.reader.core.model.stats.StatsCard.READING_HISTORY
import net.dexxicon.reader.core.model.stats.StatsCard.YEAR_TILES
import org.junit.Test

/** issue #800 — Arrange Stats: each tab's card order, saved, read back and merged. */
class StatsLayoutTest {

    private val me = StatsCardTab.ME
    private val server = StatsCardTab.SERVER

    @Test
    fun `nothing saved is the usual order, everything shown`() {
        val layout = StatsCardOrder.decode(me, null)
        assertThat(layout.order).isEqualTo(StatsCard.of(me))
        assertThat(layout.hidden).isEmpty()
        assertThat(StatsCardOrder.decode(server, "").order).isEqualTo(StatsCard.of(server))
    }

    @Test
    fun `an arrangement round-trips through its saved form`() {
        val layout = StatsCardOrder(me).moved(13, 0).withVisibility(FUNNEL, false)
        val back = StatsCardOrder.decode(me, layout.encode())
        assertThat(back).isEqualTo(layout)
        assertThat(layout.encode()).contains("!FUNNEL")
        assertThat(back.shown).doesNotContain(FUNNEL)
    }

    @Test
    fun `cards added later start shown, after the card they usually follow`() {
        // Saved before #798/#799: no Reading history or CAWPILE, Progress moved to the end.
        val old = StatsCard.of(me).filter { it != READING_HISTORY && it != CAWPILE && it != PROGRESS } + PROGRESS
        val layout = StatsCardOrder.decode(me, old.joinToString(",") { it.name })
        val i = layout.order.indexOf(FINISHED_PER_MONTH)
        assertThat(layout.order.subList(i, i + 3)).containsExactly(FINISHED_PER_MONTH, READING_HISTORY, CAWPILE).inOrder()
        assertThat(layout.order.last()).isEqualTo(PROGRESS)
        assertThat(layout.hidden).isEmpty()
        assertThat(layout.order).containsExactlyElementsIn(StatsCard.of(me))
    }

    @Test
    fun `a new card whose usual neighbours are all later goes first`() {
        val saved = StatsCard.of(me).filter { it != PROGRESS }.joinToString(",") { it.name }
        assertThat(StatsCardOrder.decode(me, saved).order.first()).isEqualTo(PROGRESS)
    }

    @Test
    fun `unknown names, repeats and the other tab's cards are dropped`() {
        val layout = StatsCardOrder.decode(me, "GONE_CARD,PAGE_TURNERS,PAGE_TURNERS,FORMATS, !YEAR_TILES ")
        assertThat(layout.order.indexOf(PAGE_TURNERS)).isLessThan(layout.order.indexOf(YEAR_TILES))
        assertThat(layout.order.count { it == PAGE_TURNERS }).isEqualTo(1)
        assertThat(layout.order).doesNotContain(FORMATS)
        assertThat(layout.hidden).containsExactly(YEAR_TILES)
        assertThat(layout.order).containsExactlyElementsIn(StatsCard.of(me))
    }

    @Test
    fun `My Server keeps its own list`() {
        val layout = StatsCardOrder.decode(server, "GENRES,!FORMATS")
        assertThat(layout.order.indexOf(GENRES)).isLessThan(layout.order.indexOf(FORMATS))
        assertThat(layout.order).contains(LIBRARY_TOTALS)
        assertThat(layout.shown).doesNotContain(FORMATS)
    }

    @Test
    fun `a drop must keep every card, and a move out of range changes nothing`() {
        val layout = StatsCardOrder(server)
        assertThat(layout.withOrder(listOf(GENRES))).isEqualTo(layout)
        val reversed = layout.order.reversed()
        assertThat(layout.withOrder(reversed).order).isEqualTo(reversed)
        assertThat(layout.moved(0, 99)).isEqualTo(layout)
        assertThat(layout.moved(0, 1).order.take(2)).containsExactly(FORMATS, LIBRARY_TOTALS).inOrder()
    }

    @Test
    fun `switching a card back on shows it again`() {
        val layout = StatsCardOrder(me).withVisibility(PROGRESS, false).withVisibility(PROGRESS, true)
        assertThat(layout.shown).contains(PROGRESS)
    }

    @Test
    fun `two columns fill in order, left then right`() {
        assertThat(twoColumns(listOf(1, 2, 3, 4, 5))).isEqualTo(listOf(1, 3, 5) to listOf(2, 4))
        assertThat(twoColumns(emptyList<Int>())).isEqualTo(emptyList<Int>() to emptyList<Int>())
    }

    @Test
    fun `the cards shown before Arrange Stats leave out only the new ones`() {
        assertThat(StatsCard.entries.toSet() - StatsCard.BEFORE_ARRANGING).containsExactly(READING_HISTORY, CAWPILE)
    }
}
