package net.dexxicon.reader.shared.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import net.dexxicon.reader.core.data.stats.YearEverywhere
import net.dexxicon.reader.core.data.stats.YearInReview
import net.dexxicon.reader.core.data.stats.YearStory
import net.dexxicon.reader.core.data.stats.YearBook
import net.dexxicon.reader.core.data.stats.pickHighlight

// ---- Colours and sizes, from the approved #506 mockups ------------------------------------------

private val TEAL = Color(0xFF0F3D35)
private val GOLD = Color(0xFFFFD27A)
private val READING = Color(0xFFDCE6FF)
private val LISTENING = Color(0xFFF0A24B)
private val SUMMARY_MUTED = Color(0xFFB4BBB9)
private val TOP_BOOK_MUTED = Color(0xFFEFC4C9)
private val FOLD_BACKGROUND = Color(0xFF050606)
private val GENRE_COLORS = listOf(Color(0xFFB9E4D6), Color(0xFF8FB4FF), Color(0xFFF0A24B), Color(0xFFFF9DAA))
private val OTHER_GENRE = Color.White.copy(alpha = 0.4f)

private fun background(card: YearCard): Color = when (card) {
    YearCard.OPEN -> TEAL
    YearCard.FINISHED -> Color(0xFF4A0F1D)
    YearCard.MONTHS -> Color(0xFF1B2A5C)
    YearCard.WHEN -> Color(0xFF3A1A4A)
    YearCard.AUTHORS -> Color(0xFF173A2D)
    YearCard.TOP_BOOK -> Color(0xFF3A0A14)
    YearCard.HIGHLIGHT -> Color(0xFF5E3D0F)
    YearCard.STATS -> Color(0xFF20304A)
    YearCard.SUMMARY -> Color(0xFF0B0C0C)
}

/** Stand-in covers, for books whose cover hasn't loaded or doesn't exist: (background, ink). */
private val COVER_COLORS = listOf(
    Color(0xFF8A1428) to Color(0xFFFFE9C9),
    Color(0xFF1F4B3A) to Color(0xFFE7FFC2),
    Color(0xFF17446E) to Color(0xFFDCEBFF),
    Color(0xFFE3A72F) to Color(0xFF251A05),
    Color(0xFFBFE3D8) to Color(0xFF0E3329),
    Color(0xFF8C2F55) to Color(0xFFFFE3EC),
    Color(0xFF8A5200) to Color(0xFFFFEBCB),
    Color(0xFF233C9C) to Color(0xFFE5E9FF),
    Color(0xFF33404A) to Color(0xFFE3F0F7),
    Color(0xFF5D6B2F) to Color(0xFFF3F7D9),
)

private const val CARD_MILLIS = 7_000f
private val FOLD_BREAKPOINT = 720.dp
private const val CARD_ASPECT = 390f / 844f

// ---- The Stats-tab way in ----------------------------------------------------------------------

/** issue #506 — the banner at the top of Stats › Me, from 20 December to 20 January. */
@Composable
internal fun YearBanner(year: Int, review: Load<YearEverywhere>, onOpen: () -> Unit) {
    val story = (review as? Load.Ready)?.value?.story
    val line = when (review) {
        is Load.Ready -> bannerLine(review.value.story)
        is Load.Loading -> "Adding up your year…"
        is Load.Failed -> review.message
    }
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(TEAL)
            .clickable(enabled = story != null, role = Role.Button, onClickLabel = "See your year", onClick = onOpen)
            .padding(horizontal = 18.dp, vertical = 16.dp),
    ) {
        val covers = story?.books.orEmpty().takeLast(3)
        if (covers.isNotEmpty()) {
            Row(
                Modifier.align(Alignment.BottomEnd).clearAndSetSemantics {},
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                covers.forEachIndexed { i, book ->
                    StoryCover(book, i, 38.dp, 56.dp, 7, rotation = listOf(-8f, 4f, -3f)[i])
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StoryText("YEAR IN REVIEW", 11, FontWeight.Bold, alpha = 0.8f, spacing = 1.2f)
            StoryText("Your $year in books", 30, FontWeight.ExtraBold, spacing = -1f, lineHeight = 1f, maxLines = 1, heading = true)
            StoryText(line, 14, alpha = 0.82f)
            Row(
                Modifier
                    .padding(top = 2.dp)
                    .height(44.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color.White)
                    .padding(horizontal = 18.dp)
                    .clearAndSetSemantics {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (story == null && review is Load.Loading) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = TEAL, strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = TEAL, modifier = Modifier.size(18.dp))
                }
                StoryText("See your year", 15, FontWeight.ExtraBold, color = TEAL)
            }
        }
    }
}

