package net.dexxicon.reader.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import net.dexxicon.reader.core.common.Logger
import kotlin.math.roundToInt
import okio.Path.Companion.toPath

/** Reader look & feel, shared by every in-app reader. */
data class ReaderDisplayPreferences(
    val fontScale: Double = DEFAULT_FONT_SCALE,
    val lineSpacing: Double? = null,
    val paragraphSpacing: Double? = null,
    val paragraphIndent: Boolean? = null,
    val justification: Boolean? = null,
    val hyphenation: Boolean? = null,
    val custom1Background: Int = DEFAULT_CUSTOM_1_BACKGROUND,
    val custom1Foreground: Int = DEFAULT_CUSTOM_1_FOREGROUND,
    val custom2Background: Int = DEFAULT_CUSTOM_2_BACKGROUND,
    val custom2Foreground: Int = DEFAULT_CUSTOM_2_FOREGROUND,
    /** Built-in EPUB typeface override; null when a downloaded family or publisher default is selected. */
    val fontFamily: ReaderFontFamily? = null,
    /** Device-local downloaded family ID, or null for a built-in font or publisher default. */
    val customFontFamilyId: String? = null,
    val theme: ReaderTheme = ReaderTheme.SYSTEM,
    /** Independent page-fit choices for PDF and comics. */
    val pdfFitMode: ReaderFitMode = ReaderFitMode.PAGE_FIT,
    val comicFitMode: ReaderFitMode = ReaderFitMode.PAGE_FIT,
    /**
     * EPUB page margins: one of the presets, or [EpubMarginPreset.CUSTOM] for the four values
     * below. Read the margins in effect from [epubMargins].
     */
    val epubMarginPreset: EpubMarginPreset = EpubMarginPreset.DEFAULT,
    /** Whether the custom values below have been filled in (from a preset, the first time Custom is chosen). */
    val epubCustomMarginsSet: Boolean = false,
    /** The custom EPUB margins, as percentages of the available reading area. */
    val epubMarginTop: Int = DEFAULT_EPUB_VERTICAL_MARGIN,
    val epubMarginBottom: Int = DEFAULT_EPUB_VERTICAL_MARGIN,
    val epubMarginLeft: Int = DEFAULT_EPUB_HORIZONTAL_MARGIN,
    val epubMarginRight: Int = DEFAULT_EPUB_HORIZONTAL_MARGIN,
    /**
     * One page at a time, or a two-page spread once the screen is wide enough — tablets
     * and unfolded foldables. [ReaderPageLayout.AUTO] lets the navigator decide.
     */
    val pageLayout: ReaderPageLayout = ReaderPageLayout.AUTO,
    /**
     * Pagination vs. scrolling. Only [ReaderScrollMode.PAGED] and [ReaderScrollMode.SCROLL]
     * reach a navigator today; the remaining entries are scaffolding for a later pass.
     */
    val scrollMode: ReaderScrollMode = ReaderScrollMode.PAGED,
    /** Tap near a page edge to turn the page. */
    val tapNavigation: Boolean = true,
    /** issue #702 — drag two fingers up or down on the left side of the page to change the brightness. */
    val brightnessGesture: Boolean = true,
    /** How far a drag has to travel before it commits to a page turn. */
    val swipeSensitivity: ReaderSwipeSensitivity = ReaderSwipeSensitivity.MEDIUM,
    /**
     * Comics only: guided view (issue #621) shows each page whole, then one panel at a time in
     * reading order, before turning it. A page whose panels can't be found shows whole. It
     * replaced Smart zoom and is still saved under that name, so its on or off carries over.
     */
    val comicGuidedView: Boolean = false,
    /** Comics only: manga-style right-to-left panel order and page turns. */
    val comicRightToLeft: Boolean = false,
    /**
     * issue #613 — slide to the next page, or show it instantly (every theme). issue #814 —
     * Curl is the default for a reader who has never saved a page turn.
     */
    val pageTurn: ReaderPageTurn = DEFAULT_PAGE_TURN,
    /**
     * issue #817 — whether "Choose how pages turn" has been answered, or a page turn picked in
     * the settings since #814: a Slide saved before then may be the old default, so it is asked
     * once whether to switch to Curl.
     */
    val pageTurnAsked: Boolean = false,
    /** issue #613 — "Screen refresh", the black flash that clears e-ink ghosting; only used by the E-ink theme. */
    val screenRefresh: ReaderScreenRefresh = ReaderScreenRefresh.EVERY_5_PAGES,
    /**
     * issue #613 — the reader theme and page turn in use before the app-wide E-ink choice
     * switched them, so leaving E-ink puts them back. Null when E-ink didn't switch them.
     */
    val themeBeforeEink: ReaderTheme? = null,
    val pageTurnBeforeEink: ReaderPageTurn? = null,
    /**
     * issue #607 — what the header and footer bars show, in selection order. issue #687 — a
     * reader who never changed them gets [DEFAULT_BAR_ITEMS]; an empty list means all off.
     */
    val barItems: List<ReaderBarSelection> = DEFAULT_BAR_ITEMS,
    /**
     * issue #686 — "Always show header/footer": the bars stay when a tap in the middle hides
     * the reader's controls and the status bar.
     */
    val alwaysShowBars: Boolean = false,
    val keepScreenOnWhileReading: Boolean = false,
) {
    /**
     * issue #805 — the page turn in use: Curl isn't offered with the E-ink theme, which uses
     * Instant then. The saved choice stays, so Curl comes back when the theme changes.
     */
    val effectivePageTurn: ReaderPageTurn
        get() = if (theme == ReaderTheme.EINK && pageTurn == ReaderPageTurn.CURL) ReaderPageTurn.INSTANT else pageTurn

    /** issue #613 — whether page turns should skip the slide. */
    val turnsInstantly: Boolean get() = effectivePageTurn == ReaderPageTurn.INSTANT

    /**
     * issue #805 — whether a reader that can draw the curl should: Curl chosen, not under the
     * E-ink theme, and the system isn't asking apps to [reduceMotion] (then it slides). A
     * reader that can't curl yet treats Curl as Slide.
     */
    fun curls(reduceMotion: Boolean): Boolean = effectivePageTurn == ReaderPageTurn.CURL && !reduceMotion

    /**
     * issue #613 — the app-wide E-ink choice: the E-ink reader theme and Instant page turns,
     * remembering what was there so [withoutAppEink] can put it back.
     */
    fun withAppEink(): ReaderDisplayPreferences =
        if (theme == ReaderTheme.EINK && themeBeforeEink != null) {
            this
        } else {
            copy(
                theme = ReaderTheme.EINK,
                pageTurn = ReaderPageTurn.INSTANT,
                // Already E-ink by the reader's own choice: that's what leaving puts back.
                themeBeforeEink = theme,
                pageTurnBeforeEink = pageTurn,
            )
        }

    /**
     * issue #613 — leaving the app-wide E-ink choice: the reader theme and page turn go back
     * to what they were, unless the reader has since picked another theme itself.
     */
    fun withoutAppEink(): ReaderDisplayPreferences {
        val before = themeBeforeEink ?: return this
        return if (theme == ReaderTheme.EINK) {
            copy(
                theme = before,
                pageTurn = pageTurnBeforeEink ?: pageTurn,
                themeBeforeEink = null,
                pageTurnBeforeEink = null,
            )
        } else {
            copy(themeBeforeEink = null, pageTurnBeforeEink = null)
        }
    }

    /** Legacy shorthand: the EPUB/PDF navigators still take a plain scroll flag. */
    val scroll: Boolean get() = scrollMode.scrolling

    fun withBarItem(item: ReaderBarItem, location: ReaderBarLocation): ReaderDisplayPreferences {
        if (barItems.firstOrNull { it.item == item }?.location == location) return this
        val remaining = barItems.filterNot { it.item == item }
        return copy(barItems = if (location == ReaderBarLocation.OFF) remaining else remaining + ReaderBarSelection(item, location))
    }

    /**
     * issue #839 — the margins Default stands for. Under the E-ink theme they're narrow, as
     * Width's, so the text fills the screen and lines up with the footer on a phone.
     */
    val defaultEpubMargins: EpubMargins
        get() = checkNotNull(if (theme == ReaderTheme.EINK) EpubMarginPreset.WIDTH.margins else EpubMarginPreset.DEFAULT.margins)

    /** The EPUB margins in effect: the preset's, or the custom values. */
    val epubMargins: EpubMargins
        get() = when (epubMarginPreset) {
            EpubMarginPreset.DEFAULT -> defaultEpubMargins
            EpubMarginPreset.CUSTOM -> EpubMargins(epubMarginTop, epubMarginBottom, epubMarginLeft, epubMarginRight)
            else -> checkNotNull(epubMarginPreset.margins)
        }

    /**
     * issue #839 — justification in effect: the reader's own choice, else on under the E-ink
     * theme (an even right edge reads better there), else the book's (null).
     */
    val effectiveJustification: Boolean?
        get() = justification ?: if (theme == ReaderTheme.EINK) true else null

    /** issue #839 — hyphenation in effect, as [effectiveJustification]: on under E-ink unless the reader chose. */
    val effectiveHyphenation: Boolean?
        get() = hyphenation ?: if (theme == ReaderTheme.EINK) true else null

    /**
     * Picks a margin preset. The first time Custom is chosen, the custom values start from the
     * margins in effect, so the page doesn't jump; after that they're kept across presets.
     */
    fun withEpubMarginPreset(preset: EpubMarginPreset): ReaderDisplayPreferences =
        if (preset == EpubMarginPreset.CUSTOM && !epubCustomMarginsSet) {
            withCustomEpubMargins(epubMargins).copy(epubMarginPreset = preset)
        } else {
            copy(epubMarginPreset = preset)
        }

    /** Sets the four custom values (and marks them as filled in). */
    fun withCustomEpubMargins(margins: EpubMargins): ReaderDisplayPreferences = copy(
        epubCustomMarginsSet = true,
        epubMarginTop = margins.top,
        epubMarginBottom = margins.bottom,
        epubMarginLeft = margins.left,
        epubMarginRight = margins.right,
    )

    /**
     * issue #261 — the page and text colours of a theme the readers paint on themselves (the
     * built-in palettes and the two custom ones), so Android, iOS and the PDF/comic surfaces
     * all use the same palette. Null for the themes each reader draws its own way.
     */
    val paintedColors: ReaderPageColors?
        get() = when (theme) {
            ReaderTheme.SEPIA_DARK -> ReaderPageColors(SEPIA_DARK_BACKGROUND, SEPIA_DARK_TEXT)
            ReaderTheme.FERN -> ReaderPageColors(FERN_BACKGROUND, FERN_TEXT)
            ReaderTheme.ARCTIC -> ReaderPageColors(ARCTIC_BACKGROUND, ARCTIC_TEXT)
            ReaderTheme.MIDNIGHT -> ReaderPageColors(MIDNIGHT_BACKGROUND, MIDNIGHT_TEXT)
            ReaderTheme.NORD -> ReaderPageColors(NORD_BACKGROUND, NORD_TEXT)
            ReaderTheme.AMBER_NIGHT -> ReaderPageColors(AMBER_NIGHT_BACKGROUND, AMBER_NIGHT_TEXT)
            ReaderTheme.DARK_MOSS -> ReaderPageColors(DARK_MOSS_BACKGROUND, DARK_MOSS_TEXT)
            ReaderTheme.CUSTOM_1 -> ReaderPageColors(custom1Background, custom1Foreground)
            ReaderTheme.CUSTOM_2 -> ReaderPageColors(custom2Background, custom2Foreground)
            ReaderTheme.EINK -> ReaderPageColors(EINK_BACKGROUND, EINK_TEXT)
            ReaderTheme.SYSTEM, ReaderTheme.LIGHT, ReaderTheme.SEPIA, ReaderTheme.GREY, ReaderTheme.DARK -> null
        }

    companion object {
        const val MIN_FONT_SCALE = 0.5
        const val MAX_FONT_SCALE = 3.0
        const val SCALE_STEP = 0.1
        const val DEFAULT_FONT_SCALE = 1.0

        /** issue #814 — the page turn of a reader who has never saved one. */
        val DEFAULT_PAGE_TURN = ReaderPageTurn.CURL
        const val MIN_LINE_SPACING = 1.0
        const val MAX_LINE_SPACING = 3.0
        const val DEFAULT_LINE_SPACING = 1.0
        const val MIN_PARAGRAPH_SPACING = 0.0
        const val MAX_PARAGRAPH_SPACING = 2.0
        const val DEFAULT_PARAGRAPH_SPACING = 0.0
        const val DEFAULT_EPUB_VERTICAL_MARGIN = 5
        const val DEFAULT_EPUB_HORIZONTAL_MARGIN = 5
        const val MAX_EPUB_MARGIN = 25
        const val DEFAULT_CUSTOM_1_BACKGROUND = 0xFFFFFFFF.toInt()
        const val DEFAULT_CUSTOM_1_FOREGROUND = 0xFF000000.toInt()
        const val DEFAULT_CUSTOM_2_BACKGROUND = 0xFF000000.toInt()
        const val DEFAULT_CUSTOM_2_FOREGROUND = 0xFFFFFFFF.toInt()
        const val SEPIA_DARK_BACKGROUND = 0xFFC4B090.toInt()
        const val SEPIA_DARK_TEXT = 0xFF2E2014.toInt()
        const val FERN_BACKGROUND = 0xFFDFF0E0.toInt()
        const val FERN_TEXT = 0xFF0F2A14.toInt()
        const val ARCTIC_BACKGROUND = 0xFFE8F0F8.toInt()
        const val ARCTIC_TEXT = 0xFF0D1B2A.toInt()
        const val MIDNIGHT_BACKGROUND = 0xFF0F172A.toInt()
        const val MIDNIGHT_TEXT = 0xFFEDF4FC.toInt()
        const val NORD_BACKGROUND = 0xFF2E3440.toInt()
        const val NORD_TEXT = 0xFFE3E9F5.toInt()
        const val AMBER_NIGHT_BACKGROUND = 0xFF14100A.toInt()
        const val AMBER_NIGHT_TEXT = 0xFFFAD08A.toInt()
        const val DARK_MOSS_BACKGROUND = 0xFF0A1A0A.toInt()
        const val DARK_MOSS_TEXT = 0xFF90C090.toInt()
        /** issue #613 — pure white and pure black: the most contrast an e-ink panel has. */
        const val EINK_BACKGROUND = 0xFFFFFFFF.toInt()
        const val EINK_TEXT = 0xFF000000.toInt()

        /**
         * issue #687 — the bars a reader starts with: no header, and a footer with the chapter
         * number on the left, the chapter title in the middle, and the book page then the book
         * progress on the right.
         */
        val DEFAULT_BAR_ITEMS: List<ReaderBarSelection> = listOf(
            ReaderBarSelection(ReaderBarItem.CHAPTER_NUMBER, ReaderBarLocation.BOTTOM_LEFT),
            ReaderBarSelection(ReaderBarItem.CHAPTER_TITLE, ReaderBarLocation.BOTTOM_CENTER),
            ReaderBarSelection(ReaderBarItem.BOOK_PAGE, ReaderBarLocation.BOTTOM_RIGHT),
            ReaderBarSelection(ReaderBarItem.BOOK_PROGRESS, ReaderBarLocation.BOTTOM_RIGHT),
        )
    }
}

