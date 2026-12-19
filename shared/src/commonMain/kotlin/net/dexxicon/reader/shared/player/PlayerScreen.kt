package net.dexxicon.reader.shared.player

import net.dexxicon.reader.core.designsystem.theme.einkSheetScrim
import net.dexxicon.reader.core.designsystem.theme.EinkAwareSheetHandle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberUpdatedState
import net.dexxicon.reader.core.data.listeningProgress
import net.dexxicon.reader.shared.reader.PeekQuestion
import net.dexxicon.reader.shared.reader.PeekRules
import net.dexxicon.reader.shared.reader.PeekSwitch
import net.dexxicon.reader.shared.reader.ReaderPeek
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Forward5
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Replay30
import androidx.compose.material.icons.filled.Replay5
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlin.math.abs
import net.dexxicon.reader.core.datastore.PLAYBACK_SPEEDS
import net.dexxicon.reader.core.designsystem.component.BackPill
import net.dexxicon.reader.core.designsystem.component.PillTopBarHeight
import net.dexxicon.reader.core.designsystem.component.ToolPill
import net.dexxicon.reader.core.designsystem.component.PillButton
import net.dexxicon.reader.core.designsystem.theme.CoverTheme
import net.dexxicon.reader.core.designsystem.theme.CoverTint
import net.dexxicon.reader.core.designsystem.theme.Pill
import net.dexxicon.reader.core.designsystem.theme.rememberCoverTint
import net.dexxicon.reader.core.model.PlaybackSpan
import net.dexxicon.reader.core.model.PlayerSlider
import net.dexxicon.reader.core.model.ResumeConflict
import net.dexxicon.reader.shared.SideColumnButton
import net.dexxicon.reader.shared.SideColumnControls
import net.dexxicon.reader.shared.SideColumnGap
import net.dexxicon.reader.shared.sideControls

private val SLEEP_OPTIONS = listOf(
    "Off" to null,
    "15 minutes" to 15L * 60_000,
    "30 minutes" to 30L * 60_000,
    "45 minutes" to 45L * 60_000,
    "1 hour" to 60L * 60_000,
)