/** issue #506 — which servers the year leaves out, and why. */
@Composable
internal fun YearLeftOutNote(review: Load<YearEverywhere>) {
    val year = (review as? Load.Ready)?.value ?: return
    val notes = buildList {
        if (year.noPermission.isNotEmpty()) {
            val names = joinAnd(year.noPermission.map { it.displayName })
            val one = year.noPermission.size == 1
            add(
                "$names ${if (one) "isn’t" else "aren’t"} counted: this account can’t see reading stats there. " +
                    "An admin can turn on the stats permission.",
            )
        }
        if (year.failed.isNotEmpty()) {
            add("Couldn’t reach ${joinAnd(year.failed.map { it.first.displayName })} for your year · pull down to retry")
        }
    }
    val colors = MaterialTheme.colorScheme
    notes.forEach { note ->
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surfaceContainer)
                .border(1.dp, colors.outlineVariant, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Outlined.Info, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
            Text(note, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
    }
}

// ---- The story -----------------------------------------------------------------------------------

/**
 * issue #506 — the story: a card at a time on a phone, two side by side on a foldable or tablet.
 * Tap to go on (the left third goes back), hold to pause; each card moves on by itself after a
 * few seconds, except the last.
 */
@Composable
@OptIn(ExperimentalComposeUiApi::class)
fun YearStoryScreen(story: YearStory, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val cards = remember(story) { yearCards(story) }
    val share = rememberPictureSharer()
    var highlight by remember(story) { mutableStateOf(pickHighlight(story.highlights.size, null)) }
    BoxWithConstraints(Modifier.fillMaxSize().background(FOLD_BACKGROUND)) {
        val perPage = if (maxWidth >= FOLD_BREAKPOINT && maxWidth > maxHeight * 0.8f) 2 else 1
        val pages = (cards.size + perPage - 1) / perPage
        var page by remember(story, perPage) { mutableIntStateOf(0) }
        var progress by remember { mutableFloatStateOf(0f) }
        var paused by remember { mutableStateOf(false) }
        val last = page >= pages - 1
        fun go(to: Int) {
            page = to.coerceIn(0, pages - 1)
        }
        LaunchedEffect(page, pages) {
            progress = 0f
            if (last) {
                progress = 1f
                return@LaunchedEffect
            }
            var before = withFrameMillis { it }
            while (progress < 1f) {
                val now = withFrameMillis { it }
                if (!paused) progress = (progress + (now - before) / CARD_MILLIS).coerceAtMost(1f)
                before = now
            }
            go(page + 1)
        }
        val shown = cards.subList(page * perPage, minOf(cards.size, page * perPage + perPage))
        val gestures = Modifier.pointerInput(page, pages, shown) {
            detectTapGestures(
                onPress = {
                    paused = true
                    tryAwaitRelease()
                    paused = false
                },
                onTap = { at -> if (at.x < size.width / 3f) go(page - 1) else if (!last) go(page + 1) },
                onLongPress = {
                    if (YearCard.HIGHLIGHT in shown) highlight = pickHighlight(story.highlights.size, highlight)
                },
            )
        }
        if (perPage == 1) {
            StoryCard(
                story, cards, shown.single(), progress, page * perPage, highlight, share, onClose,
                Modifier.fillMaxSize().then(gestures), fullScreen = true,
            )
        } else {
            // Room for the system bars and a margin round the pair.
            val cardWidth = min((maxWidth - 84.dp) / 2, (maxHeight - 96.dp) * CARD_ASPECT)
            Row(
                Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp).then(gestures),
                horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                shown.forEachIndexed { i, card ->
                    StoryCard(
                        story, cards, card, progress, page * perPage + i, highlight, share, onClose,
                        Modifier.width(cardWidth).aspectRatio(CARD_ASPECT).clip(RoundedCornerShape(24.dp)),
                        fullScreen = false,
                    )
                }
            }
        }
    }
}

