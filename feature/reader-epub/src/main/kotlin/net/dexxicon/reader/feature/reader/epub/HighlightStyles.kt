package net.dexxicon.reader.feature.reader.epub

import android.os.Parcel
import android.os.Parcelable
import androidx.annotation.ColorInt
import net.dexxicon.reader.core.datastore.ReaderDisplayPreferences
import net.dexxicon.reader.core.datastore.ReaderTheme
import net.dexxicon.reader.core.model.HighlightStyle
import org.readium.r2.navigator.Decoration
import org.readium.r2.navigator.html.HtmlDecorationTemplate
import org.readium.r2.navigator.html.HtmlDecorationTemplates
import org.readium.r2.navigator.html.toCss

/** Readium's own highlight opacity — right on a light page. */
private const val LIGHT_PAGE_ALPHA = 0.3

/** issue #279 — on a black page the 30% tint all but vanished (yellow read as dim olive). */
private const val DARK_PAGE_ALPHA = 0.5

/**
 * issue #279 — a highlight painted at [DARK_PAGE_ALPHA], for dark reader pages. A style of its
 * own (rather than a different alpha for the one highlight template) because Readium fixes the
 * templates when the navigator is created, while the reader's theme can change mid-book:
 * switching style re-applies the decorations with the right tint straight away.
 */
internal data class StrongHighlight(
    @ColorInt override val tint: Int,
    override val isActive: Boolean = false,
) : Decoration.Style, Decoration.Style.Tinted, Decoration.Style.Activable {
    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(tint)
        dest.writeInt(if (isActive) 1 else 0)
    }

    companion object CREATOR : Parcelable.Creator<StrongHighlight> {
        override fun createFromParcel(source: Parcel): StrongHighlight =
            StrongHighlight(source.readInt(), source.readInt() == 1)

        override fun newArray(size: Int): Array<StrongHighlight?> = arrayOfNulls(size)
    }
}

internal data class MarkDecoration(
    @ColorInt override val tint: Int,
    val style: HighlightStyle,
) : Decoration.Style, Decoration.Style.Tinted {
    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(tint)
        dest.writeString(style.serverValue)
    }

    companion object CREATOR : Parcelable.Creator<MarkDecoration> {
        override fun createFromParcel(source: Parcel): MarkDecoration =
            MarkDecoration(source.readInt(), HighlightStyle.fromServer(source.readString()))

        override fun newArray(size: Int): Array<MarkDecoration?> = arrayOfNulls(size)
    }
}

/**
 * issue #811 — X-Ray's underline. Readium's own is a border, and Readium CSS's night mode turns
 * every border to the text's colour (`border-color: currentColor !important`), so on a dark page
 * it came out white. [xrayUnderlineTemplate] sets its colour inline with `!important`, which wins.
 */
internal data class XRayUnderlineStyle(@ColorInt override val tint: Int) : Decoration.Style, Decoration.Style.Tinted {
    override fun describeContents(): Int = 0

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeInt(tint)
    }

    companion object CREATOR : Parcelable.Creator<XRayUnderlineStyle> {
        override fun createFromParcel(source: Parcel): XRayUnderlineStyle = XRayUnderlineStyle(source.readInt())

        override fun newArray(size: Int): Array<XRayUnderlineStyle?> = arrayOfNulls(size)
    }
}

private fun xrayUnderlineTemplate() = HtmlDecorationTemplate(
    layout = HtmlDecorationTemplate.Layout.BOXES,
    element = { decoration ->
        val color = (decoration.style as XRayUnderlineStyle).tint.toCss()
        """<div style="box-sizing: border-box; border: 0 solid $color !important; border-bottom-width: 2px !important;"/>"""
    },
)

/** Readium's default decoration templates, plus [StrongHighlight] — the same highlight template
 *  at [DARK_PAGE_ALPHA], and X-Ray's underline. */
internal fun highlightDecorationTemplates(): HtmlDecorationTemplates =
    HtmlDecorationTemplates.defaultTemplates(alpha = LIGHT_PAGE_ALPHA).apply {
        HtmlDecorationTemplates.defaultTemplates(alpha = DARK_PAGE_ALPHA)[Decoration.Style.Highlight::class]
            ?.let { set(StrongHighlight::class, it) }
        set(XRayUnderlineStyle::class, xrayUnderlineTemplate())
        set(
            MarkDecoration::class,
            HtmlDecorationTemplate(
                layout = HtmlDecorationTemplate.Layout.BOXES,
                element = { decoration ->
                    val mark = decoration.style as MarkDecoration
                    val color = mark.tint.toCss()
                    val css = when (mark.style) {
                        HighlightStyle.STRIKETHROUGH -> "background: linear-gradient(transparent calc(50% - 1px), $color calc(50% - 1px), $color calc(50% + 1px), transparent calc(50% + 1px));"
                        HighlightStyle.SQUIGGLY -> "background: linear-gradient(135deg, transparent 40%, $color 40%, $color 60%, transparent 60%) 0 100% / 6px 4px repeat-x, linear-gradient(45deg, transparent 40%, $color 40%, $color 60%, transparent 60%) 3px 100% / 6px 4px repeat-x;"
                        HighlightStyle.INVERT -> "background-color: $color; mix-blend-mode: difference;"
                        else -> ""
                    }
                    """<div style="$css"/>"""
                },
            ),
        )
    }

/** issue #279 — the highlight style for a highlight of [tint] on this reader page. */
internal fun highlightStyle(@ColorInt tint: Int, darkPage: Boolean, style: HighlightStyle): Decoration.Style =
    when (style) {
        HighlightStyle.HIGHLIGHT -> if (darkPage) StrongHighlight(tint) else Decoration.Style.Highlight(tint = tint, isActive = false)
        HighlightStyle.UNDERLINE -> Decoration.Style.Underline(tint = tint, isActive = false)
        else -> MarkDecoration(tint, style)
    }

/** Whether the reader page is dark — same resolution as [toEpubPreferences]'s theme. */
internal fun ReaderDisplayPreferences.hasDarkPage(systemInDark: Boolean): Boolean =
    theme == ReaderTheme.DARK ||
        (theme == ReaderTheme.SYSTEM && systemInDark) ||
        // issue #261 — a painted palette (Midnight, Nord, a dark custom one) by its own colours.
        paintedColors?.isDark == true
