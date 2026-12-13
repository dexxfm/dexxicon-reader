package net.dexxicon.reader.shared.catalog

import kotlin.test.Test
import kotlin.test.assertEquals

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
}
