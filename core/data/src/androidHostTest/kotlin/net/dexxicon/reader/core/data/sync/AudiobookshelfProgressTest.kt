package net.dexxicon.reader.core.data.sync

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.JsonPrimitive
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.serverapi.browse.AbsMediaProgress
import org.junit.Test

/** issue #352 — what's read from and written to an Audiobookshelf progress record. */
class AudiobookshelfProgressTest {

    @Test
    fun listeningResumesAtTheServersTime() {
        val saved = AbsMediaProgress(currentTime = 90.5, duration = 362.0, progress = 0.25, lastUpdate = 7)

        val progress = saved.toNativeProgress(ContentFormat.AUDIOBOOK)

        assertThat(progress).isEqualTo(NativeProgress(0.25, positionMs = 90_500, updatedAtMillis = 7))
    }

    @Test
    fun aFinishedAudiobookStartsAgainAndAReadingOnlyRecordSaysNothingAboutListening() {
        assertThat(AbsMediaProgress(currentTime = 360.0, isFinished = true).toNativeProgress(ContentFormat.AUDIOBOOK))
            .isEqualTo(NativeProgress(1.0, positionMs = 0))
        assertThat(AbsMediaProgress(ebookProgress = 0.4).toNativeProgress(ContentFormat.AUDIOBOOK)).isNull()
    }

    @Test
    fun aPageComesBackForPdfsAndComicsOnly() {
        // The server may send the page as a string or a number.
        val saved = AbsMediaProgress(ebookProgress = 0.5, ebookLocation = JsonPrimitive("12"))

        assertThat(saved.toNativeProgress(ContentFormat.PDF)?.page).isEqualTo(12)
        assertThat(saved.copy(ebookLocation = JsonPrimitive(12)).toNativeProgress(ContentFormat.COMIC)?.page).isEqualTo(12)
        assertThat(saved.toNativeProgress(ContentFormat.EPUB)?.page).isNull()
        assertThat(AbsMediaProgress(currentTime = 5.0).toNativeProgress(ContentFormat.PDF)).isNull()
    }

    @Test
    fun aListeningSaveSendsTheTimeItsShareAndTheLength() {
        val update = audiobookshelfUpdate(ContentFormat.AUDIOBOOK, 0.25, 90_000, null)!!

        assertThat(update.currentTime).isEqualTo(90.0)
        assertThat(update.progress).isEqualTo(0.25)
        assertThat(update.duration).isEqualTo(360.0)
        assertThat(update.ebookProgress).isNull()
        assertThat(update.isFinished).isNull()
        // At the very start the length can't be worked out, so it's left alone.
        assertThat(audiobookshelfUpdate(ContentFormat.AUDIOBOOK, 0.0, 0, null)!!.duration).isNull()
    }

    @Test
    fun aReadingSaveSendsAPageOrACfiAndFinishesAtTheEnd() {
        assertThat(audiobookshelfUpdate(ContentFormat.PDF, 0.5, null, "12")!!.ebookLocation).isEqualTo("12")
        assertThat(audiobookshelfUpdate(ContentFormat.EPUB, 0.5, null, "epubcfi(/6/4!/2)")!!.ebookLocation)
            .isEqualTo("epubcfi(/6/4!/2)")
        // Anything else would break the server's own reader.
        assertThat(audiobookshelfUpdate(ContentFormat.EPUB, 0.5, null, """{"href":"c1.xhtml"}""")!!.ebookLocation).isNull()
        assertThat(audiobookshelfUpdate(ContentFormat.EPUB, 0.5, null, null)!!.isFinished).isNull()
        assertThat(audiobookshelfUpdate(ContentFormat.EPUB, 1.0, null, null)!!.isFinished).isTrue()
    }

    @Test
    fun markedUnreadForgetsTheRecordRatherThanRestoringTheLastPage() {
        assertThat(audiobookshelfUpdate(ContentFormat.COMIC, 0.0, null, "30")).isNull()
        assertThat(audiobookshelfUpdate(ContentFormat.COMIC, 0.0, null, "1")).isNotNull()
    }
}
