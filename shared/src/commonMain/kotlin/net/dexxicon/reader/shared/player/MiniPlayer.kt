package net.dexxicon.reader.shared.player

import net.dexxicon.reader.core.designsystem.theme.einkBorder
import net.dexxicon.reader.core.designsystem.theme.einkShadow
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import net.dexxicon.reader.core.designsystem.theme.CoverTint
import net.dexxicon.reader.core.designsystem.theme.rememberCoverTint

/** issue #472 — from this width the mini player is a little taller, as on the foldable. */
private val WIDE = 600.dp

/**
 * Phase 4 Stage I (issue #146) — ported from native's `app/ui/MiniPlayer.kt`, backed by
 * [NowPlaying] instead of the Android-only `PlayerUiState` so it renders identically on both
 * platforms. Always floating, at every width.
 *
 * issue #472 — drawn on the playing book's cover field, the same dark colour as Home's hero and
 * the player, with white type, a white round pause button like the hero's Resume, and the
 * progress along its bottom edge. issue #481 — 60dp tall on a phone and 66dp wide, about 12%
 * thinner than first drawn; the pause and close buttons keep a 48dp tap area.
 */
@Composable
fun MiniPlayer(
    playback: NowPlaying,
    onOpen: () -> Unit,
    onPlayPause: () -> Unit,
    onDismiss: () -> Unit,
) {
    val fraction = playback.durationMs.takeIf { it > 0 }
        ?.let { (playback.positionMs.toFloat() / it).coerceIn(0f, 1f) }
    val field = (rememberCoverTint(playback.coverUrl) ?: CoverTint(0f, 0f)).field
    val subtitle = miniPlayerSubtitle(playback.currentChapterTitle, playback.positionMs, playback.durationMs)

    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        val wide = maxWidth >= WIDE
        val height = if (wide) 66.dp else 60.dp
        val cover = if (wide) 46.dp else 40.dp
        val pause = if (wide) 46.dp else 42.dp
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = field,
            contentColor = Color.White,
            shadowElevation = einkShadow(10.dp),
            border = einkBorder(),
            modifier = Modifier.fillMaxWidth().height(height),
        ) {
            Box {
                Row(
                    Modifier.fillMaxHeight().padding(start = 10.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier.weight(1f).fillMaxHeight().clickable(onClick = onOpen),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(Modifier.size(cover).clip(RoundedCornerShape(8.dp))) {
                            playback.coverUrl?.let {
                                AsyncImage(model = it, contentDescription = null, modifier = Modifier.size(cover))
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                playback.title,
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            subtitle?.let {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                    ),
                                    color = Color.White.copy(alpha = 0.8f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    // A white disc like the hero's Resume, inside a 48dp tap area.
                    Box(
                        Modifier.padding(start = 8.dp).size(48.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = onPlayPause),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(pause).background(Color.White, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                if (playback.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (playback.isPlaying) "Pause" else "Play",
                                tint = field,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    Box(
                        Modifier.size(48.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "Close player",
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                if (fraction != null) {
                    Box(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 22.dp)
                            .height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.Black.copy(alpha = 0.35f)),
                    ) {
                        Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Color.White))
                    }
                }
            }
        }
    }
}

/**
 * issue #472 — the line under the title: the chapter and the time left in the book, either
 * alone when there's only one ("Chapter 12 · 4h 51m left"). Null when there's neither.
 */
internal fun miniPlayerSubtitle(chapter: String?, positionMs: Long, durationMs: Long): String? {
    val left = timeLeft(positionMs, durationMs)
    return listOfNotNull(chapter?.takeIf { it.isNotBlank() }, left).joinToString(" · ").ifEmpty { null }
}

/** "4h 51m left" / "12m left", the way Book Detail writes it; null with no duration or none left. */
internal fun timeLeft(positionMs: Long, durationMs: Long): String? {
    if (durationMs <= 0) return null
    val remainingMin = ((durationMs - positionMs.coerceIn(0, durationMs)) / 60_000).toInt()
    if (remainingMin <= 0) return null
    return if (remainingMin >= 60) "${remainingMin / 60}h ${remainingMin % 60}m left" else "${remainingMin}m left"
}