/** One card: its colour field and words (what Share captures), with the segments and buttons over them. */
@Composable
private fun StoryCard(
    story: YearStory,
    cards: List<YearCard>,
    card: YearCard,
    progress: Float,
    index: Int,
    highlight: Int?,
    share: ((androidx.compose.ui.graphics.ImageBitmap, String) -> Unit)?,
    onClose: () -> Unit,
    modifier: Modifier,
    fullScreen: Boolean,
) {
    val layer = rememberGraphicsLayer()
    val panel = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()
    val inset = if (fullScreen) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier
    fun shareLayer(which: GraphicsLayer, name: String) {
        val to = share ?: return
        scope.launch { to(which.toImageBitmap(), name) }
    }
    Box(modifier.background(background(card))) {
        Column(
            Modifier.fillMaxSize().capture(layer).background(background(card)).then(inset)
                .padding(top = 26.dp),
        ) {
            StoryText(
                "${story.year} IN BOOKS", 12, FontWeight.Bold, alpha = 0.75f, spacing = 1.2f,
                modifier = Modifier.padding(start = 20.dp, bottom = 26.dp).clearAndSetSemantics {},
            )
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                when (card) {
                    YearCard.OPEN -> OpenCard(story)
                    YearCard.FINISHED -> FinishedCard(story)
                    YearCard.MONTHS -> MonthsCard(story)
                    YearCard.WHEN -> WhenCard(story)
                    YearCard.AUTHORS -> AuthorsCard(story)
                    YearCard.TOP_BOOK -> TopBookCard(story)
                    YearCard.HIGHLIGHT -> HighlightCard(story, highlight)
                    YearCard.STATS -> StatsCard(story)
                    YearCard.SUMMARY -> SummaryCard(
                        story,
                        panel,
                        onShare = if (share != null) ({ shareLayer(panel, "my-${story.year}-in-books") }) else null,
                        onDone = onClose,
                    )
                }
            }
        }
        // Segments, Share and Close sit over the card and stay out of the shared picture.
        Column(Modifier.fillMaxWidth().then(inset)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 8.dp)
                    .clearAndSetSemantics { contentDescription = "Card ${index + 1} of ${cards.size}" },
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                cards.indices.forEach { i ->
                    val fill = when {
                        i < index -> 1f
                        i == index -> progress
                        else -> 0f
                    }
                    Box(Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.3f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(fill).background(Color.White))
                    }
                }
            }
            Row(Modifier.align(Alignment.End).padding(end = 8.dp, top = 2.dp)) {
                if (share != null) {
                    IconButton(onClick = { shareLayer(layer, "${story.year}-in-books-${index + 1}") }) {
                        Icon(Icons.Outlined.IosShare, contentDescription = "Share this card", tint = Color.White)
                    }
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, contentDescription = "Close", tint = Color.White)
                }
            }
        }
    }
}

/** Draws the content into [layer] as well, so it can be turned into a picture. */
private fun Modifier.capture(layer: GraphicsLayer): Modifier = drawWithContent {
    layer.record { this@drawWithContent.drawContent() }
    drawLayer(layer)
}

// ---- Cards ---------------------------------------------------------------------------------------

