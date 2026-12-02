package net.dexxicon.reader.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HighlightColorTest {

    @Test
    fun `fromHex round-trips every colour, case-insensitively`() {
        for (color in HighlightColor.entries) {
            assertThat(HighlightColor.fromHex(color.serverHex)).isEqualTo(color)
            assertThat(HighlightColor.fromHex(color.serverHex.lowercase())).isEqualTo(color)
        }
    }

    @Test
    fun `fromHex defaults to yellow for null or malformed`() {
        assertThat(HighlightColor.fromHex(null)).isEqualTo(HighlightColor.YELLOW)
        assertThat(HighlightColor.fromHex("yellowish")).isEqualTo(HighlightColor.YELLOW)
        assertThat(HighlightColor.fromHex("#12345")).isEqualTo(HighlightColor.YELLOW)
    }

    @Test
    fun `other palettes map to the nearest of ours (issue 266)`() {
        // BookOrbit's ANNOTATION_HIGHLIGHT_COLORS
        assertThat(HighlightColor.fromHex("#4ADE80")).isEqualTo(HighlightColor.BOOKORBIT_GREEN)
        assertThat(HighlightColor.fromHex("#38BDF8")).isEqualTo(HighlightColor.BOOKORBIT_BLUE)
        assertThat(HighlightColor.fromHex("#C084FC")).isEqualTo(HighlightColor.BOOKORBIT_PURPLE)
        // KOReader's exact yellow
        assertThat(HighlightColor.fromHex("#FFFF33")).isEqualTo(HighlightColor.YELLOW)
    }

    @Test
    fun `argb values are fully opaque`() {
        for (color in HighlightColor.entries) {
            assertThat(color.argb ushr 24).isEqualTo(0xFF)
        }
    }

    @Test
    fun `every BookOrbit palette color round trips exactly`() {
        val palette = listOf(
            "#FACC15", "#4ADE80", "#38BDF8", "#F472B6", "#FB923C",
            "#F87171", "#84CC16", "#22D3EE", "#C084FC", "#9CA3AF",
        )
        for (hex in palette) {
            assertThat(HighlightColor.fromHex(hex).serverHex).isEqualTo(hex)
        }
    }

    @Test
    fun `all BookOrbit styles round trip`() {
        for (value in listOf("highlight", "underline", "strikethrough", "squiggly", "invert")) {
            assertThat(HighlightStyle.fromServer(value).serverValue).isEqualTo(value)
        }
    }

    @Test
    fun `BookOrbit books offer its own palette in order, other servers the original five`() {
        assertThat(HighlightColor.palette(ServerType.BOOKORBIT).map { it.serverHex }).containsExactly(
            "#FACC15", "#4ADE80", "#38BDF8", "#F472B6", "#FB923C",
            "#F87171", "#84CC16", "#22D3EE", "#C084FC", "#9CA3AF",
        ).inOrder()
        val others: List<ServerType?> = ServerType.entries.filter { it != ServerType.BOOKORBIT } + null
        for (type in others) {
            assertThat(HighlightColor.palette(type)).containsExactly(
                HighlightColor.YELLOW, HighlightColor.GREEN, HighlightColor.BLUE,
                HighlightColor.PINK, HighlightColor.PURPLE,
            ).inOrder()
        }
    }

    @Test
    fun `labels are plain names, unique within each palette`() {
        for (type in listOf(ServerType.BOOKORBIT, null)) {
            val labels = HighlightColor.palette(type).map { it.label }
            assertThat(labels).containsNoDuplicates()
            assertThat(labels.none { it.contains("BookOrbit", ignoreCase = true) }).isTrue()
        }
    }

    @Test
    fun `a colour from outside the palette stays selectable`() {
        val bookOrbit = HighlightColor.palette(ServerType.BOOKORBIT)
        assertThat(HighlightColor.choices(bookOrbit, HighlightColor.CYAN)).isEqualTo(bookOrbit)
        assertThat(HighlightColor.choices(bookOrbit, HighlightColor.GREEN)).isEqualTo(bookOrbit + HighlightColor.GREEN)
    }
}
