package net.dexxicon.reader.core.media

import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.ConcatenatingMediaSource2
import androidx.media3.exoplayer.source.MediaSource
import net.dexxicon.reader.core.model.AudioTrack

/**
 * issue #352 — an audiobook of several files travels as one [MediaItem] whose extras list them.
 * [AudiobookMediaSourceFactory] joins them end to end, so the player sees a single timeline:
 * positions, chapters, seeking and saved progress work across the whole book unchanged.
 */
fun Bundle.putTracks(tracks: List<AudioTrack>): Bundle = apply {
    if (tracks.size < 2) return@apply
    putStringArray(KEY_TRACK_URLS, tracks.map { it.url }.toTypedArray())
    putLongArray(KEY_TRACK_DURATIONS_MS, tracks.map { it.durationMs }.toLongArray())
}

/** The inverse of [putTracks]; empty for a single-file book. */
fun Bundle?.getTracks(): List<AudioTrack> {
    if (this == null) return emptyList()
    val urls = getStringArray(KEY_TRACK_URLS) ?: return emptyList()
    val durations = getLongArray(KEY_TRACK_DURATIONS_MS) ?: return emptyList()
    if (urls.size != durations.size) return emptyList()
    var start = 0L
    return urls.indices.map { i ->
        AudioTrack(url = urls[i], startMs = start, durationMs = durations[i]).also { start += durations[i] }
    }
}

/** issue #614 — each file's type for a Cast receiver, alongside [putTracks]. */
internal fun Bundle.putTrackTypes(types: List<String>): Bundle = apply {
    if (types.size < 2) return@apply
    putStringArray(KEY_TRACK_TYPES, types.toTypedArray())
}

/** The inverse of [putTrackTypes]; empty where none were put. */
internal fun Bundle?.getTrackTypes(): List<String> = this?.getStringArray(KEY_TRACK_TYPES)?.toList().orEmpty()

/**
 * issue #614 — a copy without the files' addresses or types. While casting they are the relay's,
 * which aren't to be shown to whoever else reads the session's item.
 */
internal fun Bundle.withoutTracks(): Bundle = Bundle(this).apply {
    remove(KEY_TRACK_URLS)
    remove(KEY_TRACK_DURATIONS_MS)
    remove(KEY_TRACK_TYPES)
}

/** Builds [base]'s source for an ordinary item, and the joined files for a multi-file book. */
@OptIn(UnstableApi::class)
internal class AudiobookMediaSourceFactory(
    private val base: MediaSource.Factory,
) : MediaSource.Factory by base {

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val tracks = mediaItem.mediaMetadata.extras.getTracks()
        if (tracks.isEmpty()) return base.createMediaSource(mediaItem)
        val joined = ConcatenatingMediaSource2.Builder()
            .setMediaSourceFactory(base)
            .setMediaItem(mediaItem)
        // The server's durations place each file before it has been opened, so resuming deep
        // into the book goes straight to the right one.
        tracks.forEach { joined.add(MediaItem.fromUri(it.url), it.durationMs) }
        return joined.build()
    }
}

private const val KEY_TRACK_URLS = "dexxicon.track_urls"
private const val KEY_TRACK_DURATIONS_MS = "dexxicon.track_durations_ms"
private const val KEY_TRACK_TYPES = "dexxicon.track_types"