/** issue #261 — a page colour and its text colour, as ARGB. */
data class ReaderPageColors(val background: Int, val text: Int) {
    /** A dark page (highlights need a stronger tint on it): by the background's luminance. */
    val isDark: Boolean
        get() {
            val r = (background shr 16) and 0xFF
            val g = (background shr 8) and 0xFF
            val b = background and 0xFF
            return 0.2126 * r + 0.7152 * g + 0.0722 * b < 128
        }
}

/**
 * How eager the drag-to-turn gesture is in the PDF and comic readers. [commitFraction] is
 * the share of the page width a drag must cover (or a quick flick must exceed) to turn the
 * page; below it, the page slides back. EPUB keeps Readium's own fixed drag behaviour.
 */
enum class ReaderSwipeSensitivity(val label: String, val commitFraction: Float) {
    LOW("Low", 0.50f),
    MEDIUM("Medium", 0.33f),
    HIGH("High", 0.20f),
}

/** Font families supported by Readium's EPUB navigator. */
enum class ReaderFontFamily(val label: String) {
    SERIF("Serif"),
    SANS_SERIF("Sans serif"),
    CURSIVE("Cursive"),
    FANTASY("Fantasy"),
    MONOSPACE("Monospace"),
    ACCESSIBLE_DFA("AccessibleDfA"),
    IA_WRITER_DUOSPACE("IA Writer Duospace"),
    OPEN_DYSLEXIC("OpenDyslexic"),
}

