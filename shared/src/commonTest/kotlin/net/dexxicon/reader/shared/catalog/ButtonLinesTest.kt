package net.dexxicon.reader.shared.catalog

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ButtonLinesTest {
    @Test
    fun buttonsThatFitShareTheLineEvenly() =
        assertEquals(listOf(listOf(196, 196)), buttonLines(listOf(174, 133), available = 400, gap = 8))

    @Test
    fun aLongerButtonGetsMoreOfTheLineWhenHalfIsTooLittle() =
        assertEquals(listOf(listOf(188, 147)), buttonLines(listOf(174, 133), available = 343, gap = 8))

    @Test
    fun withoutRoomForBothEachGetsALineOfItsOwn() =
        assertEquals(listOf(listOf(272), listOf(272)), buttonLines(listOf(174, 133), available = 272, gap = 8))

    @Test
    fun aThirdButtonGoesUnderTheFirstTwo() =
        assertEquals(listOf(listOf(146, 146), listOf(300)), buttonLines(listOf(87, 125, 97), available = 300, gap = 8))

    @Test
    fun aButtonWiderThanTheScreenIsKeptWithinIt() =
        assertEquals(listOf(listOf(200), listOf(200)), buttonLines(listOf(260, 90), available = 200, gap = 8))

    @Test
    fun everyLineIsFilledToTheEdge() {
        for (available in 100..500) {
            for (line in buttonLines(listOf(87, 125, 97), available, gap = 8)) {
                assertEquals(available, line.sum() + 8 * (line.size - 1), "$available: $line")
            }
        }
    }

    @Test
    fun noButtonsIsNoLines() = assertEquals(emptyList(), buttonLines(emptyList(), available = 300, gap = 8))

    @Test
    fun aButtonBesideASwitchTakesWhatTheSwitchLeaves() =
        // issue #859 — Read (96) and Track / Peek (180) with 8 between fit in 359: Read gets 171.
        assertEquals(ButtonSwitchSplit(beside = true, button = 171, switch = 180), buttonBesideSwitch(96, 180, available = 359, gap = 8))

    @Test
    fun aButtonThatWouldWrapBesideTheSwitchGetsTheLineAndTheSwitchGoesUnder() =
        // issue #859 — the tablet's narrow book page: 96 + 8 + 180 = 284 > 260, so Read takes the
        // whole line rather than the 72 that squeezed it to a letter a line.
        assertEquals(ButtonSwitchSplit(beside = false, button = 260, switch = 180), buttonBesideSwitch(96, 180, available = 260, gap = 8))

    @Test
    fun anExactFitStaysSideBySide() =
        assertEquals(ButtonSwitchSplit(beside = true, button = 96, switch = 180), buttonBesideSwitch(96, 180, available = 284, gap = 8))

    @Test
    fun aSwitchWiderThanTheLineIsKeptWithinIt() =
        assertEquals(ButtonSwitchSplit(beside = false, button = 150, switch = 150), buttonBesideSwitch(96, 180, available = 150, gap = 8))

    @Test
    fun theButtonNeverGetsLessThanItWants() {
        for (available in 100..500) {
            val split = buttonBesideSwitch(96, 180, available, gap = 8)
            assertTrue(split.button >= 96 || split.button == available, "$available: $split")
            if (split.beside) assertEquals(available, split.button + 8 + split.switch)
        }
    }
}
