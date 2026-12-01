package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.data.media.audioTypeOfFile
import net.dexxicon.reader.core.data.media.audioTypeOfHeader
import net.dexxicon.reader.core.data.media.castBlockFor
import net.dexxicon.reader.core.data.media.castMimeType
import net.dexxicon.reader.core.media.CastBlock
import org.junit.Test

class CastSourceTest {
    @Test
    fun `a single file can be cast`() {
        assertThat(castBlockFor(fileCount = 0)).isNull()
        assertThat(castBlockFor(fileCount = 1)).isNull()
    }

    @Test
    fun `a book of several files can't be cast`() {
        assertThat(castBlockFor(fileCount = 31)).isEqualTo(CastBlock.SEVERAL_FILES)
    }

    @Test
    fun `the server's type comes first`() {
        assertThat(castMimeType("audio/mpeg", "m4b")).isEqualTo("audio/mpeg")
        assertThat(castMimeType("audio/x-m4b", null)).isEqualTo("audio/mp4")
    }

    @Test
    fun `the extension settles a format name`() {
        assertThat(castMimeType("AUDIOBOOK", "mp3")).isEqualTo("audio/mpeg")
        assertThat(castMimeType("AUDIOBOOK", "m4b")).isEqualTo("audio/mp4")
    }

    @Test
    fun `nothing known is no type`() {
        assertThat(castMimeType("AUDIOBOOK", null)).isNull()
        assertThat(castMimeType(null, "xyz")).isNull()
    }

    private fun header(text: String) = ByteArray(text.length) { text[it].code.toByte() }

    @Test
    fun `a downloaded file's start names its type`() {
        assertThat(audioTypeOfHeader(header("\u0000\u0000\u0000\u0020ftypM4B "))).isEqualTo("audio/mp4")
        assertThat(audioTypeOfHeader(header("ID3\u0004\u0000"))).isEqualTo("audio/mpeg")
        assertThat(audioTypeOfHeader(header("OggS\u0000"))).isEqualTo("audio/ogg")
        assertThat(audioTypeOfHeader(header("fLaC\u0000"))).isEqualTo("audio/flac")
        assertThat(audioTypeOfHeader(header("RIFF\u0000\u0000\u0000\u0000WAVE"))).isEqualTo("audio/wav")
    }

    @Test
    fun `audio frames without a tag`() {
        assertThat(audioTypeOfHeader(header("\u00ff\u00fb\u0090\u0000"))).isEqualTo("audio/mpeg")
        assertThat(audioTypeOfHeader(header("\u00ff\u00f1\u0050\u0080"))).isEqualTo("audio/aac")
    }

    @Test
    fun `an unknown or empty start names nothing`() {
        assertThat(audioTypeOfHeader(ByteArray(0))).isNull()
        assertThat(audioTypeOfHeader(header("PK\u0003\u0004"))).isNull()
        assertThat(audioTypeOfHeader(header("\u00ff\u00d8\u00ff\u00e0"))).isNull()
    }

    @Test
    fun `a file is read for it, whatever it is called`() {
        val file = java.io.File.createTempFile("book", ".m4b").apply { deleteOnExit() }
        file.writeBytes(header("ID3\u0004\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000"))

        assertThat(audioTypeOfFile(file)).isEqualTo("audio/mpeg")
        assertThat(audioTypeOfFile(java.io.File(file.path + ".missing"))).isNull()
    }
}