/**
 * Reader page colours. Doubles as the EPUB reading theme. Saved by name, so the order is
 * only the picker's: issue #613 puts E-ink just before the custom themes.
 */
enum class ReaderTheme {
    SYSTEM, LIGHT, SEPIA, SEPIA_DARK, FERN, ARCTIC, GREY, DARK, MIDNIGHT, NORD, AMBER_NIGHT, DARK_MOSS,
    EINK, CUSTOM_1, CUSTOM_2,
}

/**
 * issue #613 — how a page turn looks: the usual slide, or the next page instantly. issue #805 —
 * or the page curls back under the finger like paper. issue #814 — in the order the settings
 * list them; saved by name, so the order can change freely.
 */
enum class ReaderPageTurn(val label: String) {
    CURL("Curl"),
    SLIDE("Slide"),
    INSTANT("Instant"),
}

/**
 * issue #613 — how often the E-ink theme flashes the screen black to clear ghosting (faint
 * traces of earlier pages on an e-ink panel). [everyPages] is null for never.
 */
enum class ReaderScreenRefresh(val label: String, val everyPages: Int?) {
    NEVER("Never", null),
    EVERY_5_PAGES("Every 5 pages", 5),
    EVERY_PAGE("Every page", 1),
    ;

    /** Whether the [turns]-th page turn since the book opened (1-based) gets the flash. */
    fun flashesOn(turns: Int): Boolean {
        val every = everyPages ?: return false
        return turns > 0 && turns % every == 0
    }
}