@Composable
private fun ColumnScope.OpenCard(story: YearStory) {
    val books = story.books.takeLast(9)
    val tilt = listOf(-6f, 3f, -2f, 4f, -5f, 2f, -3f, 5f, -4f)
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 18.dp), contentAlignment = Alignment.TopCenter) {
        val w = min(96.dp, min((maxWidth - 32.dp) / 3, ((maxHeight - 28.dp) / 3) / 1.46f))
        if (books.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.clearAndSetSemantics {}) {
                books.chunked(3).forEachIndexed { row, three ->
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        three.forEachIndexed { col, book ->
                            val i = row * 3 + col
                            StoryCover(book, i, w, w * 1.46f, 13, rotation = tilt[i])
                        }
                    }
                }
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        StoryText(story.year.toString(), 104, FontWeight.ExtraBold, spacing = -5f, lineHeight = 0.9f, heading = true)
        StoryText("Your year in books", 22, FontWeight.Bold, lineHeight = 1.25f)
        StoryText(openingLine(story), 15, alpha = 0.78f)
    }
    StoryText("Tap to start", 13, FontWeight.SemiBold, alpha = 0.7f, modifier = Modifier.align(Alignment.CenterHorizontally))
}

@Composable
private fun ColumnScope.FinishedCard(story: YearStory) {
    Column(Modifier.padding(top = 12.dp).semantics(mergeDescendants = true) {}) {
        StoryText("You finished", 22, FontWeight.Bold)
        StoryText(formatCount(story.finished), 120, FontWeight.ExtraBold, spacing = -6f, lineHeight = 0.95f)
        StoryText(if (story.finished == 1) "book" else "books", 26, FontWeight.ExtraBold, spacing = -0.5f)
    }
    StoryText(finishedLine(story), 17, alpha = 0.85f, lineHeight = 1.4f)
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
        val w = min(70.dp, (maxWidth - 36.dp) / 4)
        val h = w * 1.46f
        val rows = ((maxHeight + 12.dp) / (h + 12.dp)).toInt().coerceIn(0, 3)
        val room = rows * 4
        if (room > 0) {
            val more = story.books.size - room
            val shown = if (more > 0) story.books.takeLast(room - 1) else story.books.takeLast(room)
            val tiles: List<YearBook?> = shown + if (more > 0) listOf(null) else emptyList()
            Column(Modifier.fillMaxWidth().clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                tiles.chunked(4).forEach { four ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        four.forEachIndexed { i, book ->
                            if (book != null) {
                                StoryCover(book, story.books.indexOf(book), w, h, 10, shadow = false)
                            } else {
                                Box(
                                    Modifier.size(w, h).clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center,
                                ) { StoryText("+${more + 1}", 18, FontWeight.ExtraBold) }
                            }
                        }
                        repeat(4 - four.size) { Spacer(Modifier.width(w)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.MonthsCard(story: YearStory) {
    val best = story.bestMonth
    Column(Modifier.padding(top = 12.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        StoryText("Month by month", 22, FontWeight.Bold)
        StoryText(hoursLong(story.totalSeconds), 64, FontWeight.ExtraBold, spacing = -3f, lineHeight = 1f, maxLines = 1)
        splitLine(story)?.let { StoryText(it, 16, alpha = 0.8f) }
    }
    val bestLine = bestMonthLine(story)
    if (best != null && bestLine != null) {
        Row(
            Modifier
                .padding(top = 16.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color.Black.copy(alpha = 0.25f))
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .semantics(mergeDescendants = true) {},
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StoryText(monthName(best + 1), 30, FontWeight.ExtraBold)
            StoryText(bestLine, 15, lineHeight = 1.35f)
        }
    }
    Spacer(Modifier.weight(1f))
    val max = story.months.maxOf { it.total }.coerceAtLeast(1)
    val summary = story.months.withIndex().filter { it.value.total > 0 }.joinToString { "${monthName(it.index + 1)} ${hoursShort(it.value.total)}" }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().height(200.dp).clearAndSetSemantics { contentDescription = "Time per month: $summary" },
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            story.months.forEachIndexed { i, month ->
                val alpha = if (i == best) 1f else 0.8f
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.Bottom)) {
                    listOf(LISTENING to month.listening, Color.White.copy(alpha = 0.55f) to month.unsplit, READING to month.reading)
                        .filter { it.second > 0 }
                        .forEachIndexed { part, (color, seconds) ->
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height((184.dp * (seconds.toFloat() / max)).coerceAtLeast(2.dp))
                                    .clip(if (part == 0) RoundedCornerShape(5.dp, 5.dp, 2.dp, 2.dp) else RoundedCornerShape(2.dp))
                                    .background(color.copy(alpha = color.alpha * alpha)),
                            )
                        }
                }
            }
        }
        Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (1..12).forEach { m ->
                StoryText(
                    monthName(m).take(1), 12, if (m - 1 == best) FontWeight.ExtraBold else FontWeight.Medium,
                    alpha = if (m - 1 == best) 1f else 0.7f, align = TextAlign.Center, modifier = Modifier.weight(1f),
                )
            }
        }
        Row(Modifier.padding(top = 6.dp).clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            if (story.readingSeconds > 0) Legend(READING, "Reading")
            if (story.listeningSeconds > 0) Legend(LISTENING, "Listening")
            if (story.unsplitSeconds > 0) Legend(Color.White.copy(alpha = 0.55f), "Reading or listening")
        }
    }
}

@Composable
private fun Legend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(color))
        StoryText(label, 14)
    }
}

