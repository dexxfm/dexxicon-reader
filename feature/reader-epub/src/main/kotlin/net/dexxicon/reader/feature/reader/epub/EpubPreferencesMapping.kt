package net.dexxicon.reader.feature.reader.epub

import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.datastore.ReaderFontFamily
import net.dexxicon.reader.core.datastore.ReaderPageLayout
import net.dexxicon.reader.core.datastore.ReaderTheme
import org.readium.r2.navigator.epub.EpubPreferences
import org.readium.r2.navigator.preferences.Color
import org.readium.r2.navigator.preferences.ColumnCount
import org.readium.r2.navigator.preferences.FontFamily
import org.readium.r2.navigator.preferences.Spread
import org.readium.r2.navigator.preferences.Theme
import org.readium.r2.navigator.preferences.TextAlign

// A soft neutral grey — sits between the white and black page options without going fully dark.
// Not private: EpubReaderScreen's Background chip swatches reuse this exact value so the
// preview dot always matches what "Grey" actually renders.
val GREY_BACKGROUND = 0xFFC8CBCF.toInt()
private val GREY_TEXT = 0xFF17181A.toInt()

// Approximates Readium's built-in Theme.SEPIA/Theme.DARK page colours for the same reason —
// Readium doesn't expose these as named constants, so the swatch just has to look right next
// to the actual rendered page.
val SEPIA_BACKGROUND = 0xFFF5ECDC.toInt()

/** issue #613 — Readium's font weight scale (1.0 is normal): one step bolder for e-ink. */
const val EINK_FONT_WEIGHT = 1.5
val DARK_BACKGROUND = 0xFF000000.toInt()

internal fun ReaderDisplayPreferences.epubBackgroundColor(systemInDark: Boolean, wideViewport: Boolean): Int {
    val preferences = toEpubPreferences(systemInDark, wideViewport)
    return preferences.backgroundColor?.int ?: checkNotNull(preferences.theme).backgroundColor
}

fun ReaderDisplayPreferences.toEpubPreferences(
    systemInDark: Boolean,
    wideViewport: Boolean = false,
    spreadPageMargin: Double = 0.0,
    availableFontIds: Set<String> = emptySet(),
): EpubPreferences {
    val resolvedTheme = when (theme) {
        ReaderTheme.LIGHT -> Theme.LIGHT
        ReaderTheme.SEPIA -> Theme.SEPIA
        ReaderTheme.GREY -> Theme.LIGHT
        ReaderTheme.DARK -> Theme.DARK
        ReaderTheme.SEPIA_DARK, ReaderTheme.FERN, ReaderTheme.ARCTIC, ReaderTheme.MIDNIGHT, ReaderTheme.NORD,
        ReaderTheme.AMBER_NIGHT, ReaderTheme.DARK_MOSS, ReaderTheme.EINK, ReaderTheme.CUSTOM_1, ReaderTheme.CUSTOM_2 ->
            Theme.LIGHT
        ReaderTheme.SYSTEM -> if (systemInDark) Theme.DARK else Theme.LIGHT
    }
    val resolvedFontFamily = customFontFamilyId?.takeIf { it in availableFontIds }?.let {
        FontFamily(fontFamilyName(it))
    } ?: when (fontFamily) {
        ReaderFontFamily.SERIF -> FontFamily.SERIF
        ReaderFontFamily.SANS_SERIF -> FontFamily.SANS_SERIF
        ReaderFontFamily.CURSIVE -> FontFamily.CURSIVE
        ReaderFontFamily.FANTASY -> FontFamily.FANTASY
        ReaderFontFamily.MONOSPACE -> FontFamily.MONOSPACE
        ReaderFontFamily.ACCESSIBLE_DFA -> FontFamily.ACCESSIBLE_DFA
        ReaderFontFamily.IA_WRITER_DUOSPACE -> FontFamily.IA_WRITER_DUOSPACE
        ReaderFontFamily.OPEN_DYSLEXIC -> FontFamily.OPEN_DYSLEXIC
        null -> null
    }
    val customColors = if (theme == ReaderTheme.GREY) {
        Color(GREY_BACKGROUND) to Color(GREY_TEXT)
    } else {
        paintedColors?.let { Color(it.background) to Color(it.text) }
    }
    return EpubPreferences(
        fontFamily = resolvedFontFamily,
        fontSize = fontScale,
        // issue #613 — E-ink sets the text a weight bolder, so thin strokes hold up on the panel.
        fontWeight = if (theme == ReaderTheme.EINK) EINK_FONT_WEIGHT else null,
        lineHeight = lineSpacing,
        hyphens = hyphenation,
        paragraphIndent = paragraphIndent?.let { if (it) 1.0 else 0.0 },
        paragraphSpacing = paragraphSpacing,
        textAlign = justification?.let { if (it) TextAlign.JUSTIFY else TextAlign.START },
        // Readium applies these typography overrides only when publisher styles are disabled.
        publisherStyles = if (
            lineSpacing != null ||
            paragraphSpacing != null ||
            paragraphIndent != null ||
            justification != null ||
            hyphenation != null
        ) {
            false
        } else {
            null
        },
        theme = resolvedTheme,
        // These palettes aren't Readium built-ins; paint them over a neutral light base.
        backgroundColor = customColors?.first,
        textColor = customColors?.second,
        scroll = scroll,
        // issue #117: AUTO defers to Readium's own column logic, which doesn't split into two
        // columns on a wide viewport by itself — force TWO past the breakpoint instead. A
        // manual SINGLE/DOUBLE choice always wins regardless of viewport width.
        columnCount = when (pageLayout) {
            ReaderPageLayout.AUTO -> if (wideViewport) ColumnCount.TWO else ColumnCount.ONE
            ReaderPageLayout.SINGLE -> ColumnCount.ONE
            ReaderPageLayout.DOUBLE -> ColumnCount.TWO
        },
        // issue #467: the same choice for fixed-layout books, which Readium lays out as spreads
        // of whole pages rather than columns. Readium Android's own default is never, so Two-page
        // had no effect on them; a spread there starts with the cover on its own, then 1+2, 3+4.
        // Readium Android accepts only never or always here (Spread.AUTO fails its requirement).
        spread = when (pageLayout) {
            ReaderPageLayout.AUTO -> if (wideViewport) Spread.ALWAYS else null
            ReaderPageLayout.SINGLE -> Spread.NEVER
            ReaderPageLayout.DOUBLE -> Spread.ALWAYS
        },
        pageMargins = spreadPageMargin,
    )
}