enum class ReaderBarItem {
    BOOK_TITLE, BOOK_SERIES, CHAPTER_TITLE, CHAPTER_NUMBER, AUTHOR_NAMES,
    CHAPTER_PAGE, CHAPTER_PROGRESS, BOOK_PAGE, BOOK_PROGRESS, TIME_12_HOUR, TIME_24_HOUR,
}

enum class ReaderBarLocation {
    OFF, TOP_LEFT, TOP_CENTER, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_CENTER, BOTTOM_RIGHT,
}

data class ReaderBarSelection(val item: ReaderBarItem, val location: ReaderBarLocation)

/**
 * Page-fit modes. The PDF and comic engines currently distinguish only page fit and width.
 */
enum class ReaderFitMode { PAGE_FIT, PAGE_WIDTH, PAGE_HEIGHT, ACTUAL_SIZE }

/** EPUB page margins (top, bottom, left, right) as percentages of the reading area. */
data class EpubMargins(val top: Int, val bottom: Int, val left: Int, val right: Int)

/**
 * PR #364 — EPUB margin presets, in picker order. They replace the old EPUB page-fit choices,
 * whose Readium page-margin factors they match on a phone (1.0× was about 5% a side, 0.5×
 * about 2.5%, 1.6× about 8%): Default was Actual size, and Height now trades top and bottom
 * space for more lines (it used to look the same as Fit). [CUSTOM] uses the reader's own values.
 */
enum class EpubMarginPreset(val margins: EpubMargins?) {
    DEFAULT(EpubMargins(top = 5, bottom = 5, left = 8, right = 8)),
    WIDTH(EpubMargins(top = 5, bottom = 5, left = 2, right = 2)),
    HEIGHT(EpubMargins(top = 2, bottom = 2, left = 5, right = 5)),
    FIT(EpubMargins(top = 5, bottom = 5, left = 5, right = 5)),
    CUSTOM(null),
    ;

    companion object {
        /**
         * The preset an old EPUB page-fit choice maps to, so existing readers keep their look.
         * Nothing saved means a new install, which starts on [DEFAULT].
         */
        fun fromLegacyFitMode(fitMode: ReaderFitMode?): EpubMarginPreset = when (fitMode) {
            ReaderFitMode.PAGE_FIT -> FIT
            ReaderFitMode.PAGE_WIDTH -> WIDTH
            ReaderFitMode.PAGE_HEIGHT -> HEIGHT
            ReaderFitMode.ACTUAL_SIZE, null -> DEFAULT
        }
    }
}

/** Single page, forced two-page spread, or automatic based on the screen width. */
enum class ReaderPageLayout { AUTO, SINGLE, DOUBLE }

/**
 * Reading flow. [PAGED] and [SCROLL] are live; [CONTINUOUS] is scaffolded — persisted and
 * selectable in code, but it currently behaves like [SCROLL] until a navigator supports a
 * distinct continuous/webtoon layout.
 */
enum class ReaderScrollMode(val scrolling: Boolean) {
    PAGED(false),
    SCROLL(true),
    CONTINUOUS(true),
}