@Composable
private fun ColumnScope.WhenCard(story: YearStory) {
    val peak = story.peak
    Column(Modifier.padding(top = 12.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        StoryText("When you read", 22, FontWeight.Bold)
        if (peak != null) {
            StoryText(peakHeadline(peak), 44, FontWeight.ExtraBold, spacing = -1.6f, lineHeight = 1.05f)
            StoryText(peakLine(peak), 16, alpha = 0.82f, lineHeight = 1.4f)
        }
    }
    if (peak != null) {
        val max = story.hours.max().coerceAtLeast(1)
        val lit = (0 until 4).map { (peak.startHour + it) % 24 }.toSet()
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth().height(96.dp).clearAndSetSemantics {
                    contentDescription = "Time by hour of day, most from ${hourName(peak.startHour)} to ${hourName(peak.startHour + 4)}"
                },
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                story.hours.forEachIndexed { h, seconds ->
                    Box(
                        Modifier.weight(1f).height((96.dp * (seconds.toFloat() / max)).coerceAtLeast(3.dp))
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (h in lit) GOLD else Color.White.copy(alpha = 0.35f)),
                    )
                }
            }
            Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("midnight", "6 am", "noon", "6 pm", "11 pm").forEach { StoryText(it, 12, alpha = 0.7f) }
            }
        }
    }
    val weekdays = weekdayLine(story.weekdays)
    if (weekdays != null) {
        val lit = weekdaysLit(story.weekdays)
        val max = story.weekdays.max().coerceAtLeast(1)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StoryText(weekdays, 16, FontWeight.Bold)
            Row(Modifier.fillMaxWidth().height(60.dp).clearAndSetSemantics {}, verticalAlignment = Alignment.Bottom) {
                story.weekdays.forEachIndexed { d, seconds ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val dot = 14.dp + 24.dp * (seconds.toFloat() / max)
                        Box(Modifier.size(dot).clip(CircleShape).background(if (d in lit) GOLD else Color.White.copy(alpha = 0.35f)))
                        StoryText(weekdayShort(d), 12, alpha = 0.8f)
                    }
                }
            }
        }
    }
    Spacer(Modifier.weight(1f))
    if (story.activeDays.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StoryText(daysLine(story), 16, FontWeight.Bold)
            DayGrid(story)
        }
    }
}

/** Every day of the window as a small square, a week to a column, lit on the days with a book. */
@Composable
private fun DayGrid(story: YearStory) {
    val start = story.windowStart
    val end = story.windowEnd
    val first = YearInReview.weekdayIndex(start.dayOfWeek)
    val weeks = (first + start.daysUntil(end) + 1 + 6) / 7
    BoxWithConstraints(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "Days you read this year" }) {
        val gap = 1.5.dp
        val cell = (maxWidth - gap * (weeks - 1)) / weeks
        Canvas(Modifier.fillMaxWidth().height(cell * 7 + gap * 6)) {
            val c = cell.toPx()
            val g = gap.toPx()
            var day: LocalDate = start
            var i = first
            while (day <= end) {
                val seconds = story.daySeconds[day]
                val level = when {
                    seconds != null && seconds >= 3600 -> 1f
                    seconds != null && seconds >= 900 -> 0.6f
                    seconds != null && seconds > 0 -> 0.3f
                    day in story.activeDays -> 0.6f
                    else -> 0f
                }
                val color = if (level > 0f) GOLD.copy(alpha = level) else Color.White.copy(alpha = 0.12f)
                drawRoundRect(
                    color,
                    topLeft = Offset((i / 7) * (c + g), (i % 7) * (c + g)),
                    size = Size(c, c),
                    cornerRadius = CornerRadius(c / 5),
                )
                day = day.plus(1, DateTimeUnit.DAY)
                i++
            }
        }
    }
}

