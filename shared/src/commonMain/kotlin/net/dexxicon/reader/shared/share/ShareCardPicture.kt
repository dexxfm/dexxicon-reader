package net.dexxicon.reader.shared.share

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter

// The mockup's card colours: a warm dark ground with a gold accent, the same in light and dark.
private val Top = Color(0xFF4A2C1C)
private val Bottom = Color(0xFF1D1310)
private val StoryTop = Color(0xFF5A3522)
private val StoryMid = Color(0xFF24170F)
private val StoryBottom = Color(0xFF120C09)
private val Ink = Color(0xFFF6EBDD)
private val Gold = Color(0xFFE8B36A)
private val Soft = Color(0xFFD9C8B4)
private val CreditInk = Color(0xFFB9A58F)
private val Blank = Color(0x33F6EBDD)

/** The card's width / height, and the pictures' sizes in pixels. */
const val CARD_ASPECT = 2f
const val CARD_WIDTH_PX = 1200
const val CARD_HEIGHT_PX = 600
const val STORY_WIDTH_PX = 1080
const val STORY_HEIGHT_PX = 1920

/**
 * issue #567 — the picture that goes with every post: [story] false is the landscape card (the
 * sheet's preview, and the picture for X, Bluesky, Facebook and More), true the Stories-size one
 * for Instagram. Drawn in units of the width, so it looks the same at any size.
 * [onCoverDone] is called once per cover when it has loaded or failed.
 */
@Composable
fun ShareCardPicture(card: ShareCard, story: Boolean, modifier: Modifier = Modifier, onCoverDone: (String?) -> Unit = {}) {
    val ground = if (story) {
        Brush.linearGradient(listOf(StoryTop, StoryMid, StoryBottom), start = Offset(0f, 0f), end = Offset(400f, Float.POSITIVE_INFINITY))
    } else {
        Brush.linearGradient(listOf(Top, Bottom), start = Offset(0f, 0f), end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY))
    }
    BoxWithConstraints(
        modifier
            .background(ground)
            .clipToBounds()
            .clearAndSetSemantics { contentDescription = "Share picture: " + card.description },
    ) {
        val u = maxWidth / (if (story) 390f else 358f)
        if (story) StoryLayout(card, u, onCoverDone) else CardLayout(card, u, onCoverDone)
    }
}

@Composable
private fun CardLayout(card: ShareCard, u: Dp, onCoverDone: (String?) -> Unit) {
    val inner = u * (179f - 28f)
    Row(Modifier.fillMaxSize().padding(u * 14f), horizontalArrangement = Arrangement.spacedBy(u * 14f)) {
        Covers(card, inner, u, gap = 4f, onCoverDone)
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(u * 3f)) {
            Line(card.eyebrow, u, 10.5f, Gold, FontWeight.ExtraBold, letter = 1.6f)
            Line(card.title, u, 20f, Ink, FontWeight.ExtraBold, lines = if (card.note != null || card.quote != null || card.about != null) 1 else 2, height = 1.1f)
            card.sub?.let { Line(it, u, 13f, Soft) }
            card.progress?.let { Progress(it, card.progressLabel, u, bar = 6f, labelSize = 13f, top = 6f) }
            card.facts?.let { Line(it, u, 12f, Soft) }
            card.stars?.let { Stars(it, u * 18f, Modifier.padding(top = u * 4f)) }
            card.quote?.let { Line("“$it”", u, 12f, Soft, style = FontStyle.Italic, lines = 2) }
            card.about?.let { Line(it, u, 12f, Soft, lines = 2) }
            card.note?.let { Line(it, u, 12f, Soft, lines = 2) }
            Spacer(Modifier.weight(1f))
            Line(SHARE_CREDIT, u, 10.5f, CreditInk, FontWeight.Bold)
        }
    }
}

@Composable
private fun StoryLayout(card: ShareCard, u: Dp, onCoverDone: (String?) -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(start = u * 34f, end = u * 34f, top = u * 64f, bottom = u * 34f),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(u * 10f),
    ) {
        Line(card.eyebrow, u, 13f, Gold, FontWeight.ExtraBold, letter = 2.4f, center = true)
        Spacer(Modifier.height(u * 8f))
        Covers(card, if (card.collage) u * 306f else u * 285f, u, gap = 6f, onCoverDone)
        Spacer(Modifier.height(u * 8f))
        Line(card.title, u, 36f, Ink, FontWeight.ExtraBold, lines = 3, height = 1.05f, center = true)
        card.sub?.let { Line(it, u, 18f, Soft, center = true) }
        card.progress?.let { Progress(it, card.progressLabel, u, bar = 8f, labelSize = 18f, top = 14f) }
        card.facts?.let { Line(it, u, 16f, Soft, center = true) }
        card.stars?.let { Stars(it, u * 30f, Modifier.padding(top = u * 6f)) }
        card.quote?.let { Line("“$it”", u, 16f, Soft, style = FontStyle.Italic, lines = 5, center = true) }
        card.about?.let { Line(it, u, 16f, Soft, lines = 5, center = true) }
        card.note?.let { Line(it, u, 16f, Soft, lines = 2, center = true) }
        Spacer(Modifier.weight(1f))
        Line(SHARE_CREDIT, u, 13f, CreditInk, FontWeight.Bold, center = true)
    }
}