/**
 * Phase 4 Stage H (issue #145) — moved to commonMain following [AppPreferencesStore]'s
 * precedent: `@Inject`/`@Singleton` dropped (an explicit `@Provides` in `:app`'s `DataModule`
 * now supplies it to Hilt), the old Android-only `Context.preferencesDataStore` delegate
 * replaced with [readerPreferencesFilePath] (expect, one `actual` per platform) plus the same
 * [dataStoreFor] memoization [SyncStateStore]/[AppPreferencesStore] use. This was previously
 * `:core:reader`'s own `ReaderPreferencesStore` — that module stays Android-only (it wraps
 * Readium, which has no iOS build here), but the *preferences* have no Android dependency of
 * their own, so `:shared`'s Book Defaults screens can now read/write them directly.
 */
class ReaderPreferencesStore(context: PlatformStorageContext) : BackupPrefsSection {
    private val dataStore: DataStore<Preferences> = dataStoreFor(readerPreferencesFilePath(context))

    /** issue #628 — this file's part of a backup. */
    override val backupName: String = "reader"

    private fun deviceOnly(name: String): Boolean = false

    override suspend fun exportForBackup(): Map<String, PrefValue> = dataStore.exportPrefs(::deviceOnly)

    override suspend fun importFromBackup(values: Map<String, PrefValue>, replace: Boolean) =
        dataStore.importPrefs(values, replace, ::deviceOnly)

    private object Keys {
        val FONT_SCALE = doublePreferencesKey("font_scale")
        val LINE_SPACING_OVERRIDE = doublePreferencesKey("line_height_override")
        val PARAGRAPH_SPACING_OVERRIDE = doublePreferencesKey("paragraph_spacing_override")
        val PARAGRAPH_INDENT = booleanPreferencesKey("paragraph_indent")
        val JUSTIFICATION = booleanPreferencesKey("justification")
        val HYPHENATION = booleanPreferencesKey("hyphenation")
        val CUSTOM_1_BACKGROUND = intPreferencesKey("custom_1_background")
        val CUSTOM_1_FOREGROUND = intPreferencesKey("custom_1_foreground")
        val CUSTOM_2_BACKGROUND = intPreferencesKey("custom_2_background")
        val CUSTOM_2_FOREGROUND = intPreferencesKey("custom_2_foreground")
        val FONT_FAMILY = stringPreferencesKey("font_family")
        val CUSTOM_FONT_FAMILY_ID = stringPreferencesKey("custom_font_family_id")
        val THEME = stringPreferencesKey("theme")
        val FIT_MODE = stringPreferencesKey("fit_mode")
        val PDF_FIT_MODE = stringPreferencesKey("pdf_fit_mode")
        val COMIC_FIT_MODE = stringPreferencesKey("comic_fit_mode")
        val EPUB_MARGIN_PRESET = stringPreferencesKey("epub_margin_preset")
        val EPUB_CUSTOM_MARGINS_SET = booleanPreferencesKey("epub_custom_margins_set")
        val EPUB_MARGIN_TOP = intPreferencesKey("epub_margin_top")
        val EPUB_MARGIN_BOTTOM = intPreferencesKey("epub_margin_bottom")
        val EPUB_MARGIN_LEFT = intPreferencesKey("epub_margin_left")
        val EPUB_MARGIN_RIGHT = intPreferencesKey("epub_margin_right")
        val PAGE_LAYOUT = stringPreferencesKey("page_layout")
        val SCROLL_MODE = stringPreferencesKey("scroll_mode")
        val SCROLL = booleanPreferencesKey("scroll")
        val TAP_NAV = booleanPreferencesKey("tap_navigation")
        val BRIGHTNESS_GESTURE = booleanPreferencesKey("brightness_gesture")
        val SWIPE_SENSITIVITY = stringPreferencesKey("swipe_sensitivity")
        val COMIC_GUIDED_VIEW = booleanPreferencesKey("comic_smart_zoom")
        val COMIC_RIGHT_TO_LEFT = booleanPreferencesKey("comic_right_to_left")
        val PAGE_TURN = stringPreferencesKey("page_turn")
        val PAGE_TURN_ASKED = booleanPreferencesKey("page_turn_asked")
        val SCREEN_REFRESH = stringPreferencesKey("screen_refresh")
        val THEME_BEFORE_EINK = stringPreferencesKey("theme_before_eink")
        val PAGE_TURN_BEFORE_EINK = stringPreferencesKey("page_turn_before_eink")
        /**
         * issue #687 — absent means the defaults, "" means all off. Builds before #687 wrote
         * `bar_items` ("" for all off) with every save, so it can't tell "never set" from "all
         * off"; it was never released, so it's dropped rather than read.
         */
        val BAR_ITEMS = stringPreferencesKey("reader_bar_items")
        val UNRELEASED_BAR_ITEMS = stringPreferencesKey("bar_items")
        val ALWAYS_SHOW_BARS = booleanPreferencesKey("always_show_bars")
        val KEEP_SCREEN_ON_WHILE_READING = booleanPreferencesKey("keep_screen_on_while_reading")
    }

    val preferences: Flow<ReaderDisplayPreferences> = dataStore.data.map { it.toPrefs() }

