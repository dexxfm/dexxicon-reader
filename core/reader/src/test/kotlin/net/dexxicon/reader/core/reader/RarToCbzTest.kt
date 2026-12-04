package net.dexxicon.reader.core.reader

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

/**
 * Issue #501: CBR comics are repacked as CBZ with junrar. junrar 7.x threw on RAR5 archives,
 * so a RAR5 CBR couldn't open on Android. The fixtures are two-page stored archives made by
 * `comics/make_rar_fixtures.py`.
 */
class RarToCbzTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun fixture(name: String): File {
        val file = tmp.newFile(name)
        javaClass.classLoader!!.getResourceAsStream("comics/$name")!!.use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        return file
    }

    private fun pagesOf(cbz: File): List<Triple<String, Long, Long>> =
        ZipFile(cbz).use { zip ->
            zip.entries().toList().map { Triple(it.name, it.size, zip.getInputStream(it).readBytes().crc()) }
        }

    private fun ByteArray.crc(): Long = java.util.zip.CRC32().also { it.update(this) }.value

    private val expectedPages = listOf(
        Triple("page01.png", 1600L, 0x7832113fL),
        Triple("page02.png", 1703L, 0xd48b806dL),
    )

    @Test
    fun `both RAR versions are recognised, a ZIP is not`() {
        assertThat(isRarArchive(fixture("rar4.cbr"))).isTrue()
        assertThat(isRarArchive(fixture("rar5.cbr"))).isTrue()
        val zip = tmp.newFile("plain.cbz").apply { writeBytes(byteArrayOf(0x50, 0x4B, 3, 4, 0, 0, 0, 0)) }
        assertThat(isRarArchive(zip)).isFalse()
    }

    @Test
    fun `a RAR4 comic becomes a CBZ with every page`() {
        val out = File(tmp.root, "rar4.cbz")
        rarToCbz(fixture("rar4.cbr"), out)
        assertThat(pagesOf(out)).containsExactlyElementsIn(expectedPages).inOrder()
        assertThat(File(tmp.root, "rar4.cbz.part").exists()).isFalse()
    }

    @Test
    fun `a RAR5 comic becomes a CBZ with every page`() {
        val out = File(tmp.root, "rar5.cbz")
        rarToCbz(fixture("rar5.cbr"), out)
        assertThat(pagesOf(out)).containsExactlyElementsIn(expectedPages).inOrder()
        assertThat(File(tmp.root, "rar5.cbz.part").exists()).isFalse()
    }

    @Test
    fun `the cache folder is made again if it was cleared`() {
        val out = File(tmp.root, "comic-cbz/rar5.cbz")
        assertThat(out.parentFile!!.exists()).isFalse()
        rarToCbz(fixture("rar5.cbr"), out)
        assertThat(pagesOf(out)).containsExactlyElementsIn(expectedPages).inOrder()
    }
}