@Composable
private fun ColumnScope.AuthorsCard(story: YearStory) {
    Column(Modifier.padding(top = 12.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        StoryText("Who you read", 22, FontWeight.Bold)
        StoryText("${plural(story.authorCount, "author")} this year", 16, alpha = 0.8f)
    }
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        story.topAuthors.forEachIndexed { i, author ->
            Row(
                Modifier.semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                StoryText("${i + 1}", 48, FontWeight.ExtraBold, color = GENRE_COLORS[0], spacing = -2f, lineHeight = 1f, modifier = Modifier.width(44.dp))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    StoryText(author.name, 21, FontWeight.ExtraBold, maxLines = 2)
                    StoryText(authorLine(author.books, author.seconds), 14, alpha = 0.78f)
                }
            }
        }
    }
    Spacer(Modifier.weight(1f))
    if (story.genres.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            StoryText("What you read", 18, FontWeight.ExtraBold)
            fun colorOf(i: Int, name: String) = if (name == "Other" && i == story.genres.lastIndex) OTHER_GENRE else GENRE_COLORS[i % GENRE_COLORS.size]
            Row(
                Modifier.fillMaxWidth().height(16.dp).clip(RoundedCornerShape(8.dp)).clearAndSetSemantics {},
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                story.genres.forEachIndexed { i, g ->
                    Box(Modifier.weight(g.percent.toFloat().coerceAtLeast(1f)).fillMaxHeight().background(colorOf(i, g.name)))
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                story.genres.forEachIndexed { i, g ->
                    Row(
                        Modifier.semantics(mergeDescendants = true) {},
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(colorOf(i, g.name)))
                        StoryText(g.name, 15, modifier = Modifier.weight(1f), maxLines = 1)
                        StoryText("${g.percent}%", 15, FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.TopBookCard(story: YearStory) {
    val top = story.topBook ?: return
    val book = top.book
    StoryText("The one you couldn't put down", 22, FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        val h = min(290.dp, maxHeight - 8.dp)
        StoryCover(book, story.books.indexOf(book), h * (196f / 290f), h, 30)
    }
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        StoryText(book.title, 36, FontWeight.ExtraBold, spacing = -1f, align = TextAlign.Center, maxLines = 2, lineHeight = 1.1f)
        StoryText(topBookLine(book.authors.firstOrNull(), book.finishedOn), 16, color = TOP_BOOK_MUTED, align = TextAlign.Center)
    }
    val tiles = listOfNotNull(
        top.daysToFinish?.let { (if (it == 1) "1 day" else "$it days") to "start to finish" },
        book.seconds?.takeIf { it > 0 }?.let { hoursShort(it) to if (book.audio) "listening" else "reading" },
        book.sittings?.let { formatCount(it) to if (it == 1) "sitting" else "sittings" },
    )
    if (tiles.isNotEmpty()) BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Narrow tiles (a card on a fold) shrink the number rather than cut it to "3 da…".
        val room = (maxWidth - 8.dp * (tiles.size - 1)) / tiles.size - 24.dp
        val longest = tiles.maxOf { it.first.length }
        val size = minOf(22, (room.value / (longest * 0.62f)).toInt()).coerceAtLeast(13)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tiles.forEach { (value, label) ->
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Color.Black.copy(alpha = 0.3f)).padding(12.dp)
                        .semantics(mergeDescendants = true) {},
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    StoryText(value, size, FontWeight.ExtraBold, maxLines = 1)
                    StoryText(label, 12, color = TOP_BOOK_MUTED)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.HighlightCard(story: YearStory, index: Int?) {
    val all = story.highlights
    val h = index?.let { all.getOrNull(it) } ?: all.firstOrNull() ?: return
    Column(Modifier.padding(top = 12.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        StoryText("A line you kept", 22, FontWeight.Bold)
        StoryText(
            if (all.size == 1) "Your one highlight this year" else "One of your ${formatCount(all.size)} highlights this year",
            16, alpha = 0.8f,
        )
    }
    Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center) {
        Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            StoryText("“", 96, color = GOLD, family = FontFamily.Serif, lineHeight = 0.6f, modifier = Modifier.clearAndSetSemantics {})
            val size = when {
                h.text.length > 400 -> 18
                h.text.length > 220 -> 22
                h.text.length > 120 -> 26
                else -> 30
            }
            StoryText(h.text, size, family = FontFamily.Serif, lineHeight = 1.35f, maxLines = 14)
            StoryText(highlightLine(h.bookTitle, h.author, h.createdOn), 15, alpha = 0.82f)
        }
    }
    if (all.size > 1) {
        StoryText("Tap and hold to pick another", 13, FontWeight.SemiBold, alpha = 0.7f, modifier = Modifier.align(Alignment.CenterHorizontally))
    }
}

@Composable
private fun ColumnScope.StatsCard(story: YearStory) {
    StoryText(
        "Your Reading Stats", 58, FontWeight.ExtraBold, color = GOLD, spacing = -2.4f, lineHeight = 0.95f,
        modifier = Modifier.padding(top = 36.dp), heading = true,
    )
    val facts = buildList {
        story.averageSittingMinutes?.let {
            add(minutesShort(it) to "your average sitting")
            add(formatCount(story.longSittings) to "sittings over two hours")
        }
        if (story.seriesStarted > 0) add("${story.seriesFinished} of ${story.seriesStarted}" to "series you started, finished")
    }
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        facts.forEach { (value, label) ->
            Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StoryText(value, 26, FontWeight.ExtraBold, spacing = -0.5f, maxLines = 1, modifier = Modifier.width(104.dp))
                StoryText(label, 15, alpha = 0.82f)
            }
        }
    }
}

@Composable
private fun ColumnScope.SummaryCard(story: YearStory, panel: GraphicsLayer, onShare: (() -> Unit)?, onDone: () -> Unit) {
    Column(
        Modifier
            .padding(top = 6.dp)
            .fillMaxWidth()
            .capture(panel)
            .clip(RoundedCornerShape(28.dp))
            .background(TEAL)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                StoryText("MY YEAR IN BOOKS", 13, FontWeight.Bold, alpha = 0.8f, spacing = 1.2f)
                StoryText(story.year.toString(), 56, FontWeight.ExtraBold, spacing = -2.6f, lineHeight = 1f)
            }
            story.topBook?.book?.let { StoryCover(it, story.books.indexOf(it), 64.dp, 94.dp, 10, rotation = 4f) }
        }
        val tiles = listOf(
            formatCount(story.finished) to "books finished",
            hoursShort(story.totalSeconds) to "reading and listening",
            formatCount(story.activeDays.size) to "days with a book",
            formatCount(story.highlights.size) to "highlights",
        )
        tiles.chunked(2).forEach { two ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                two.forEach { (value, label) ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.08f))
                            .padding(horizontal = 14.dp, vertical = 12.dp).semantics(mergeDescendants = true) {},
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        StoryText(value, 26, FontWeight.ExtraBold, spacing = -0.6f, maxLines = 1)
                        StoryText(label, 12, color = SUMMARY_MUTED)
                    }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            story.topBook?.let { SummaryRow("Top book", it.book.title) }
            story.topAuthor?.let { SummaryRow("Top author", it.name) }
            story.averageSittingMinutes?.let { SummaryRow("Average sitting", minutesShort(it)) }
        }
        StoryText("Dexxicon Reader", 12, color = SUMMARY_MUTED)
    }
    Spacer(Modifier.weight(1f))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (onShare != null) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(28.dp)).background(Color.White)
                    .clickable(role = Role.Button, onClick = onShare),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.IosShare, contentDescription = null, tint = Color(0xFF0B0C0C), modifier = Modifier.size(21.dp))
                StoryText("Share as a picture", 16, FontWeight.ExtraBold, color = Color(0xFF0B0C0C))
            }
        }
        Box(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(26.dp)).background(Color.White.copy(alpha = 0.1f))
                .clickable(role = Role.Button, onClick = onDone),
            contentAlignment = Alignment.Center,
        ) { StoryText("Done", 15, FontWeight.Bold) }
    }
}