    suspend fun update(transform: (ReaderDisplayPreferences) -> ReaderDisplayPreferences) {
        dataStore.edit { prefs ->
            val current = prefs.toPrefs()
            val next = transform(current)
            prefs[Keys.FONT_SCALE] = normalizeFontScale(next.fontScale)
            next.lineSpacing?.let { prefs[Keys.LINE_SPACING_OVERRIDE] = normalizeLineSpacing(it) }
                ?: prefs.remove(Keys.LINE_SPACING_OVERRIDE)
            next.paragraphSpacing?.let { prefs[Keys.PARAGRAPH_SPACING_OVERRIDE] = normalizeParagraphSpacing(it) }
                ?: prefs.remove(Keys.PARAGRAPH_SPACING_OVERRIDE)
            next.paragraphIndent?.let { prefs[Keys.PARAGRAPH_INDENT] = it }
                ?: prefs.remove(Keys.PARAGRAPH_INDENT)
            next.justification?.let { prefs[Keys.JUSTIFICATION] = it }
                ?: prefs.remove(Keys.JUSTIFICATION)
            next.hyphenation?.let { prefs[Keys.HYPHENATION] = it }
                ?: prefs.remove(Keys.HYPHENATION)
            prefs[Keys.CUSTOM_1_BACKGROUND] = next.custom1Background
            prefs[Keys.CUSTOM_1_FOREGROUND] = next.custom1Foreground
            prefs[Keys.CUSTOM_2_BACKGROUND] = next.custom2Background
            prefs[Keys.CUSTOM_2_FOREGROUND] = next.custom2Foreground
            next.fontFamily?.let { prefs[Keys.FONT_FAMILY] = it.name }
                ?: prefs.remove(Keys.FONT_FAMILY)
            next.customFontFamilyId?.let { prefs[Keys.CUSTOM_FONT_FAMILY_ID] = it }
                ?: prefs.remove(Keys.CUSTOM_FONT_FAMILY_ID)
            prefs[Keys.THEME] = next.theme.name
            prefs[Keys.PDF_FIT_MODE] = normalizeFitMode(next.pdfFitMode).name
            prefs[Keys.COMIC_FIT_MODE] = normalizeFitMode(next.comicFitMode).name
            prefs[Keys.EPUB_MARGIN_PRESET] = next.epubMarginPreset.name
            prefs[Keys.EPUB_CUSTOM_MARGINS_SET] = next.epubCustomMarginsSet
            prefs[Keys.EPUB_MARGIN_TOP] = normalizeEpubMargin(next.epubMarginTop)
            prefs[Keys.EPUB_MARGIN_BOTTOM] = normalizeEpubMargin(next.epubMarginBottom)
            prefs[Keys.EPUB_MARGIN_LEFT] = normalizeEpubMargin(next.epubMarginLeft)
            prefs[Keys.EPUB_MARGIN_RIGHT] = normalizeEpubMargin(next.epubMarginRight)
            prefs[Keys.PAGE_LAYOUT] = next.pageLayout.name
            prefs[Keys.SCROLL_MODE] = next.scrollMode.name
            prefs[Keys.SCROLL] = next.scroll
            prefs[Keys.TAP_NAV] = next.tapNavigation
            prefs[Keys.BRIGHTNESS_GESTURE] = next.brightnessGesture
            prefs[Keys.SWIPE_SENSITIVITY] = next.swipeSensitivity.name
            prefs[Keys.COMIC_GUIDED_VIEW] = next.comicGuidedView
            prefs[Keys.COMIC_RIGHT_TO_LEFT] = next.comicRightToLeft
            // issue #814 — saved only once it differs from what was read, so a reader who never
            // picks a page turn keeps following the default (Curl) even as other settings change.
            // A page turn already saved stays saved: builds before #814 wrote Slide with every
            // change, so a saved Slide may be a choice or the old default, and it's kept.
            if (Keys.PAGE_TURN in prefs || next.pageTurn != current.pageTurn) {
                prefs[Keys.PAGE_TURN] = next.pageTurn.name
            }
            if (next.pageTurnAsked) prefs[Keys.PAGE_TURN_ASKED] = true else prefs.remove(Keys.PAGE_TURN_ASKED)
            prefs[Keys.SCREEN_REFRESH] = next.screenRefresh.name
            next.themeBeforeEink?.let { prefs[Keys.THEME_BEFORE_EINK] = it.name }
                ?: prefs.remove(Keys.THEME_BEFORE_EINK)
            next.pageTurnBeforeEink?.let { prefs[Keys.PAGE_TURN_BEFORE_EINK] = it.name }
                ?: prefs.remove(Keys.PAGE_TURN_BEFORE_EINK)
            // issue #687 — the defaults aren't written, so a reader who never changed the bars
            // keeps following them.
            if (next.barItems == ReaderDisplayPreferences.DEFAULT_BAR_ITEMS) {
                prefs.remove(Keys.BAR_ITEMS)
            } else {
                prefs[Keys.BAR_ITEMS] = next.barItems.joinToString(";") { "${it.item.name}:${it.location.name}" }
            }
            prefs.remove(Keys.UNRELEASED_BAR_ITEMS)
            prefs[Keys.ALWAYS_SHOW_BARS] = next.alwaysShowBars
            prefs[Keys.KEEP_SCREEN_ON_WHILE_READING] = next.keepScreenOnWhileReading
        }
    }

    /**
     * issue #622 — the picture settings for one comic ([serverId], [bookId]), resolved from its
     * own, its [series]' (null or blank for none) and all comics' ([resolveComicPicture]).
     */
    fun comicPicture(serverId: String, bookId: String, series: String?): Flow<ComicPictureChoice> =
        dataStore.data.map { prefs ->
            val seriesKey = series?.let { comicPictureSeriesKey(serverId, it) }
            resolveComicPicture(
                comic = prefs[comicPictureBookKey(serverId, bookId)]?.let(ComicPicture::decode),
                series = seriesKey?.let { prefs[it] }?.let(ComicPicture::decode),
                all = prefs[COMIC_PICTURE_ALL]?.let(ComicPicture::decode),
                hasSeries = seriesKey != null,
            )
        }

