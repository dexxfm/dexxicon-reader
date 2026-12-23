package net.dexxicon.reader.core.designsystem.theme

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** issue #899 — the app's font has the letters of the languages it's meant to, in every weight. */
class AppFontLettersTest {
    private val fonts = File("src/commonMain/composeResources/font").listFiles { f -> f.extension == "ttf" }.orEmpty().sortedBy { it.name }

    @Test
    fun everyWeightHasTheLettersOfTheseLanguages() {
        assertEquals(5, fonts.size)
        val wanted = "Middlemarch, Çağrı, Łódź, Příliš" + // had already
            "Война и мир. Фёдор Достоевский. Їжак, Ґанок. № 5, 100 ₽" +
            "Αλέξης Ζορμπάς. Η ιστορία μιας φιλίας στην Κρήτη. ΐ ΰ Ά" +
            "Truyện Kiều. Nguyễn Du. Dế Mèn phiêu lưu ký. Ươm mầm, Đặng, ỡ ử ỷ ỗ ẵ ặ"
        for (font in fonts) assertEquals(font.name, "", wanted.filterNot { it.code in letters(font) })
    }

    /** The characters in a font's `cmap`, from its Unicode table for the first 65,536 (format 4). */
    private fun letters(font: File): Set<Int> {
        val bytes = font.readBytes()
        fun u16(at: Int) = ((bytes[at].toInt() and 0xFF) shl 8) or (bytes[at + 1].toInt() and 0xFF)
        fun u32(at: Int) = (u16(at) shl 16) or u16(at + 2)
        val cmap = (0 until u16(4)).map { 12 + it * 16 }.first { String(bytes, it, 4, Charsets.US_ASCII) == "cmap" }.let { u32(it + 8) }
        val table = (0 until u16(cmap + 2)).map { cmap + u32(cmap + 4 + it * 8 + 4) }.first { u16(it) == 4 }
        val segments = u16(table + 6) / 2
        val ends = table + 14
        val starts = ends + segments * 2 + 2
        return (0 until segments).flatMap { u16(starts + it * 2)..u16(ends + it * 2) }.toSet()
    }
}
