package net.dexxicon.reader.feature.reader.epub

import android.content.ContextWrapper
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.dexxicon.reader.core.datastore.AppPreferencesStore
import net.dexxicon.reader.core.datastore.AppTheme
import net.dexxicon.reader.core.datastore.EpubMarginPreset
import net.dexxicon.reader.core.datastore.PlatformStorageContext
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.datastore.ReaderBarItem
import net.dexxicon.reader.core.datastore.ReaderBarLocation
import net.dexxicon.reader.core.datastore.ReaderBarSelection
import net.dexxicon.reader.core.datastore.ReaderFitMode
import net.dexxicon.reader.core.datastore.ReaderScreenRefresh
import net.dexxicon.reader.core.datastore.ReaderPageTurn
import net.dexxicon.reader.core.datastore.ReaderTheme
import net.dexxicon.reader.shared.reader.PageTurnQuestion
import net.dexxicon.reader.shared.settings.applyAppTheme
import net.dexxicon.reader.shared.settings.applyEinkDeviceDefault
import net.dexxicon.reader.core.datastore.ReaderPreferencesStore
import net.dexxicon.reader.core.datastore.readerPreferencesFilePath
import okio.Path.Companion.toPath
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderPreferencesMigrationTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `keep screen on defaults off and persists when other settings change`() = runBlocking {
        val store = ReaderPreferencesStore(storageContext())
        assertThat(store.preferences.first().keepScreenOnWhileReading).isFalse()
        store.update { it.copy(keepScreenOnWhileReading = true) }
        store.update { it.copy(theme = ReaderTheme.DARK) }
        assertThat(store.preferences.first().keepScreenOnWhileReading).isTrue()
        store.update { it.copy(keepScreenOnWhileReading = false) }
        assertThat(store.preferences.first().keepScreenOnWhileReading).isFalse()
    }

    @Test
    fun `bar selections persist in selection order and can be moved or removed`() = runBlocking {
        val store = ReaderPreferencesStore(storageContext())

        store.update {
            it.copy(barItems = emptyList())
                .withBarItem(ReaderBarItem.BOOK_TITLE, ReaderBarLocation.TOP_LEFT)
                .withBarItem(ReaderBarItem.AUTHOR_NAMES, ReaderBarLocation.TOP_LEFT)
                .withBarItem(ReaderBarItem.BOOK_PAGE, ReaderBarLocation.BOTTOM_RIGHT)
        }
        val initial = store.preferences.first()
        assertThat(initial.barItems).containsExactly(
            ReaderBarSelection(ReaderBarItem.BOOK_TITLE, ReaderBarLocation.TOP_LEFT),
            ReaderBarSelection(ReaderBarItem.AUTHOR_NAMES, ReaderBarLocation.TOP_LEFT),
            ReaderBarSelection(ReaderBarItem.BOOK_PAGE, ReaderBarLocation.BOTTOM_RIGHT),
        ).inOrder()

        store.update {
            it.withBarItem(ReaderBarItem.BOOK_TITLE, ReaderBarLocation.TOP_LEFT)
        }
        assertThat(store.preferences.first().barItems).isEqualTo(initial.barItems)

        store.update {
            it.withBarItem(ReaderBarItem.BOOK_TITLE, ReaderBarLocation.BOTTOM_RIGHT)
                .withBarItem(ReaderBarItem.AUTHOR_NAMES, ReaderBarLocation.OFF)
        }
        assertThat(store.preferences.first().barItems).containsExactly(
            ReaderBarSelection(ReaderBarItem.BOOK_PAGE, ReaderBarLocation.BOTTOM_RIGHT),
            ReaderBarSelection(ReaderBarItem.BOOK_TITLE, ReaderBarLocation.BOTTOM_RIGHT),
        ).inOrder()
    }

    @Test
    fun `the brightness drag is on until it is turned off`() = runBlocking {
        val store = ReaderPreferencesStore(storageContext())
        assertThat(store.preferences.first().brightnessGesture).isTrue()
        store.update { it.copy(brightnessGesture = false) }
        store.update { it.copy(theme = ReaderTheme.DARK) }
        assertThat(store.preferences.first().brightnessGesture).isFalse()
    }

    @Test
    fun `invalid bar selections do not prevent other preferences from loading`() = runBlocking {
        val context = storageContext()
        val job = SupervisorJob()
        val dataStore = PreferenceDataStoreFactory.createWithPath(
            scope = CoroutineScope(job + Dispatchers.IO),
            produceFile = { readerPreferencesFilePath(context).toPath() },
        )
        dataStore.edit {
            it[stringPreferencesKey("reader_bar_items")] =
                "BOOK_TITLE:TOP_LEFT;UNKNOWN:TOP_RIGHT;BOOK_TITLE:BOTTOM_LEFT;BOOK_PAGE:OFF"
            it[stringPreferencesKey("theme")] = "DARK"
        }
        job.cancelAndJoin()
        val preferences = ReaderPreferencesStore(context).preferences.first()
        assertThat(preferences.barItems).containsExactly(
            ReaderBarSelection(ReaderBarItem.BOOK_TITLE, ReaderBarLocation.TOP_LEFT),
        )
        assertThat(preferences.theme.name).isEqualTo("DARK")
    }

    @Test
    fun `issue 686 - always show header and footer is off until turned on, and is kept`() = runBlocking {
        val store = ReaderPreferencesStore(storageContext())
        assertThat(store.preferences.first().alwaysShowBars).isFalse()
        store.update { it.copy(alwaysShowBars = true) }
        assertThat(store.preferences.first().alwaysShowBars).isTrue()
        store.update { it.copy(theme = ReaderTheme.DARK) }
        assertThat(store.preferences.first().alwaysShowBars).isTrue()
        store.update { it.copy(alwaysShowBars = false) }
        assertThat(store.preferences.first().alwaysShowBars).isFalse()
    }

    @Test
    fun `issue 687 - nothing saved shows the default footer and no header`() = runBlocking {
        val store = ReaderPreferencesStore(storageContext())
        assertThat(store.preferences.first().barItems).containsExactly(
            ReaderBarSelection(ReaderBarItem.CHAPTER_NUMBER, ReaderBarLocation.BOTTOM_LEFT),
            ReaderBarSelection(ReaderBarItem.CHAPTER_TITLE, ReaderBarLocation.BOTTOM_CENTER),
            ReaderBarSelection(ReaderBarItem.BOOK_PAGE, ReaderBarLocation.BOTTOM_RIGHT),
            ReaderBarSelection(ReaderBarItem.BOOK_PROGRESS, ReaderBarLocation.BOTTOM_RIGHT),
        ).inOrder()
        assertThat(ReaderDisplayPreferences().barItems).isEqualTo(ReaderDisplayPreferences.DEFAULT_BAR_ITEMS)
    }

    @Test
    fun `issue 687 - saving other settings keeps following the default bars`() = runBlocking {
        val store = ReaderPreferencesStore(storageContext())
        store.update { it.copy(theme = ReaderTheme.SEPIA) }
        assertThat(store.preferences.first().barItems).isEqualTo(ReaderDisplayPreferences.DEFAULT_BAR_ITEMS)
        // The defaults aren't written down, so a later change of defaults reaches this reader too.
        assertThat(store.exportForBackup()).doesNotContainKey("reader_bar_items")
    }

    @Test
    fun `issue 687 - all bars off stays off`() = runBlocking {
        val store = ReaderPreferencesStore(storageContext())
        store.update { prefs ->
            ReaderDisplayPreferences.DEFAULT_BAR_ITEMS.fold(prefs) { p, s -> p.withBarItem(s.item, ReaderBarLocation.OFF) }
        }
        assertThat(store.preferences.first().barItems).isEmpty()
        store.update { it.copy(theme = ReaderTheme.DARK) }
        assertThat(store.preferences.first().barItems).isEmpty()
    }

    @Test
    fun `issue 687 - bars saved by an unreleased build give way to the defaults`() = runBlocking {
        val context = storageContext()
        val job = SupervisorJob()
        val dataStore = PreferenceDataStoreFactory.createWithPath(
            scope = CoroutineScope(job + Dispatchers.IO),
            produceFile = { readerPreferencesFilePath(context).toPath() },
        )
        // Builds before #687 wrote "" with every save, whether or not the bars were touched.
        dataStore.edit { it[stringPreferencesKey("bar_items")] = "" }
        job.cancelAndJoin()
        val store = ReaderPreferencesStore(context)
        assertThat(store.preferences.first().barItems).isEqualTo(ReaderDisplayPreferences.DEFAULT_BAR_ITEMS)
        store.update { it.copy(theme = ReaderTheme.DARK) }
        assertThat(store.exportForBackup()).doesNotContainKey("bar_items")
    }

    @Test
    fun `legacy fit seeds independent PDF and comic settings`() = runBlocking {
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getFilesDir() = temporaryFolder.root
        }
        val storageContext = PlatformStorageContext(context)
        val job = SupervisorJob()
        val legacy = PreferenceDataStoreFactory.createWithPath(
            scope = CoroutineScope(job + Dispatchers.IO),
            produceFile = { readerPreferencesFilePath(storageContext).toPath() },
        )
        legacy.edit { it[stringPreferencesKey("fit_mode")] = ReaderFitMode.PAGE_WIDTH.name }
        job.cancelAndJoin()

        val store = ReaderPreferencesStore(storageContext)
        val initial = store.preferences.first()
        assertThat(initial.pdfFitMode).isEqualTo(ReaderFitMode.PAGE_WIDTH)
        assertThat(initial.comicFitMode).isEqualTo(ReaderFitMode.PAGE_WIDTH)
        assertThat(initial.epubMarginPreset).isEqualTo(EpubMarginPreset.WIDTH)
        assertThat(initial.epubMarginTop).isEqualTo(5)
        assertThat(initial.epubMarginBottom).isEqualTo(5)
        assertThat(initial.epubMarginLeft).isEqualTo(5)
        assertThat(initial.epubMarginRight).isEqualTo(5)

        store.update {
            it.copy(
                pdfFitMode = ReaderFitMode.PAGE_FIT,
                epubMarginTop = 0,
                epubMarginBottom = 0,
                epubMarginLeft = 100,
                epubMarginRight = -1,
            )
        }
        val changed = store.preferences.first()
        assertThat(changed.pdfFitMode).isEqualTo(ReaderFitMode.PAGE_FIT)
        assertThat(changed.comicFitMode).isEqualTo(ReaderFitMode.PAGE_WIDTH)
        assertThat(changed.epubMarginTop).isEqualTo(0)
        assertThat(changed.epubMarginBottom).isEqualTo(0)
        assertThat(changed.epubMarginLeft).isEqualTo(ReaderDisplayPreferences.MAX_EPUB_MARGIN)
        assertThat(changed.epubMarginRight).isEqualTo(0)

        store.update { it.copy(comicFitMode = ReaderFitMode.PAGE_HEIGHT) }
        val normalized = store.preferences.first()
        assertThat(normalized.pdfFitMode).isEqualTo(ReaderFitMode.PAGE_FIT)
        assertThat(normalized.comicFitMode).isEqualTo(ReaderFitMode.PAGE_FIT)
        assertThat(normalized.epubMarginTop).isEqualTo(0)
        assertThat(normalized.epubMarginBottom).isEqualTo(0)
        // Once saved, the preset no longer follows the old key.
        assertThat(normalized.epubMarginPreset).isEqualTo(EpubMarginPreset.WIDTH)
        store.update { it.withEpubMarginPreset(EpubMarginPreset.CUSTOM) }
        val custom = store.preferences.first()
        assertThat(custom.epubMarginPreset).isEqualTo(EpubMarginPreset.CUSTOM)
        assertThat(custom.epubCustomMarginsSet).isTrue()
        // The first Custom choice starts from the margins in effect (Width), not stale values.
        assertThat(custom.epubMargins).isEqualTo(EpubMarginPreset.WIDTH.margins)
    }

    @Test
    fun `nothing saved starts on the Default margins`() = runBlocking {
        val store = ReaderPreferencesStore(storageContext())
        assertThat(store.preferences.first().epubMarginPreset).isEqualTo(EpubMarginPreset.DEFAULT)
    }

    @Test
    fun `an old Fit choice keeps the Fit margins`() = runBlocking {
        val storageContext = storageContext()
        val job = SupervisorJob()
        val legacy = PreferenceDataStoreFactory.createWithPath(
            scope = CoroutineScope(job + Dispatchers.IO),
            produceFile = { readerPreferencesFilePath(storageContext).toPath() },
        )
        legacy.edit { it[stringPreferencesKey("fit_mode")] = ReaderFitMode.PAGE_FIT.name }
        job.cancelAndJoin()

        val store = ReaderPreferencesStore(storageContext)
        assertThat(store.preferences.first().epubMarginPreset).isEqualTo(EpubMarginPreset.FIT)
    }

    @Test
    fun `issue 613 - an older store reads the page-turn defaults and the new choices are kept`() = runBlocking {
        val storageContext = storageContext()
        val job = SupervisorJob()
        val legacy = PreferenceDataStoreFactory.createWithPath(
            scope = CoroutineScope(job + Dispatchers.IO),
            produceFile = { readerPreferencesFilePath(storageContext).toPath() },
        )
        legacy.edit { it[stringPreferencesKey("theme")] = ReaderTheme.SEPIA.name }
        job.cancelAndJoin()

        val store = ReaderPreferencesStore(storageContext)
        val old = store.preferences.first()
        assertThat(old.theme).isEqualTo(ReaderTheme.SEPIA)
        // issue #814 — no page turn saved: the new default, Curl.
        assertThat(old.pageTurn).isEqualTo(ReaderPageTurn.CURL)
        assertThat(old.screenRefresh).isEqualTo(ReaderScreenRefresh.EVERY_5_PAGES)
        assertThat(old.themeBeforeEink).isNull()

        // The app-wide E-ink choice, saved and read back.
        store.update { it.withAppEink().copy(screenRefresh = ReaderScreenRefresh.EVERY_PAGE) }
        val eink = store.preferences.first()
        assertThat(eink.theme).isEqualTo(ReaderTheme.EINK)
        assertThat(eink.pageTurn).isEqualTo(ReaderPageTurn.INSTANT)
        assertThat(eink.screenRefresh).isEqualTo(ReaderScreenRefresh.EVERY_PAGE)
        assertThat(eink.themeBeforeEink).isEqualTo(ReaderTheme.SEPIA)
        assertThat(eink.pageTurnBeforeEink).isEqualTo(ReaderPageTurn.CURL)

        // Leaving it clears the remembered values from the store too.
        store.update { it.withoutAppEink() }
        val back = store.preferences.first()
        assertThat(back.theme).isEqualTo(ReaderTheme.SEPIA)
        assertThat(back.pageTurn).isEqualTo(ReaderPageTurn.CURL)
        assertThat(back.screenRefresh).isEqualTo(ReaderScreenRefresh.EVERY_PAGE)
        assertThat(back.themeBeforeEink).isNull()
        assertThat(back.pageTurnBeforeEink).isNull()
    }

    @Test
    fun `issue 814 - a saved page turn is kept, and one never picked stays unsaved and follows the default`() = runBlocking {
        val storageContext = storageContext()
        val job = SupervisorJob()
        val legacy = PreferenceDataStoreFactory.createWithPath(
            scope = CoroutineScope(job + Dispatchers.IO),
            produceFile = { readerPreferencesFilePath(storageContext).toPath() },
        )
        // What a 2.4.x install holds after any reader setting changed: Slide, saved alongside it.
        legacy.edit {
            it[stringPreferencesKey("theme")] = ReaderTheme.SEPIA.name
            it[stringPreferencesKey("page_turn")] = ReaderPageTurn.SLIDE.name
        }
        job.cancelAndJoin()

        val store = ReaderPreferencesStore(storageContext)
        assertThat(store.preferences.first().pageTurn).isEqualTo(ReaderPageTurn.SLIDE)
        store.update { it.copy(theme = ReaderTheme.DARK) }
        assertThat(store.preferences.first().pageTurn).isEqualTo(ReaderPageTurn.SLIDE)
        store.update { it.copy(pageTurn = ReaderPageTurn.INSTANT) }
        store.update { it.copy(fontScale = 1.2) }
        assertThat(store.preferences.first().pageTurn).isEqualTo(ReaderPageTurn.INSTANT)
    }

    @Test
    fun `issue 814 - a new store saves no page turn until one is picked`() = runBlocking {
        val store = ReaderPreferencesStore(storageContext())
        assertThat(store.preferences.first().pageTurn).isEqualTo(ReaderPageTurn.CURL)
        store.update { it.copy(theme = ReaderTheme.DARK, fontScale = 1.3) }
        assertThat(store.preferences.first().pageTurn).isEqualTo(ReaderPageTurn.CURL)
        assertThat(store.exportForBackup().keys).doesNotContain("page_turn")

        store.update { it.copy(pageTurn = ReaderPageTurn.SLIDE) }
        assertThat(store.exportForBackup().keys).contains("page_turn")
        // Picking Curl again keeps it saved, as a choice.
        store.update { it.copy(pageTurn = ReaderPageTurn.CURL) }
        store.update { it.copy(theme = ReaderTheme.SEPIA) }
        assertThat(store.preferences.first().pageTurn).isEqualTo(ReaderPageTurn.CURL)
        assertThat(store.exportForBackup().keys).contains("page_turn")
    }

    @Test
    fun `issue 817 - an updated Slide is asked once, and Use Curl is saved for good`() = updatedSlideAnswered(useCurl = true)

    @Test
    fun `issue 817 - an updated Slide is asked once, and Keep Slide is saved for good`() = updatedSlideAnswered(useCurl = false)

    private fun updatedSlideAnswered(useCurl: Boolean): Unit = runBlocking {
        val storageContext = storageContext()
        val job = SupervisorJob()
        val legacy = PreferenceDataStoreFactory.createWithPath(
            scope = CoroutineScope(job + Dispatchers.IO),
            produceFile = { readerPreferencesFilePath(storageContext).toPath() },
        )
        // A 2.4.x install: Slide saved with some other setting, never asked.
        legacy.edit {
            it[stringPreferencesKey("theme")] = ReaderTheme.SEPIA.name
            it[stringPreferencesKey("page_turn")] = ReaderPageTurn.SLIDE.name
        }
        job.cancelAndJoin()

        val store = ReaderPreferencesStore(storageContext)
        val before = store.preferences.first()
        assertThat(before.pageTurnAsked).isFalse()
        assertThat(PageTurnQuestion.asks(before, turnsPages = true, reduceMotion = false)).isTrue()
        // Other changes don't answer it.
        store.update { it.copy(fontScale = 1.2) }
        assertThat(store.preferences.first().pageTurnAsked).isFalse()

        store.update { PageTurnQuestion.answer(it, useCurl) }
        store.update { it.copy(theme = ReaderTheme.DARK) }
        val after = store.preferences.first()
        assertThat(after.pageTurn).isEqualTo(if (useCurl) ReaderPageTurn.CURL else ReaderPageTurn.SLIDE)
        assertThat(after.pageTurnAsked).isTrue()
        assertThat(PageTurnQuestion.asks(after, turnsPages = true, reduceMotion = false)).isFalse()
        // The answer goes into a backup too.
        assertThat(store.exportForBackup().keys).contains("page_turn_asked")
    }

    @Test
    fun `issue 817 - a new store isn't asked, and a page turn picked in the settings counts as answered`() = runBlocking {
        val store = ReaderPreferencesStore(storageContext())
        store.update { it.copy(theme = ReaderTheme.DARK) }
        assertThat(store.exportForBackup().keys).doesNotContain("page_turn_asked")
        assertThat(PageTurnQuestion.asks(store.preferences.first(), turnsPages = true, reduceMotion = false)).isFalse()

        store.update { PageTurnQuestion.picked(it, ReaderPageTurn.SLIDE) }
        val slide = store.preferences.first()
        assertThat(slide.pageTurn).isEqualTo(ReaderPageTurn.SLIDE)
        assertThat(slide.pageTurnAsked).isTrue()
        assertThat(PageTurnQuestion.asks(slide, turnsPages = true, reduceMotion = false)).isFalse()
    }

    @Test
    fun `issue 613 - an e-ink device turns E-ink on once, and never over a chosen theme`() = runBlocking {
        val storageContext = storageContext()
        val app = AppPreferencesStore(storageContext)
        val reader = ReaderPreferencesStore(storageContext)

        assertThat(applyEinkDeviceDefault(app, reader, isEinkDevice = false)).isFalse()
        // Not an e-ink device: nothing is used up, so the check is still there to take.
        assertThat(applyEinkDeviceDefault(app, reader, isEinkDevice = true)).isTrue()
        assertThat(app.preferences.first().theme).isEqualTo(AppTheme.EINK)
        assertThat(reader.preferences.first().theme).isEqualTo(ReaderTheme.EINK)
        // issue #814 — a fresh install on an e-ink device turns pages instantly.
        assertThat(reader.preferences.first().effectivePageTurn).isEqualTo(ReaderPageTurn.INSTANT)

        // The user goes back to System; the next start doesn't switch it again.
        applyAppTheme(app, reader, AppTheme.SYSTEM)
        assertThat(applyEinkDeviceDefault(app, reader, isEinkDevice = true)).isFalse()
        assertThat(app.preferences.first().theme).isEqualTo(AppTheme.SYSTEM)
        assertThat(reader.preferences.first().theme).isEqualTo(ReaderTheme.SYSTEM)
        // issue #814 — and gets the default it never changed, Curl, back.
        assertThat(reader.preferences.first().pageTurn).isEqualTo(ReaderPageTurn.CURL)
    }

    @Test
    fun `issue 613 - the e-ink device check leaves a picked theme alone`() = runBlocking {
        val storageContext = storageContext()
        val app = AppPreferencesStore(storageContext)
        val reader = ReaderPreferencesStore(storageContext)
        app.setTheme(AppTheme.DARK)
        assertThat(applyEinkDeviceDefault(app, reader, isEinkDevice = true)).isFalse()
        assertThat(app.preferences.first().theme).isEqualTo(AppTheme.DARK)
    }

    private fun storageContext() = PlatformStorageContext(
        object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getFilesDir() = temporaryFolder.root
        },
    )
}
