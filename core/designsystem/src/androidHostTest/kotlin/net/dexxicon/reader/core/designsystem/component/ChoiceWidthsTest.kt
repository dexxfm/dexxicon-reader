package net.dexxicon.reader.core.designsystem.component

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ChoiceWidthsTest {
    @Test
    fun optionsThatFitEquallyAreAllTheSameWidth() {
        val widths = choiceWidths(listOf(80, 60, 100), 400)
        assertThat(widths).containsExactly(133, 133, 134).inOrder()
        assertThat(widths!!.sum()).isEqualTo(400)
    }

    @Test
    fun aWideOptionKeepsItsWidthAndTheRestShareWhatsLeft() {
        val widths = choiceWidths(listOf(60, 60, 220), 400)
        assertThat(widths).containsExactly(80, 80, 240).inOrder()
    }

    @Test
    fun optionsExactlyFillingTheWidthKeepTheirOwnWidths() {
        assertThat(choiceWidths(listOf(150, 250), 400)).containsExactly(150, 250).inOrder()
    }

    @Test
    fun optionsTooWideToFitScrollInstead() {
        assertThat(choiceWidths(List(7) { 60 }, 350)).isNull()
    }

    @Test
    fun noOptionsIsAnEmptyRow() {
        assertThat(choiceWidths(emptyList(), 300)).isEmpty()
    }

    @Test
    fun optionsUseTighterPaddingBeforeScrolling() {
        // Roomy: 5 × (60 + 28) = 440 > 400; tight: 5 × (60 + 20) = 400 fits exactly.
        assertThat(fittedChoiceWidths(List(5) { 60 }, 400, padding = 28, tightPadding = 20))
            .containsExactly(80, 80, 80, 80, 80).inOrder()
        // Room for the roomy padding: it keeps it, and the spare is shared.
        assertThat(fittedChoiceWidths(List(3) { 60 }, 300, padding = 28, tightPadding = 20))
            .containsExactly(100, 100, 100).inOrder()
        // Too many even when tight: natural widths with the roomy padding, to scroll.
        assertThat(fittedChoiceWidths(List(7) { 60 }, 350, padding = 28, tightPadding = 20))
            .containsExactly(88, 88, 88, 88, 88, 88, 88).inOrder()
    }

    @Test
    fun aWrappedTrackKeepsItsRoomyPaddingWhenItFits() {
        // issue #859 — Track / Peek beside Read: (70 + 28) + (60 + 28) = 186 fits in 200.
        assertThat(wrappedChoiceWidths(listOf(70, 60), 200, padding = 28, tightPadding = 20))
            .containsExactly(98, 88).inOrder()
    }

    @Test
    fun aWrappedTrackTightensItsPaddingInANarrowColumn() {
        // 186 is too wide for 180, so the tighter padding: 90 + 80 = 170.
        assertThat(wrappedChoiceWidths(listOf(70, 60), 180, padding = 28, tightPadding = 20))
            .containsExactly(90, 80).inOrder()
    }

    @Test
    fun fixedTrackUsesTheWidestPaddingThatFits() {
        // 20 each is too much (60 + 130 + 120 = 310 > 300); 12 fits (52 + 122 + 112 = 286), and
        // the 14 left over is shared: 4 each, the last also taking the remainder of 2.
        assertThat(fixedChoiceWidths(listOf(40, 110, 100), 300, listOf(20, 12, 4, 0)))
            .containsExactly(56, 126, 118).inOrder()
    }

    @Test
    fun fixedTrackFillsTheRowExactly() {
        val widths = fixedChoiceWidths(listOf(40, 110, 100), 300, listOf(20, 12, 4, 0))
        assertThat(widths.sum()).isEqualTo(300)
    }

    @Test
    fun fixedTrackIsEqualWidthWhenTheWidestFits() {
        assertThat(fixedChoiceWidths(listOf(50, 70, 60), 300, listOf(20, 12)))
            .containsExactly(100, 100, 100).inOrder()
    }

    @Test
    fun fixedTrackNeverScrollsItSharesTheRowForTheLabelsToShrink() {
        // Even with no extra padding 100 + 200 + 100 = 400 > 200: proportional shares of 200.
        assertThat(fixedChoiceWidths(listOf(100, 200, 100), 200, listOf(20, 0)))
            .containsExactly(50, 100, 50).inOrder()
    }

    @Test
    fun fixedTrackWithNoOptionsIsEmpty() {
        assertThat(fixedChoiceWidths(emptyList(), 300, listOf(20))).isEmpty()
    }
}