/**
 * Phase 1 of the shared-reader-chrome redesign (issue #183) — ported from Android's
 * `feature/player/PlayerScreen.kt`. The pieces that only make sense on Android (Google Cast and
 * the audio-output picker; see `AudiobookPlaybackController`'s own doc comment on
 * route-following) come in through `topBarActions` (issue #423). Left out is the "audio
 * options" sheet (skip-silence/skip-interval/rewind tuning), which iOS's playback engine
 * doesn't yet support changing per-book — a real, deliberate gap for now, not an oversight.
 *
 * Takes [state]/[actions] directly rather than reading a ViewModel — the caller (each
 * platform's own thin wrapper) is responsible for sourcing both from
 * [net.dexxicon.reader.shared.di.AppContainer]'s `playerState`/`playerActions`, exactly like
 * [MiniPlayer] already does for its own narrower slice.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    state: PlayerUiSnapshot?,
    actions: PlayerActions,
    onBack: () -> Unit,
    /** Set only while resolving the book/starting playback fails (e.g. no audio acquisition,
     * a network error) — matches Android's old `PlayerViewModel.screen.error`. `null` (the
     * common case, [state] simply not being loaded *yet*) shows the loading spinner instead. */
    error: String? = null,
    /** issue #216 — non-null when the current/about-to-resume position and the server's
     *  disagree meaningfully; playback is held (not autoplaying) until [onResumeConflict]
     *  resolves it. */
    resumeConflict: ResumeConflict? = null,
    onResumeConflict: (useServerPosition: Boolean) -> Unit = {},
    /** issue #423 — a platform's own top-bar controls (Android: Cast and audio output; iOS: AirPlay). */
    topBarActions: @Composable RowScope.() -> Unit = {},
    /** issue #469 — the same controls as round side-column buttons, on the iPhone Duo (#343). */
    sideColumnActions: @Composable () -> Unit = {},
    /** issue #617 — "Read the book from Chapter 7", under the transport, for a paired audiobook. */
    bookAction: @Composable () -> Unit = {},
    /** issue #821 — what the slider moves through: the same setting as Settings › Audiobooks › "Player slider". */
    slider: PlayerSlider = PlayerSlider.BOOK,
    /** issue #821 — the swap chip under the slider: changes [slider] to the other one, and the setting with it. */
    onSwapSlider: () -> Unit = {},
    /** issue #822 — Peek for the book playing: the switch under the top bar and the Track question. */
    peek: ReaderPeek? = null,
) {
    // issue #394 — playback ends as the screen closes on a finished book: keep showing the book
    // on the way out rather than a loading spinner.
    val lastShown = remember { arrayOfNulls<PlayerUiSnapshot>(1) }
    if (state != null) lastShown[0] = state
    @Suppress("NAME_SHADOWING")
    val state = state ?: lastShown[0]
    // issue #395 — the player, its sheets included, takes the cover's colour.
    CoverTheme(state?.coverUrl) {
        PlayerBody(
            state, actions, onBack, error, resumeConflict, onResumeConflict, topBarActions, sideColumnActions, bookAction,
            slider, onSwapSlider, peek,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerBody(
    state: PlayerUiSnapshot?,
    actions: PlayerActions,
    onBack: () -> Unit,
    error: String?,
    resumeConflict: ResumeConflict?,
    onResumeConflict: (useServerPosition: Boolean) -> Unit,
    topBarActions: @Composable RowScope.() -> Unit,
    sideColumnActions: @Composable () -> Unit,
    bookAction: @Composable () -> Unit,
    slider: PlayerSlider,
    onSwapSlider: () -> Unit,
    peek: ReaderPeek?,
) {
    var showChapters by remember { mutableStateOf(false) }
    var showSpeed by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    // Issue #343 — on the iPhone Duo, everything but the transport moves into the side column.
    // Issue #355 — held upright, the Duo puts them in the status band across the top instead.
    val sideColumn = sideControls()

    Box(Modifier.fillMaxSize()) {
    Scaffold(
        topBar = {
            if (sideColumn == null) TopAppBar(
                // issue #496 — as tall as the pills' tap rows, so they sit close under the status bar.
                expandedHeight = PillTopBarHeight,
                // No title here — it's already on the cover art and repeated again in
                // TrackInfo below it, so a third copy in the app bar is just noise (#116).
                title = {},
                navigationIcon = { BackPill(onBack) },
                actions = {
                    // issue #488 — Cast and audio output (Android) and Chapters, in one pill.
                    if (state != null) ToolPill {
                        topBarActions()
                        if (state.chapters.isNotEmpty()) {
                            IconButton(onClick = { showChapters = true }) {
                                Icon(Icons.AutoMirrored.Filled.ListAlt, contentDescription = "Chapters")
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (error != null) {
            Box(Modifier.fillMaxSize().padding(padding), Alignment.Center) {
                Text(error, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            }
        } else if (state == null) {
            Box(Modifier.fillMaxSize().padding(padding), Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            NowPlayingContent(
                modifier = Modifier.padding(padding),
                state = state,
                onPlayPause = actions.playPause,
                onSkipForward = actions.skipForward,
                onSkipBack = actions.skipBack,
                onNextChapter = actions.nextChapter,
                onPrevChapter = actions.previousChapter,
                onSeek = actions.seekTo,
                onSpeed = { showSpeed = true },
                onSleep = { showSleep = true },
                showSecondaryControls = sideColumn == null,
                bookAction = bookAction,
                slider = slider,
                onSwapSlider = onSwapSlider,
            )
        }
    }
    if (sideColumn != null) {
        SideColumnControls(sideColumn) {
            SideColumnButton("chevron.left", Icons.AutoMirrored.Filled.ArrowBack, "Back", onBack)
            if (state != null) {
                SideColumnGap()
                sideColumnActions()
                if (state.chapters.isNotEmpty()) {
                    SideColumnButton("list.bullet", Icons.AutoMirrored.Filled.ListAlt, "Chapters", { showChapters = true })
                }
                val customSpeed = abs(state.speed - 1f) >= 0.01f
                SideColumnButton(
                    symbol = "gauge.with.dots.needle.67percent",
                    fallback = Icons.Filled.Speed,
                    contentDescription = "Playback speed, ${state.speed}×",
                    onClick = { showSpeed = true },
                    active = customSpeed,
                )
                val sleepOn = state.sleepTimerEndsAtEpochMs != null || state.sleepAtChapterEnd
                SideColumnButton(
                    symbol = if (sleepOn) "moon.zzz.fill" else "moon.zzz",
                    fallback = Icons.Filled.Bedtime,
                    contentDescription = if (sleepOn) "Sleep timer, on" else "Sleep timer",
                    onClick = { showSleep = true },
                    active = sleepOn,
                )
            }
        }
    }
    // issue #822 — while the book is on Peek: Peeking / Track, under the top bar.
    val peeking = peek?.peeking?.collectAsState()?.value == true
    if (peek != null && peeking && state != null) {
        val now by rememberUpdatedState(state)
        PeekSwitch(
            peek,
            Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                .padding(top = PillTopBarHeight + 8.dp),
            here = { listeningProgress(now.serverId, now.bookId, now.positionMs, now.durationMs, null, null, null, null) },
            chapterAt = { place -> place.ms?.let { ms -> now.chapters.lastOrNull { it.startMs <= ms }?.title } },
        )
    }
    }
    // issue #822 — Go back to the saved time.
    peek?.let { p ->
        PeekQuestion(p) { saved -> PeekRules.placeOf(saved, audiobook = true)?.ms?.let(actions.seekTo) }
    }

    if (showChapters && state != null) {
        ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = { showChapters = false }) {
            LazyColumn(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                itemsIndexed(state.chapters) { index, chapter ->
                    val current = index == state.currentChapterIndex
                    TextButton(
                        onClick = { actions.seekToChapter(index); showChapters = false },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "${index + 1}.  ${chapter.title}",
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Start,
                            color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    if (showSpeed && state != null) {
        ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = { showSpeed = false }) {
            Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                Text("Playback speed", Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium)
                PLAYBACK_SPEEDS.forEach { speed ->
                    TextButton(
                        onClick = { actions.setSpeed(speed); showSpeed = false },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "${speed}×",
                            Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Start,
                            color = if (abs(speed - state.speed) < 0.01f) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                }
            }
        }
    }

    if (showSleep && state != null) {
        ModalBottomSheet(scrimColor = einkSheetScrim(), dragHandle = EinkAwareSheetHandle, onDismissRequest = { showSleep = false }) {
            Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                Text("Sleep timer", Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium)
                SLEEP_OPTIONS.forEach { (label, ms) ->
                    TextButton(
                        onClick = { actions.setSleepTimer(ms); showSleep = false },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(label, Modifier.fillMaxWidth(), textAlign = TextAlign.Start)
                    }
                }
                TextButton(
                    onClick = { actions.setSleepTimerEndOfChapter(); showSleep = false },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "End of current chapter",
                        Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Start,
                        color = if (state.sleepAtChapterEnd) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                }
            }
        }
    }

    // issue #216 — a blocking choice, not a dismissible banner: silently picking a side here
    // is exactly the bug (a stale cached position kept winning and got pushed right back to
    // the server), so this holds playback until the user actually decides.
    if (resumeConflict != null) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Resume from where you left off?") },
            text = {
                Text(
                    "The server has this at ${clockTime(resumeConflict.serverPositionMs)}, " +
                        "but this device is at ${clockTime(resumeConflict.localPositionMs)}.",
                )
            },
            confirmButton = {
                TextButton(onClick = { onResumeConflict(true) }) {
                    Text("Resume at ${clockTime(resumeConflict.serverPositionMs)}")
                }
            },
            dismissButton = {
                TextButton(onClick = { onResumeConflict(false) }) {
                    Text("Keep ${clockTime(resumeConflict.localPositionMs)}")
                }
            },
        )
    }
}

@Composable
private fun NowPlayingContent(
    modifier: Modifier,
    state: PlayerUiSnapshot,
    onPlayPause: () -> Unit,
    onSkipForward: () -> Unit,
    onSkipBack: () -> Unit,
    onNextChapter: () -> Unit,
    onPrevChapter: () -> Unit,
    onSeek: (Long) -> Unit,
    onSpeed: () -> Unit,
    onSleep: () -> Unit,
    /** False where speed and the sleep timer sit in the side column instead (issue #343). */
    showSecondaryControls: Boolean = true,
    bookAction: @Composable () -> Unit = {},
    slider: PlayerSlider = PlayerSlider.BOOK,
    onSwapSlider: () -> Unit = {},
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        // Cover on the left, controls on the right — only for a genuinely wide area
        // (tablet / phone landscape). A near-square area (an unfolded foldable) stays
        // stacked, otherwise the controls get crushed into a strip beside the cover.
        val sideBySide = maxWidth >= 720.dp && maxWidth > maxHeight * 1.4f
        // Inner content is at least the viewport minus its 24dp padding, so it stays
        // centered by SpaceEvenly when it fits and only scrolls when it genuinely can't.
        val minContentHeight = (maxHeight - 48.dp).coerceAtLeast(0.dp)

        val controls: @Composable ColumnScope.(centered: Boolean) -> Unit = { centered ->
            TrackInfo(state, centered = centered)
            // issue #190 — a playback-time failure (bad stream, network, unsupported format)
            // used to be entirely silent: this book's own cover/title/transport controls all
            // render regardless (see PlayerUiSnapshot.playbackError's own doc comment for why),
            // so the error shows alongside them rather than replacing the whole screen the way
            // PlayerScreen's own top-level `error` param does for a load failure.
            state.playbackError?.let { message ->
                Text(
                    message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = if (centered) TextAlign.Center else TextAlign.Start,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            Scrubber(state, slider, onSeek, onSwapSlider)
            TransportControls(state, onPlayPause, onSkipForward, onSkipBack, onNextChapter, onPrevChapter)
            bookAction()
            if (showSecondaryControls) SecondaryControls(state, onSpeed, onSleep)
        }

        if (sideBySide) {
            Row(
                Modifier.fillMaxSize().padding(24.dp),
                horizontalArrangement = Arrangement.spacedBy(32.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    // issue #238: matchHeightConstraintsFirst = true derived the cover's width
                    // from the full available height — on an iPad in landscape that height is
                    // often taller than this half-width column, so the square cover overflowed
                    // past its column and into the controls next to it. Deriving from width
                    // (the dimension this Box actually bounds via weight(1f)) instead keeps the
                    // cover within its column always; it just doesn't fill 100% of the height
                    // on a very tall/narrow column, which is a minor, correct tradeoff.
                    CoverArt(
                        coverUrl = state.coverUrl,
                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(32.dp)),
                        inset = 32.dp,
                    )
                }
                // Scrolls only if a short landscape area can't fit the controls.
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                    Column(
                        Modifier.fillMaxWidth().heightIn(min = minContentHeight).widthIn(max = 520.dp),
                        verticalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        controls(false)
                    }
                }
            }
        } else {
            // issue #395 — the artwork fills the top of the screen and fades into the controls.
            // issue #698 — it gives up height when the controls need more than is left below it,
            // so everything shows without scrolling; only a very short area still scrolls.
            val maxArt = minOf(maxWidth, maxHeight * MAX_ART_SHARE)
            val minArt = minOf(maxArt, maxHeight * MIN_ART_SHARE)
            CoverAboveControls(
                height = maxHeight,
                minArt = minArt,
                maxArt = maxArt,
                cover = {
                    CoverArt(
                        coverUrl = state.coverUrl,
                        modifier = Modifier.fillMaxSize(),
                        inset = 20.dp,
                        fade = true,
                    )
                },
                controls = {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = SpaceEvenlyAtLeast(8.dp),
                    ) {
                        controls(true)
                    }
                },
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            )
        }
    }
}

private const val MAX_ART_SHARE = 0.44f
private const val MIN_ART_SHARE = 0.2f

/** issue #698 — [cover] over [controls], in [height]: the cover has what [playerArtHeight] leaves it. */
@Composable
internal fun CoverAboveControls(
    height: Dp,
    minArt: Dp,
    maxArt: Dp,
    cover: @Composable () -> Unit,
    controls: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(
        contents = listOf({ Box { cover() } }, { Box(propagateMinConstraints = true) { controls() } }),
        modifier = modifier,
    ) { (art, below), constraints ->
        val width = constraints.maxWidth
        val viewport = height.roundToPx()
        val controlsPlaceable = below.single().measure(
            Constraints(minWidth = width, maxWidth = width, minHeight = (viewport - maxArt.roundToPx()).coerceAtLeast(0)),
        )
        val artHeight = playerArtHeight(viewport, controlsPlaceable.height, minArt.roundToPx(), maxArt.roundToPx())
        val artPlaceable = art.single().measure(Constraints.fixed(width, artHeight))
        layout(width, artHeight + controlsPlaceable.height) {
            artPlaceable.place(0, 0)
            controlsPlaceable.place(0, artHeight)
        }
    }
}

/** issue #698 — the cover's height in a [viewport] where the controls below it take [controls]. */
internal fun playerArtHeight(viewport: Int, controls: Int, minArt: Int, maxArt: Int): Int =
    (viewport - controls).coerceIn(minArt, maxArt)

/** [Arrangement.SpaceEvenly], with at least [spacing] between items when there's no space to share. */
private class SpaceEvenlyAtLeast(override val spacing: Dp) : Arrangement.Vertical {
    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) =
        with(Arrangement.SpaceEvenly) { arrange(totalSize, sizes, outPositions) }
}

/** The whole cover, never cropped, standing on a field of its own colour. */
@Composable
private fun CoverArt(coverUrl: String?, modifier: Modifier, inset: Dp, fade: Boolean = false) {
    val field = (rememberCoverTint(coverUrl) ?: CoverTint(0f, 0f)).field
    val ground = MaterialTheme.colorScheme.background
    Box(
        modifier
            .background(field)
            .background(
                Brush.verticalGradient(0.7f to Color.Transparent, 1f to if (fade) ground else Color.Transparent),
            ),
        contentAlignment = Alignment.Center,
    ) {
        coverUrl?.let {
            AsyncImage(
                model = it,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(inset),
            )
        }
    }
}

@Composable
private fun TrackInfo(state: PlayerUiSnapshot, centered: Boolean) {
    Column(
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Text(
            state.title,
            style = MaterialTheme.typography.headlineMedium,
            textAlign = if (centered) TextAlign.Center else TextAlign.Start,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (!state.author.isNullOrBlank()) {
            Text(
                state.author,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!state.narrator.isNullOrBlank()) {
            Text(
                "Narrated by ${state.narrator}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        state.currentChapterTitle?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 8.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The one slider. issue #821 — it moves through the whole book or the chapter playing
 * ([slider]); a thin bar above it shows the other one, and the chip in the time row under it
 * swaps them. A book without chapters has neither the thin bar nor the chip.
 */
@Composable
private fun Scrubber(state: PlayerUiSnapshot, slider: PlayerSlider, onSeek: (Long) -> Unit, onSwapSlider: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        var scrubbing by remember { mutableStateOf<Float?>(null) }
        // The stretch a drag started in: playing on into the next chapter mid-drag doesn't move it.
        var dragSpan by remember { mutableStateOf<PlaybackSpan?>(null) }
        val starts = remember(state.chapters) { state.chapters.map { it.startMs } }
        val view = sliderView(slider, starts, state.durationMs, state.positionMs)
        val span = dragSpan ?: view.span
        val duration = span.durationMs.coerceAtLeast(1L)
        // issue #205 — durationMs is still 0 before playback metadata has loaded (or stays 0
        // forever on a connection error). Slider clamps `value` into `valueRange`, so a real,
        // possibly large resumed positionMs against that 1ms placeholder range rendered as a
        // full bar instead of empty. Position is meaningless as a fraction of an unknown total,
        // so show 0 until a real duration arrives.
        val durationKnown = state.durationMs > 0L
        val position = if (durationKnown) (scrubbing ?: span.positionOf(state.positionMs).toFloat()) else 0f
        view.bar?.let { ThinProgressBar(it) }
        Slider(
            value = position,
            onValueChange = {
                if (dragSpan == null) dragSpan = span
                scrubbing = it
            },
            onValueChangeFinished = {
                scrubbing?.let {
                    // A chapter's slider stays inside the chapter; the book's goes to the very end.
                    onSeek(if (view.slider == PlayerSlider.CHAPTER) span.bookPositionOf(it.toLong()) else it.toLong())
                }
                scrubbing = null
                dragSpan = null
            },
            valueRange = 0f..duration.toFloat(),
            enabled = durationKnown,
            modifier = Modifier.semantics {
                contentDescription = if (view.slider == PlayerSlider.CHAPTER) "Position in ${view.chip}" else "Playback position"
                stateDescription = "${clockTime(position.toLong())} of ${clockTime(duration)}"
            },
        )
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                clockTime(position.toLong()),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.CenterStart),
            )
            if (view.chip != null && view.chipAction != null) SliderSwapChip(view.chip, view.chipAction, onSwapSlider)
            Text(
                clockTime(duration),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

/** issue #821 — the read-only bar above the slider, labelled at both ends: what the slider isn't moving through. */
@Composable
private fun ThinProgressBar(bar: ThinBar) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp)
            .padding(bottom = 4.dp)
            .clearAndSetSemantics { contentDescription = "${bar.start}, ${bar.end}" },
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text(bar.start, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(bar.end, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LinearProgressIndicator(
            progress = { bar.progress.coerceIn(0f, 1f) },
            drawStopIndicator = {},
            gapSize = 0.dp,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(4.dp).clip(Pill),
        )
    }
}

/** issue #821 — the tonal swap chip in the time row: names what the slider moves through; a tap swaps it. */
@Composable
private fun SliderSwapChip(label: String, action: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = Pill,
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.semantics(mergeDescendants = true) {
            contentDescription = action
            onClick(label = action) { onClick(); true }
        },
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Filled.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

@Composable
private fun TransportControls(
    state: PlayerUiSnapshot,
    onPlayPause: () -> Unit,
    onSkipForward: () -> Unit,
    onSkipBack: () -> Unit,
    onNextChapter: () -> Unit,
    onPrevChapter: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onPrevChapter) {
            Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous chapter")
        }
        FilledTonalIconButton(onClick = onSkipBack, modifier = Modifier.size(56.dp), shape = Pill) {
            SkipIcon(state.skipBackSeconds, forward = false)
        }
        FilledIconButton(onClick = onPlayPause, modifier = Modifier.size(88.dp), shape = Pill) {
            Icon(
                if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = if (state.isPlaying) "Pause" else "Play",
                modifier = Modifier.size(40.dp),
            )
        }
        FilledTonalIconButton(onClick = onSkipForward, modifier = Modifier.size(56.dp), shape = Pill) {
            SkipIcon(state.skipForwardSeconds, forward = true)
        }
        IconButton(onClick = onNextChapter) {
            Icon(Icons.Filled.SkipNext, contentDescription = "Next chapter")
        }
    }
}

/** The rewind icon for a skip of [seconds]: numbered where there is one. */
private fun backSkipIcon(seconds: Int): ImageVector? = when (seconds) {
    5 -> Icons.Filled.Replay5
    10 -> Icons.Filled.Replay10
    30 -> Icons.Filled.Replay30
    else -> null
}

/**
 * issue #658 — a skip button's icon, always showing its step: the numbered icon where there is
 * one (5, 10 and 30), else the plain arrow with the number drawn inside it (15 s, the default
 * rewind and the fast-forward while casting, and any other step from the settings).
 */
@Composable
private fun SkipIcon(seconds: Int, forward: Boolean) {
    val label = if (forward) "Forward $seconds seconds" else "Back $seconds seconds"
    val numbered = if (forward) forwardSkipIcon(seconds) else backSkipIcon(seconds)
    if (numbered != null) {
        Icon(numbered, contentDescription = label)
        return
    }
    Box(contentAlignment = Alignment.Center) {
        Icon(
            Icons.Filled.Replay,
            contentDescription = label,
            // There's no plain "skip forward" arrow, so the rewind one is mirrored.
            modifier = if (forward) Modifier.graphicsLayer(scaleX = -1f) else Modifier,
        )
        Text(
            "$seconds",
            fontSize = 7.sp,
            fontWeight = FontWeight.Bold,
            // The icon already says it; the number is only drawn.
            modifier = Modifier.padding(top = 3.dp).clearAndSetSemantics {},
        )
    }
}

/** The fast-forward icon numbered [seconds], or null if there isn't one. */
private fun forwardSkipIcon(seconds: Int): ImageVector? = when (seconds) {
    5 -> Icons.Filled.Forward5
    10 -> Icons.Filled.Forward10
    30 -> Icons.Filled.Forward30
    else -> null
}

@Composable
private fun SecondaryControls(state: PlayerUiSnapshot, onSpeed: () -> Unit, onSleep: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        Alignment.CenterVertically,
    ) {
        PillButton(icon = Icons.Filled.Speed, label = "${state.speed}×", onClick = onSpeed)
        val sleepOn = state.sleepTimerEndsAtEpochMs != null || state.sleepAtChapterEnd
        PillButton(
            icon = Icons.Filled.Bedtime,
            label = if (sleepOn) "Sleep on" else "Sleep timer",
            onClick = onSleep,
        )
    }
}