    /** issue #622 — saves [picture] for [scope] while reading one comic ([comicPictureEdit]). */
    suspend fun setComicPicture(
        serverId: String,
        bookId: String,
        series: String?,
        picture: ComicPicture,
        scope: ComicPictureScope,
    ) {
        val seriesKey = series?.let { comicPictureSeriesKey(serverId, it) }
        val edit = comicPictureEdit(picture, scope, hasSeries = seriesKey != null)
        val bookKey = comicPictureBookKey(serverId, bookId)
        dataStore.edit { prefs ->
            edit.writeComic?.let { prefs[bookKey] = it.encode() }
            edit.writeAll?.let { prefs[COMIC_PICTURE_ALL] = it.encode() }
            if (seriesKey != null) {
                edit.writeSeries?.let { prefs[seriesKey] = it.encode() }
                if (edit.removeSeries) prefs.remove(seriesKey)
            }
            if (edit.removeComic) prefs.remove(bookKey)
        }
    }

    /** issue #622 — the picture settings for all comics (Settings → Books → Comics → Picture). */
    val allComicsPicture: Flow<ComicPicture> =
        dataStore.data.map { prefs -> prefs[COMIC_PICTURE_ALL]?.let(ComicPicture::decode) ?: ComicPicture.ORIGINAL }

    suspend fun setAllComicsPicture(picture: ComicPicture) {
        dataStore.edit { it[COMIC_PICTURE_ALL] = picture.encode() }
    }

    private fun Preferences.toPrefs() = ReaderDisplayPreferences(
        fontScale = (this[Keys.FONT_SCALE] ?: ReaderDisplayPreferences.DEFAULT_FONT_SCALE).let(::normalizeFontScale),
        lineSpacing = this[Keys.LINE_SPACING_OVERRIDE]?.let(::normalizeLineSpacing),
        paragraphSpacing = this[Keys.PARAGRAPH_SPACING_OVERRIDE]?.let(::normalizeParagraphSpacing),
        paragraphIndent = this[Keys.PARAGRAPH_INDENT],
        justification = this[Keys.JUSTIFICATION],
        hyphenation = this[Keys.HYPHENATION],
        custom1Background = this[Keys.CUSTOM_1_BACKGROUND] ?: ReaderDisplayPreferences.DEFAULT_CUSTOM_1_BACKGROUND,
        custom1Foreground = this[Keys.CUSTOM_1_FOREGROUND] ?: ReaderDisplayPreferences.DEFAULT_CUSTOM_1_FOREGROUND,
        custom2Background = this[Keys.CUSTOM_2_BACKGROUND] ?: ReaderDisplayPreferences.DEFAULT_CUSTOM_2_BACKGROUND,
        custom2Foreground = this[Keys.CUSTOM_2_FOREGROUND] ?: ReaderDisplayPreferences.DEFAULT_CUSTOM_2_FOREGROUND,
        fontFamily = this[Keys.FONT_FAMILY]?.let { enumOrNull<ReaderFontFamily>(it) },
        customFontFamilyId = this[Keys.CUSTOM_FONT_FAMILY_ID],
        theme = this[Keys.THEME]?.let { enumOrNull<ReaderTheme>(it) } ?: ReaderTheme.SYSTEM,
        pdfFitMode = fitMode(Keys.PDF_FIT_MODE),
        comicFitMode = fitMode(Keys.COMIC_FIT_MODE),
        // An old EPUB page-fit choice (the shared `fit_mode` key) picks the matching preset.
        epubMarginPreset = this[Keys.EPUB_MARGIN_PRESET]?.let { enumOrNull<EpubMarginPreset>(it) }
            ?: EpubMarginPreset.fromLegacyFitMode(this[Keys.FIT_MODE]?.let { enumOrNull<ReaderFitMode>(it) }),
        epubCustomMarginsSet = this[Keys.EPUB_CUSTOM_MARGINS_SET] ?: false,
        epubMarginTop = normalizeEpubMargin(this[Keys.EPUB_MARGIN_TOP] ?: ReaderDisplayPreferences.DEFAULT_EPUB_VERTICAL_MARGIN),
        epubMarginBottom = normalizeEpubMargin(this[Keys.EPUB_MARGIN_BOTTOM] ?: ReaderDisplayPreferences.DEFAULT_EPUB_VERTICAL_MARGIN),
        epubMarginLeft = normalizeEpubMargin(this[Keys.EPUB_MARGIN_LEFT] ?: ReaderDisplayPreferences.DEFAULT_EPUB_HORIZONTAL_MARGIN),
        epubMarginRight = normalizeEpubMargin(this[Keys.EPUB_MARGIN_RIGHT] ?: ReaderDisplayPreferences.DEFAULT_EPUB_HORIZONTAL_MARGIN),
        pageLayout = this[Keys.PAGE_LAYOUT]?.let { enumOrNull<ReaderPageLayout>(it) }
            ?: ReaderPageLayout.AUTO,
        scrollMode = this[Keys.SCROLL_MODE]?.let { enumOrNull<ReaderScrollMode>(it) }
            // Fall back to the pre-scroll-mode boolean so existing readers keep their choice.
            ?: (this[Keys.SCROLL] ?: false).let { if (it) ReaderScrollMode.SCROLL else ReaderScrollMode.PAGED },
        tapNavigation = this[Keys.TAP_NAV] ?: true,
        brightnessGesture = this[Keys.BRIGHTNESS_GESTURE] ?: true,
        swipeSensitivity = this[Keys.SWIPE_SENSITIVITY]?.let { enumOrNull<ReaderSwipeSensitivity>(it) }
            ?: ReaderSwipeSensitivity.MEDIUM,
        comicGuidedView = this[Keys.COMIC_GUIDED_VIEW] ?: false,
        comicRightToLeft = this[Keys.COMIC_RIGHT_TO_LEFT] ?: false,
        pageTurn = this[Keys.PAGE_TURN]?.let { enumOrNull<ReaderPageTurn>(it) } ?: ReaderDisplayPreferences.DEFAULT_PAGE_TURN,
        pageTurnAsked = this[Keys.PAGE_TURN_ASKED] ?: false,
        screenRefresh = this[Keys.SCREEN_REFRESH]?.let { enumOrNull<ReaderScreenRefresh>(it) }
            ?: ReaderScreenRefresh.EVERY_5_PAGES,
        themeBeforeEink = this[Keys.THEME_BEFORE_EINK]?.let { enumOrNull<ReaderTheme>(it) },
        pageTurnBeforeEink = this[Keys.PAGE_TURN_BEFORE_EINK]?.let { enumOrNull<ReaderPageTurn>(it) },
        barItems = decodeBarItems(this[Keys.BAR_ITEMS]),
        alwaysShowBars = this[Keys.ALWAYS_SHOW_BARS] ?: false,
        keepScreenOnWhileReading = this[Keys.KEEP_SCREEN_ON_WHILE_READING] ?: false,
    )

