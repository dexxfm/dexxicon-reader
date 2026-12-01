package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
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
}
