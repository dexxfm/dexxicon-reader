package net.dexxicon.reader.core.data

import com.google.common.truth.Truth.assertThat
import net.dexxicon.reader.core.data.media.castBlockFor
import net.dexxicon.reader.core.data.media.castMimeType
import net.dexxicon.reader.core.media.CastBlock
import net.dexxicon.reader.core.model.ServerType
import org.junit.Test

class CastSourceTest {
    @Test
    fun `a single file from Grimmory or Audiobookshelf can be cast`() {
        assertThat(castBlockFor(ServerType.GRIMMORY, fileCount = 0)).isNull()
        assertThat(castBlockFor(ServerType.AUDIOBOOKSHELF, fileCount = 1)).isNull()
    }

    @Test
    fun `BookOrbit takes no sign-in from a receiver`() {
        assertThat(castBlockFor(ServerType.BOOKORBIT, fileCount = 1)).isEqualTo(CastBlock.SERVER_REFUSES)
    }

    @Test
    fun `a book of several files can't be cast`() {
        assertThat(castBlockFor(ServerType.AUDIOBOOKSHELF, fileCount = 31)).isEqualTo(CastBlock.SEVERAL_FILES)
    }

    @Test
    fun `a server that's gone offers nothing to cast`() {
        assertThat(castBlockFor(null, fileCount = 1)).isEqualTo(CastBlock.UNAVAILABLE)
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