    private fun Preferences.fitMode(key: Preferences.Key<String>): ReaderFitMode =
        normalizeFitMode(
            (this[key] ?: this[Keys.FIT_MODE])?.let { enumOrNull<ReaderFitMode>(it) }
                ?: ReaderFitMode.PAGE_FIT,
        )

    private companion object {
        /**
         * issue #622 — picture settings: one key for all comics, and one per comic and per series
         * that has its own (named by server and book, or server and series name, case ignored).
         */
        val COMIC_PICTURE_ALL = stringPreferencesKey("comic_picture_all")

        fun comicPictureBookKey(serverId: String, bookId: String) =
            stringPreferencesKey("comic_picture_book|$serverId|$bookId")

        fun comicPictureSeriesKey(serverId: String, series: String): Preferences.Key<String>? =
            series.trim().lowercase().takeIf { it.isNotEmpty() }
                ?.let { stringPreferencesKey("comic_picture_series|$serverId|$it") }

        /** Same reasoning as [SyncStateStore]'s own `dataStores` cache. */
        private val dataStores = mutableMapOf<String, DataStore<Preferences>>()

        private fun dataStoreFor(path: String): DataStore<Preferences> =
            dataStores.getOrPut(path) {
                PreferenceDataStoreFactory.createWithPath(produceFile = { path.toPath() })
            }
    }
}

private fun decodeBarItems(encoded: String?): List<ReaderBarSelection> {
    if (encoded == null) return ReaderDisplayPreferences.DEFAULT_BAR_ITEMS
    if (encoded.isEmpty()) return emptyList()
    val result = mutableListOf<ReaderBarSelection>()
    for (entry in encoded.split(';')) {
        val parts = entry.split(':')
        val item = parts.getOrNull(0)?.let { enumOrNull<ReaderBarItem>(it) }
        val location = parts.getOrNull(1)?.let { enumOrNull<ReaderBarLocation>(it) }
        if (parts.size != 2 || item == null || location == null || location == ReaderBarLocation.OFF ||
            result.any { it.item == item }
        ) {
            Logger.w("ReaderPreferences", "Ignoring invalid reader bar selection: $entry")
        } else {
            result.add(ReaderBarSelection(item, location))
        }
    }
    return result
}

private inline fun <reified T : Enum<T>> enumOrNull(name: String): T? =
    runCatching { enumValueOf<T>(name) }.getOrNull()

private fun normalizeFitMode(value: ReaderFitMode): ReaderFitMode =
    if (value == ReaderFitMode.PAGE_WIDTH) ReaderFitMode.PAGE_WIDTH else ReaderFitMode.PAGE_FIT

private fun normalizeEpubMargin(value: Int): Int =
    value.coerceIn(0, ReaderDisplayPreferences.MAX_EPUB_MARGIN)

private fun normalizeFontScale(fontScale: Double): Double =
    normalizeScale(
        fontScale,
        ReaderDisplayPreferences.MIN_FONT_SCALE,
        ReaderDisplayPreferences.MAX_FONT_SCALE,
    )

private fun normalizeLineSpacing(lineSpacing: Double): Double =
    normalizeScale(
        lineSpacing,
        ReaderDisplayPreferences.MIN_LINE_SPACING,
        ReaderDisplayPreferences.MAX_LINE_SPACING,
    )

private fun normalizeParagraphSpacing(paragraphSpacing: Double): Double =
    normalizeScale(
        paragraphSpacing,
        ReaderDisplayPreferences.MIN_PARAGRAPH_SPACING,
        ReaderDisplayPreferences.MAX_PARAGRAPH_SPACING,
    )

private fun normalizeScale(value: Double, min: Double, max: Double): Double =
    (value.coerceIn(min, max) * 10).roundToInt() / 10.0

/** Opaque per-platform handle [readerPreferencesFilePath] needs to locate the preferences
 * file — see [PlatformStorageContext] (shared with [SyncStateStore]/[AppPreferencesStore]). */
expect fun readerPreferencesFilePath(context: PlatformStorageContext): String
