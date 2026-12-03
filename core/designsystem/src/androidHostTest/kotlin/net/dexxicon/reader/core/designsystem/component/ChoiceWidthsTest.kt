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
}
