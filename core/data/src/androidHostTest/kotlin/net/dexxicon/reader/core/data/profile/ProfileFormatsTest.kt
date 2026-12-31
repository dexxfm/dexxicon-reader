package net.dexxicon.reader.core.data.profile

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import net.dexxicon.reader.core.common.profile.ProfileSpace
import net.dexxicon.reader.core.data.BookFormatChoices
import net.dexxicon.reader.core.database.DexxiconDatabase
import net.dexxicon.reader.core.database.entity.DownloadEntity
import net.dexxicon.reader.core.database.entity.ReadingProgressEntity
import net.dexxicon.reader.core.database.getDatabaseBuilder
import net.dexxicon.reader.core.datastore.AppPreferencesStore
import net.dexxicon.reader.core.datastore.PlatformStorageContext
import net.dexxicon.reader.core.model.ContentFormat
import net.dexxicon.reader.core.model.DownloadStatus
import net.dexxicon.reader.core.model.FormatCopy
import net.dexxicon.reader.core.model.ReadingProgress
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * issue #937 — a book's formats (issue #932) in two profiles, on the files the app really uses:
 * the pick, the reading position and the download of one never show in the other, even for the
 * same book of the same server.
 */
@RunWith(RobolectricTestRunner::class)
class ProfileFormatsTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val open = mutableListOf<DexxiconDatabase>()
    private val epub = FormatCopy.idOf("42", ContentFormat.EPUB)
    private val pdf = FormatCopy.idOf("42", ContentFormat.PDF)

    /** What the app opens when it starts as [id]. */
    private inner class Opened(id: String) {
        val db: DexxiconDatabase
        val formats: BookFormatChoices

        init {
            ProfileSpace.active = id
            db = getDatabaseBuilder(context).build().also(open::add)
            val preferences = AppPreferencesStore(PlatformStorageContext(context))
            formats = BookFormatChoices(
                chosen = preferences.bookFormats,
                store = preferences::setBookFormat,
                progress = db.readingProgressDao().observeAll().map { all -> all.associate { it.key to it.toDomain() } },
                downloads = db.downloadDao().observeAll().map { all -> all.map { it.toDomain() } },
            )
        }

        suspend fun read(bookId: String) = db.readingProgressDao()
            .upsert(ReadingProgressEntity.fromDomain(ReadingProgress("s", bookId, percent = 0.4, updatedAt = 1)))

        suspend fun download(bookId: String, format: ContentFormat) = db.downloadDao().upsert(
            DownloadEntity.new("s", bookId, "Fall", emptyList(), null, null, format, "https://s.test/42")
                .copy(status = DownloadStatus.DONE.name),
        )
    }

    @After
    fun tearDown() {
        ProfileSpace.active = ProfileSpace.FIRST
        open.forEach { it.close() }
    }

    @Test
    fun `a format picked in one profile isn't picked in the other`() = runBlocking {
        val mine = Opened(ProfileSpace.FIRST)
        val kids = Opened("1a2b3c4d")
        mine.formats.choose("s", pdf)
        assertThat(kids.formats.knownId("s", "42")).isNull()
        kids.formats.choose("s", epub)
        assertThat(mine.formats.knownId("s", "42")).isEqualTo(pdf)
        assertThat(kids.formats.knownId("s", "42")).isEqualTo(epub)
    }

    @Test
    fun `a format read or downloaded in one profile is unknown to the other`() = runBlocking {
        val mine = Opened(ProfileSpace.FIRST)
        val kids = Opened("1a2b3c4d")
        mine.read(pdf)
        mine.download(pdf, ContentFormat.PDF)
        assertThat(mine.formats.knownId("s", "42")).isEqualTo(pdf)
        assertThat(mine.formats.downloadIds("s", "42")).containsExactly(pdf)
        assertThat(kids.formats.knownId("s", "42")).isNull()
        assertThat(kids.formats.downloadIds("s", "42")).isEmpty()
        assertThat(kids.db.readingProgressDao().all()).isEmpty()
    }
}