@Composable
private fun SummaryRow(label: String, value: String) {
    Row(Modifier.semantics(mergeDescendants = true) {}) {
        StoryText(label, 15, color = SUMMARY_MUTED)
        StoryText(" · $value", 15, maxLines = 1)
    }
}

// ---- Building blocks -------------------------------------------------------------------------------

/** A book's cover, over a coloured stand-in with its title and author for when there's no image. */
@Composable
private fun StoryCover(
    book: YearBook,
    index: Int,
    width: Dp,
    height: Dp,
    fontSize: Int,
    rotation: Float = 0f,
    shadow: Boolean = true,
) {
    val (bg, ink) = COVER_COLORS[((index % COVER_COLORS.size) + COVER_COLORS.size) % COVER_COLORS.size]
    Box(
        Modifier
            .size(width, height)
            .rotate(rotation)
            .then(if (shadow) Modifier.shadow(10.dp, RoundedCornerShape(6.dp)) else Modifier)
            .clip(RoundedCornerShape(6.dp))
            .background(bg),
    ) {
        Column(Modifier.fillMaxSize().padding(7.dp), verticalArrangement = Arrangement.SpaceBetween) {
            val titleSize = coverTitleSize(book.title, width - 14.dp, fontSize)
            StoryText(book.title, titleSize, FontWeight.ExtraBold, color = ink, lineHeight = 1.05f, maxLines = 4)
            book.authors.firstOrNull()?.let {
                StoryText(it.uppercase(), minOf(maxOf(7, (fontSize * 0.55f).toInt()), titleSize), FontWeight.SemiBold, color = ink, alpha = 0.85f, spacing = 0.3f, maxLines = 2)
            }
        }
        if (book.coverUrl != null) {
            AsyncImage(model = book.coverUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

/**
 * Shrinks a stand-in cover's title so its longest word fits on one line rather than breaking
 * mid-word ("Persuasio / n"). Figtree ExtraBold runs about 0.62 em a letter. The banner's covers are
 * tiny and only for looks, so the floor is low.
 */
private fun coverTitleSize(title: String, room: Dp, fontSize: Int): Int {
    val longest = title.split(' ').maxOfOrNull { it.length } ?: 0
    if (longest == 0) return fontSize
    return minOf(fontSize, (room.value / (longest * 0.62f)).toInt()).coerceAtLeast(4)
}

/** Story text: Figtree like the rest of the app, sized as the mockups are. */
@Composable
private fun StoryText(
    text: String,
    size: Int,
    weight: FontWeight = FontWeight.Normal,
    color: Color = Color.White,
    alpha: Float = 1f,
    spacing: Float = 0f,
    lineHeight: Float? = null,
    modifier: Modifier = Modifier,
    align: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    family: FontFamily? = null,
    heading: Boolean = false,
) {
    Text(
        text,
        modifier = if (heading) modifier.semantics { heading() } else modifier,
        color = color.copy(alpha = color.alpha * alpha),
        fontSize = size.sp,
        fontWeight = weight,
        letterSpacing = spacing.sp,
        textAlign = align,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        style = TextStyle(
            fontFamily = family ?: MaterialTheme.typography.bodyLarge.fontFamily,
            lineHeight = lineHeight?.let { (size * it).sp } ?: TextStyle.Default.lineHeight,
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
        ),
    )
}