/** One cover (2:3, [height] tall), a 2×2 collage of up to four, or nothing. */
@Composable
private fun Covers(card: ShareCard, height: Dp, u: Dp, gap: Float, onCoverDone: (String?) -> Unit) {
    when {
        card.covers.isEmpty() -> Unit
        !card.collage -> Cover(card.covers.first(), Modifier.width(height * (2f / 3f)).height(height), u * 6f, u * 10f, onCoverDone)
        else -> {
            val g = u * gap
            val cellH = (height - g) / 2
            val cellW = cellH * (2f / 3f)
            val n = card.covers.size.coerceAtMost(4)
            // Two or three covers sit in one row in the collage's space, rather than beside blanks.
            if (n < 4) {
                val blockW = cellW * 2 + g
                val w = (blockW - g * (n - 1)) / n
                Box(Modifier.width(blockW).height(height), contentAlignment = Alignment.Center) {
                    Row(horizontalArrangement = Arrangement.spacedBy(g)) {
                        card.covers.take(n).forEach { url ->
                            Cover(url, Modifier.width(w).height(w * 1.5f), u * 4f, u * 6f, onCoverDone)
                        }
                    }
                }
                return
            }
            Column(verticalArrangement = Arrangement.spacedBy(g)) {
                for (row in 0 until 2) {
                    Row(horizontalArrangement = Arrangement.spacedBy(g)) {
                        for (col in 0 until 2) {
                            val url = card.covers.getOrNull(row * 2 + col)
                            Cover(url, Modifier.width(cellW).height(cellH), u * 4f, u * 6f, onCoverDone, blank = row * 2 + col >= card.covers.size)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Cover(url: String?, modifier: Modifier, corner: Dp, elevation: Dp, onCoverDone: (String?) -> Unit, blank: Boolean = false) {
    val shape = RoundedCornerShape(corner)
    Box(modifier.shadow(if (blank) 0.dp else elevation, shape).clip(shape).background(Blank)) {
        if (url != null && !blank) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                onState = { state ->
                    if (state is AsyncImagePainter.State.Success || state is AsyncImagePainter.State.Error) onCoverDone(url)
                },
            )
        }
    }
}

@Composable
private fun Line(
    text: String,
    u: Dp,
    size: Float,
    color: Color,
    weight: FontWeight = FontWeight.Normal,
    lines: Int = 1,
    letter: Float = 0f,
    height: Float = 1.3f,
    style: FontStyle = FontStyle.Normal,
    center: Boolean = false,
) {
    val density = LocalDensity.current
    // Sized from the card's own unit, not the user's font scale: the picture is a picture.
    val px = with(density) { (u * size).toPx() }
    val fontSize: TextUnit = with(density) { (px / fontScale).toSp() }
    val letterSize: TextUnit = with(density) { (u * letter).toPx().div(fontScale).toSp() }
    Text(
        text,
        maxLines = lines,
        overflow = TextOverflow.Ellipsis,
        textAlign = if (center) TextAlign.Center else TextAlign.Start,
        style = MaterialTheme.typography.bodyMedium.merge(
            TextStyle(
                color = color,
                fontSize = fontSize,
                lineHeight = fontSize * height,
                fontWeight = weight,
                fontStyle = style,
                letterSpacing = letterSize,
            ),
        ),
        modifier = if (center) Modifier.fillMaxWidth() else Modifier,
    )
}

@Composable
private fun Progress(fraction: Float, label: String?, u: Dp, bar: Float, labelSize: Float, top: Float) {
    Row(Modifier.fillMaxWidth().padding(top = u * top), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(u * 8f)) {
        Box(Modifier.weight(1f).height(u * bar).clip(RoundedCornerShape(u * bar)).background(Ink.copy(alpha = 0.2f))) {
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(u * bar)).background(Gold))
        }
        label?.let { Line(it, u, labelSize, Ink, FontWeight.Bold) }
    }
}

private const val STAR = "M12 3.5l2.6 5.3 5.9.9-4.3 4.1 1 5.8L12 16.9l-5.2 2.7 1-5.8L3.5 9.7l5.9-.9z"

/** [count] gold stars of five. */
@Composable
private fun Stars(count: Int, size: Dp, modifier: Modifier = Modifier) {
    val path = remember { PathParser().parsePathString(STAR).toPath() }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(size * 0.22f)) {
        for (n in 1..5) {
            Canvas(Modifier.size(size)) {
                scale(this.size.width / 24f, pivot = Offset.Zero) {
                    if (n <= count) drawPath(path, Gold, style = Fill)
                    drawPath(path, Gold, style = Stroke(width = 1.8f))
                }
            }
        }
    }
}
