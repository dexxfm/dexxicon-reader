package net.dexxicon.reader.core.reader

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.CRC32

/**
 * issue #923 — a CBR's pages are read straight from it, one at a time, whichever way it was made.
 * The two-page fixtures are stored archives made by `comics/make_rar_fixtures.py` (issue #501:
 * junrar 7.x couldn't read RAR5); the packed and solid ones come from
 * `comics/make_packed_rar_fixtures.py`.
 */
class RarComicTest {

    @get:Rule val tmp = TemporaryFolder()

    private val unpackedDir by lazy { File(tmp.root, "pages") }

    private fun fixture(name: String): File = tmp.newFile(name).apply {
        writeBytes(RarComicTest::class.java.classLoader!!.getResourceAsStream("comics/$name")!!.use { it.readBytes() })
    }

    /** Page [n] of the packed fixtures. */
    private fun page(n: Int) = ByteArray(3000 + n) { i -> ((i * (n + 2) + i / 13) % 251).toByte() }

    private fun path(n: Int) = "Issue 1/page$n.jpg"

    private fun ByteArray.crc(): Long = CRC32().also { it.update(this) }.value

    /** Counts the bytes read from [file]. */
    private class Counted(file: File, private val source: FileRarSource = FileRarSource(file)) : RarSource by source {
        var read = 0L
        override fun read(position: Long, buffer: ByteArray, offset: Int, count: Int): Int =
            source.read(position, buffer, offset, count).also { if (it > 0) read += it }
    }

    @Test
    fun `both RAR versions are recognised, a ZIP is not`() {
        assertThat(isRarArchive(fixture("rar4.cbr"))).isTrue()
        assertThat(isRarArchive(fixture("rar5.cbr"))).isTrue()
        val zip = tmp.newFile("plain.cbz").apply { writeBytes(byteArrayOf(0x50, 0x4B, 3, 4, 0, 0, 0, 0)) }
        assertThat(isRarArchive(zip)).isFalse()
    }

    @Test
    fun `stored pages read as they are`() {
        for (name in listOf("rar4.cbr", "rar5.cbr")) {
            RarComic(FileRarSource(fixture(name)), unpackedDir).use { comic ->
                assertThat(comic.paths).containsExactly("page01.png", "page02.png").inOrder()
                assertThat(comic.page("page02.png")!!.crc()).isEqualTo(0xd48b806dL)
                assertThat(comic.page("page01.png")!!.crc()).isEqualTo(0x7832113fL)
                assertThat(comic.page("page03.png")).isNull()
            }
        }
    }

    @Test
    fun `packed pages read in any order, and only the pages are listed`() {
        for (name in listOf("packed-rar4.cbr", "packed-rar5.cbr")) {
            RarComic(FileRarSource(fixture(name)), unpackedDir).use { comic ->
                assertThat(comic.paths).containsExactlyElementsIn((1..5).map(::path)).inOrder()
                for (n in listOf(4, 5, 3, 1, 2, 4)) assertThat(comic.page(path(n))).isEqualTo(page(n))
            }
        }
    }

    @Test
    fun `a solid archive's pages read in any order too`() {
        for (name in listOf("solid-rar4.cbr", "solid-rar5.cbr")) {
            RarComic(FileRarSource(fixture(name)), unpackedDir).use { comic ->
                for (n in listOf(3, 4, 2, 5, 1, 3)) assertThat(comic.page(path(n))).isEqualTo(page(n))
                assertThat(unpackedDir.exists()).isTrue()
            }
            assertThat(unpackedDir.exists()).isFalse()
        }
    }

    @Test
    fun `opening reads only the headers, and a page only itself`() {
        for (name in listOf("packed-rar4.cbr", "packed-rar5.cbr")) {
            val file = fixture(name)
            val source = Counted(file)
            RarComic(source, unpackedDir).use { comic ->
                assertThat(source.read).isLessThan(1_000)
                source.read = 0
                comic.page(path(5))
                assertThat(source.read).isLessThan(4_000)
            }
            assertThat(file.length()).isGreaterThan(14_000)
        }
    }

    @Test
    fun `one damaged page leaves the rest readable`() {
        val file = fixture("packed-rar5.cbr")
        val bytes = file.readBytes()
        // In the third page's data: the archive is six files of much the same size.
        for (i in bytes.size / 2 until bytes.size / 2 + 40) bytes[i] = 0
        file.writeBytes(bytes)
        RarComic(FileRarSource(file), unpackedDir).use { comic ->
            assertThat(runCatching { comic.page(path(3)) }.getOrNull()).isNull()
            for (n in listOf(4, 5, 1, 2)) assertThat(comic.page(path(n))).isEqualTo(page(n))
        }
    }
}
