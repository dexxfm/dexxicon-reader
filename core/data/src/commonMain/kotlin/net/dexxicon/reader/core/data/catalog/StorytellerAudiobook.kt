package net.dexxicon.reader.core.data.catalog

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import net.dexxicon.reader.core.model.AudioTrack
import net.dexxicon.reader.core.model.AudiobookInfo
import net.dexxicon.reader.core.model.Chapter
import net.dexxicon.reader.core.serverapi.browse.StorytellerAudioLink
import net.dexxicon.reader.core.serverapi.browse.StorytellerAudioManifest
import kotlin.math.roundToLong

/**
 * issue #529 — a Storyteller audiobook as its `listen/manifest.json` lays it out: tracks end to
 * end, chapters as `track#t=seconds`. Turns that into the app's [AudiobookInfo] (one timeline in
 * milliseconds across every track), and positions into and out of the Readium locator
 * Storyteller's own apps store for an audiobook:
 * `{href: track, locations: {fragments: ["t=<seconds into it>"], progression, totalProgression}}`.
 */
internal class StorytellerAudiobook(manifest: StorytellerAudioManifest) {

    val tracks: List<StorytellerAudioLink> = manifest.readingOrder.filter { it.href.isNotBlank() }

    /** Seconds before each track. */
    private val starts: List<Double> = buildList {
        var total = 0.0
        for (track in tracks) {
            add(total)
            total += track.seconds
        }
    }

    val durationSeconds: Double = tracks.sumOf { it.seconds }.takeIf { it > 0 }
        ?: manifest.metadata.duration ?: 0.0

    val chapters: List<Chapter> = flatten(manifest.toc).mapNotNull { link ->
        val index = trackIndexOf(link.href.substringBefore('#')) ?: return@mapNotNull null
        val at = link.href.substringAfter("#t=", "").toDoubleOrNull() ?: 0.0
        Chapter(link.title?.takeIf { it.isNotBlank() } ?: "Chapter", ((starts[index] + at) * 1000).roundToLong())
    }.sortedBy { it.startMs }.ifEmpty {
        // No contents: several tracks are the chapters (a cut-up m4b names each one).
        if (tracks.size < 2) emptyList() else tracks.mapIndexed { i, track ->
            Chapter(track.title?.takeIf { it.isNotBlank() } ?: "Part ${i + 1}", (starts[i] * 1000).roundToLong())
        }
    }

    val isEmpty: Boolean get() = tracks.isEmpty()

    /** The app's audiobook: a lone track is just the book's file; several are played in turn. */
    fun info(trackUrl: (String) -> String): AudiobookInfo = AudiobookInfo(
        durationMs = (durationSeconds * 1000).roundToLong(),
        chapters = chapters,
        tracks = if (tracks.size < 2) emptyList() else tracks.mapIndexed { i, track ->
            AudioTrack(
                url = trackUrl(track.href),
                startMs = (starts[i] * 1000).roundToLong(),
                durationMs = (track.seconds * 1000).roundToLong(),
                fileExtension = extensionOf(track.href),
            )
        },
    )

    /** Where [locator] (Storyteller's) is on the whole book's timeline; null when it isn't one of these tracks. */
    fun positionMsOf(locator: JsonObject): Long? {
        val href = (locator["href"] as? JsonPrimitive)?.contentOrNull?.trimStart('/') ?: return null
        val index = trackIndexOf(href) ?: return null
        val locations = locator["locations"] as? JsonObject
        val seconds = (locations?.get("fragments") as? JsonArray)
            ?.firstNotNullOfOrNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { f -> f.startsWith("t=") } }
            ?.removePrefix("t=")?.toDoubleOrNull()
            ?: (locations?.get("progression") as? JsonPrimitive)?.doubleOrNull?.let { it * tracks[index].seconds }
            ?: return null
        val into = seconds.coerceIn(0.0, tracks[index].seconds.takeIf { it > 0 } ?: seconds)
        return ((starts[index] + into) * 1000).roundToLong()
    }

    /** The locator Storyteller's apps would store at [positionMs] into the book. */
    fun locatorAt(positionMs: Long): JsonObject? {
        if (tracks.isEmpty()) return null
        val seconds = (positionMs / 1000.0).coerceIn(0.0, durationSeconds)
        val index = starts.indexOfLast { it <= seconds }.coerceAtLeast(0)
        val track = tracks[index]
        val into = seconds - starts[index]
        val chapter = chapters.lastOrNull { it.startMs <= positionMs }?.title
        return JsonObject(
            buildMap {
                put("href", JsonPrimitive(track.href))
                put("type", JsonPrimitive(track.type ?: AUDIO))
                (chapter ?: track.title)?.let { put("title", JsonPrimitive(it)) }
                put(
                    "locations",
                    JsonObject(
                        mapOf(
                            "fragments" to JsonArray(listOf(JsonPrimitive("t=${round3(into)}"))),
                            "progression" to JsonPrimitive(if (track.seconds > 0) (into / track.seconds).coerceIn(0.0, 1.0) else 0.0),
                            "totalProgression" to JsonPrimitive(if (durationSeconds > 0) (seconds / durationSeconds).coerceIn(0.0, 1.0) else 0.0),
                        ),
                    ),
                )
            },
        )
    }

    private fun trackIndexOf(href: String): Int? {
        val target = href.trimStart('/')
        return tracks.indexOfFirst { it.href.trimStart('/') == target }.takeIf { it >= 0 }
    }

    private companion object {
        const val AUDIO = "audio/mpeg"

        val StorytellerAudioLink.seconds: Double get() = duration?.takeIf { it > 0 } ?: 0.0

        fun flatten(links: List<StorytellerAudioLink>): List<StorytellerAudioLink> =
            links.flatMap { listOf(it) + flatten(it.children) }

        fun extensionOf(href: String): String? =
            href.substringAfterLast('/').substringAfterLast('.', "").lowercase().takeIf { it.isNotEmpty() }

        fun round3(value: Double): Double = (value * 1000).roundToLong() / 1000.0
    }
}
