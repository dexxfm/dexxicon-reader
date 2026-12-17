package net.dexxicon.reader.shared.cawpile

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.model.CawpileKind
import net.dexxicon.reader.core.model.CawpileRating
import org.junit.Test

/** issue #783 — the CAWPILE editor's draft: where it starts, and when Save is allowed. */
class CawpileDraftTest {

    @Test
    fun `a new rating starts empty, its kind from the genres`() {
        val draft = CawpileDraft(saved = null, genres = listOf("Memoir"))
        assertThat(draft.kind).isEqualTo(CawpileKind.NONFICTION)
        assertThat(draft.scores).containsExactly(null, null, null, null, null, null, null)
        assertThat(draft.complete).isFalse()
        assertThat(draft.rating).isNull()
        assertThat(draft.changed).isFalse()
        assertThat(CawpileTexts.progress(draft.scores)).isEqualTo("0 of 7 scored")
    }

    @Test
    fun `Save needs all seven`() {
        val draft = CawpileDraft(saved = null, genres = emptyList())
        repeat(6) { draft.set(it, 8) }
        assertThat(CawpileTexts.progress(draft.scores)).isEqualTo("6 of 7 scored")
        assertThat(draft.complete).isFalse()
        draft.set(6, 9)
        assertThat(draft.complete).isTrue()
        assertThat(draft.rating?.score).isEqualTo(8.1)
        assertThat(draft.rating?.stars).isEqualTo(4)
        assertThat(draft.changed).isTrue()
    }

    @Test
    fun `a saved rating starts from its scores and kind`() {
        val saved = CawpileRating(CawpileKind.NONFICTION, listOf(8, 9, 8, 8, 9, 8, 9))
        val draft = CawpileDraft(saved, genres = listOf("Fantasy"))
        assertThat(draft.kind).isEqualTo(CawpileKind.NONFICTION)
        assertThat(draft.complete).isTrue()
        assertThat(draft.changed).isFalse()
        draft.kind = CawpileKind.FICTION
        assertThat(draft.changed).isTrue()
    }

    @Test
    fun `scores stay between 1 and 10`() {
        val draft = CawpileDraft(saved = null, genres = emptyList())
        draft.set(0, 0)
        draft.set(1, 12)
        assertThat(draft.scores[0]).isEqualTo(1)
        assertThat(draft.scores[1]).isEqualTo(10)
    }

    @Test
    fun `each kind names its seven counts`() {
        assertThat(CawpileTexts.slots(CawpileKind.FICTION).map { it.name })
            .containsExactly("Characters", "Atmosphere", "Writing", "Plot", "Intrigue", "Logic", "Enjoyment").inOrder()
        assertThat(CawpileTexts.slots(CawpileKind.NONFICTION).map { it.letter }.joinToString(""))
            .isEqualTo("CAWPILE")
        assertThat(CawpileTexts.chip(8.4)).isEqualTo("CAWPILE 8.4")
        assertThat(CawpileTexts.starsLine(1)).isEqualTo("Sets 1 star")
    }
}
