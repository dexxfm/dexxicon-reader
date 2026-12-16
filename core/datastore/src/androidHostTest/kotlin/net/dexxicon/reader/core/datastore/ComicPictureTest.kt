package net.dexxicon.reader.core.datastore

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** issue #622 — picture settings: saved as text, and the comic's own over its series' over all comics'. */
class ComicPictureTest {
    private val trim = ComicPicture(trimBorders = true)
    private val restore = ComicPicture(restoreFaded = true, sharpen = ComicPictureLevel.LOW)
    private val noise = ComicPicture(reduceNoise = ComicPictureLevel.HIGH)

    @Test
    fun `settings survive being saved and read back`() {
        val all = ComicPicture(true, true, ComicPictureLevel.HIGH, ComicPictureLevel.LOW)
        assertThat(ComicPicture.decode(all.encode())).isEqualTo(all)
        assertThat(ComicPicture.ORIGINAL.encode()).isEmpty()
        assertThat(ComicPicture.decode("")).isEqualTo(ComicPicture.ORIGINAL)
        // Something a later version might add is ignored, not an error.
        assertThat(ComicPicture.decode("trim,moire=HIGH,sharpen=EXTREME")).isEqualTo(trim)
    }

    @Test
    fun `the comic's own settings come first, then its series', then all comics'`() {
        assertThat(resolveComicPicture(trim, restore, noise, hasSeries = true))
            .isEqualTo(ComicPictureChoice(trim, ComicPictureScope.COMIC, true))
        assertThat(resolveComicPicture(null, restore, noise, hasSeries = true))
            .isEqualTo(ComicPictureChoice(restore, ComicPictureScope.SERIES, true))
        assertThat(resolveComicPicture(null, null, noise, hasSeries = true))
            .isEqualTo(ComicPictureChoice(noise, ComicPictureScope.ALL, true))
    }

    @Test
    fun `nothing saved shows the original, and changes go to the series`() {
        assertThat(resolveComicPicture(null, null, null, hasSeries = true))
            .isEqualTo(ComicPictureChoice(ComicPicture.ORIGINAL, ComicPictureScope.SERIES, true))
        // Without a series, to the comic.
        assertThat(resolveComicPicture(null, null, null, hasSeries = false))
            .isEqualTo(ComicPictureChoice(ComicPicture.ORIGINAL, ComicPictureScope.COMIC, false))
        // A series' settings don't apply to a comic without one.
        assertThat(resolveComicPicture(null, restore, noise, hasSeries = false).picture).isEqualTo(noise)
    }

    @Test
    fun `a wider Use for drops this comic's narrower settings`() {
        assertThat(comicPictureEdit(trim, ComicPictureScope.COMIC, hasSeries = true))
            .isEqualTo(ComicPictureEdit(writeComic = trim))
        assertThat(comicPictureEdit(trim, ComicPictureScope.SERIES, hasSeries = true))
            .isEqualTo(ComicPictureEdit(writeSeries = trim, removeComic = true))
        assertThat(comicPictureEdit(trim, ComicPictureScope.ALL, hasSeries = true))
            .isEqualTo(ComicPictureEdit(writeAll = trim, removeComic = true, removeSeries = true))
        // This series without a series is This comic.
        assertThat(comicPictureEdit(trim, ComicPictureScope.SERIES, hasSeries = false))
            .isEqualTo(ComicPictureEdit(writeComic = trim))
    }

    @Test
    fun `each edit reads back as the choice it made`() {
        for (scope in ComicPictureScope.entries) {
            var comic: ComicPicture? = restore
            var series: ComicPicture? = noise
            var all: ComicPicture? = null
            val edit = comicPictureEdit(trim, scope, hasSeries = true)
            edit.writeComic?.let { comic = it }
            edit.writeSeries?.let { series = it }
            edit.writeAll?.let { all = it }
            if (edit.removeComic) comic = null
            if (edit.removeSeries) series = null
            assertThat(resolveComicPicture(comic, series, all, hasSeries = true))
                .isEqualTo(ComicPictureChoice(trim, scope, true))
        }
    }
}
