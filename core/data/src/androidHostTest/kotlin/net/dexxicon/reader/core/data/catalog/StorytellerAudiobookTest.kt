package net.dexxicon.reader.core.data.catalog

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.dexxicon.reader.core.data.sync.storytellerAudioProgress
import net.dexxicon.reader.core.model.Chapter
import net.dexxicon.reader.core.model.ReadingStatus
import net.dexxicon.reader.core.serverapi.browse.StorytellerAudioLink
import net.dexxicon.reader.core.serverapi.browse.StorytellerAudioManifest
import net.dexxicon.reader.core.serverapi.browse.StorytellerAudioMetadata
import org.junit.Test

/** issue #529 — a Storyteller audiobook's tracks, chapters and positions, from its listen manifest. */
class StorytellerAudiobookTest {

    private val json = Json { ignoreUnknownKeys = true }

    /** Two tracks (a book cut into chapter files), contents pointing into them by time. */
    private val manifest = json.decodeFromString(
        StorytellerAudioManifest.serializer(),
        """
        {"metadata":{"title":"The Keeper","duration":200.0},
         "readingOrder":[
           {"href":"00000-00001.mp3","type":"audio/mpeg","duration":120.0,"title":"Opening"},
           {"href":"00000-00002.mp3","type":"audio/mpeg","duration":80.0,"title":"Storm"}],
         "toc":[
           {"href":"00000-00001.mp3#t=0","title":"Prologue"},
           {"href":"00000-00001.mp3#t=60.5","title":"One","children":[
             {"href":"00000-00002.mp3#t=10","title":"One, part two"}]}]}
        """,
    )

    private val book = StorytellerAudiobook(manifest)

    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    @Test
    fun tracksEndToEndWithTheContentsAsChapters() {
        assertThat(book.durationSeconds).isEqualTo(200.0)
        assertThat(book.chapters).containsExactly(
            Chapter("Prologue", 0),
            Chapter("One", 60_500),
            Chapter("One, part two", 130_000),
        ).inOrder()
        val info = book.info { "https://st/listen/$it" }
        assertThat(info.durationMs).isEqualTo(200_000)
        assertThat(info.tracks.map { it.url }).containsExactly(
            "https://st/listen/00000-00001.mp3",
            "https://st/listen/00000-00002.mp3",
        ).inOrder()
        assertThat(info.tracks.map { it.startMs }).containsExactly(0L, 120_000L).inOrder()
        assertThat(info.tracks.map { it.durationMs }).containsExactly(120_000L, 80_000L).inOrder()
        assertThat(info.tracks.first().fileExtension).isEqualTo("mp3")
    }

    @Test
    fun withoutContentsSeveralTracksAreTheChaptersAndALoneTrackIsJustTheFile() {
        val bare = StorytellerAudiobook(manifest.copy(toc = emptyList()))
        assertThat(bare.chapters).containsExactly(Chapter("Opening", 0), Chapter("Storm", 120_000)).inOrder()

        val lone = StorytellerAudiobook(
            StorytellerAudioManifest(
                metadata = StorytellerAudioMetadata(duration = 3600.0),
                readingOrder = listOf(StorytellerAudioLink("book.m4b", "audio/mp4")),
            ),
        )
        assertThat(lone.chapters).isEmpty()
        val info = lone.info { it }
        assertThat(info.tracks).isEmpty()
        // A track without a duration of its own: the book's from the metadata.
        assertThat(info.durationMs).isEqualTo(3_600_000)
    }

    @Test
    fun aStoredPositionIsTheTrackPlusTheTimeIntoIt() {
        assertThat(book.positionMsOf(obj("""{"href":"00000-00002.mp3","locations":{"fragments":["t=12.5"]}}""")))
            .isEqualTo(132_500)
        // Older apps' leading slash; a progression through the track when there's no time.
        assertThat(book.positionMsOf(obj("""{"href":"/00000-00002.mp3","locations":{"progression":0.5}}""")))
            .isEqualTo(160_000)
        // Text, not one of these tracks.
        assertThat(book.positionMsOf(obj("""{"href":"OEBPS/ch1.xhtml","locations":{"progression":0.5}}"""))).isNull()
    }

    @Test
    fun theLocatorWrittenIsTheOneStorytellersAppsKeep() {
        val locator = book.locatorAt(130_000)!!
        assertThat(locator["href"]!!.jsonPrimitive.content).isEqualTo("00000-00002.mp3")
        assertThat(locator["type"]!!.jsonPrimitive.content).isEqualTo("audio/mpeg")
        assertThat(locator["title"]!!.jsonPrimitive.content).isEqualTo("One, part two")
        val locations = locator["locations"]!!.jsonObject
        assertThat(locations["fragments"]!!.jsonArray.map { it.jsonPrimitive.content }).containsExactly("t=10.0")
        assertThat(locations["progression"]!!.jsonPrimitive.content.toDouble()).isWithin(1e-9).of(0.125)
        assertThat(locations["totalProgression"]!!.jsonPrimitive.content.toDouble()).isWithin(1e-9).of(0.65)
        // And back again.
        assertThat(book.positionMsOf(locator)).isEqualTo(130_000)
        // Past the end stays on the last track's end.
        assertThat(book.locatorAt(999_000)!!["href"]!!.jsonPrimitive.content).isEqualTo("00000-00002.mp3")
    }

    @Test
    fun syncReadsTheTimeElseTheShareOfTheBookAndRespectsTheStatus() {
        val audio = obj("""{"href":"00000-00001.mp3","locations":{"fragments":["t=50"]}}""")
        val heard = storytellerAudioProgress(ReadingStatus.READING, audio, 1_000L, book)!!
        assertThat(heard.positionMs).isEqualTo(50_000)
        assertThat(heard.percent).isWithin(1e-9).of(0.25)
        assertThat(heard.updatedAtMillis).isEqualTo(1_000L)

        // A place saved while reading the text: its share of the whole book.
        val text = obj("""{"href":"OEBPS/ch3.xhtml","locations":{"totalProgression":0.4}}""")
        assertThat(storytellerAudioProgress(ReadingStatus.READING, text, null, book)!!.positionMs).isEqualTo(80_000)

        assertThat(storytellerAudioProgress(ReadingStatus.UNREAD, audio, null, book)!!.positionMs).isEqualTo(0)
        val read = storytellerAudioProgress(ReadingStatus.READ, audio, null, book)!!
        assertThat(read.percent).isEqualTo(1.0)
        assertThat(read.positionMs).isEqualTo(200_000)
        assertThat(storytellerAudioProgress(ReadingStatus.READING, null, null, book)).isNull()
    }
}
