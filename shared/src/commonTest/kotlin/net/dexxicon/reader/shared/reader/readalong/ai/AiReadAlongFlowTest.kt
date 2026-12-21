package net.dexxicon.reader.shared.reader.readalong.ai

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.dexxicon.reader.core.datastore.ReadAlongPreferences
import net.dexxicon.reader.core.model.Chapter
import net.dexxicon.reader.shared.reader.readalong.ReadAlongAudio
import net.dexxicon.reader.shared.reader.readaloud.ReadAloudPage
import net.dexxicon.reader.shared.reader.xray.XRayModelFiles
import net.dexxicon.reader.shared.reader.xray.XRayModelSpec
import net.dexxicon.reader.shared.reader.xray.XRayModelState
import okio.FileSystem
import org.kotlincrypto.hash.sha2.SHA256

/** issue #870 — Read Along (AI) from Listen to shading, with a fake listening model and audiobook. */
class AiReadAlongFlowTest {
    private val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "readalong-ai-test-${Random.nextLong().toULong()}"

    @AfterTest
    fun cleanUp() {
        FileSystem.SYSTEM.deleteRecursively(dir)
    }

    private val book = listOf(
        "Chapter 1",
        "The lighthouse keeper woke before the gulls, as she had every morning for thirty years.",
        "She climbed the hundred and twelve steps with a lamp in one hand and a kettle in the other.",
        "At the top, the glass was cold and wet with the sea's breath.",
        "\u201cAnother storm,\u201d she said to nobody, and wiped a window clear with her sleeve.",
        "Far out, a fishing boat was turning for home, its sail torn and its mast leaning.",
        "She watched it for a long time, counting the waves between each rise of its bow.",
        "Chapter 2",
        "In 1934 the harbour master had given her the brass telescope she still used.",
        "It was dented now, and the leather had worn away where her thumb rested on it.",
        "Through it she could read the names painted on the hulls, even in poor light.",
        "The boat was the Mary Ellen, which had left at dawn with four men aboard.",
    )
    private val sentences = book.mapIndexed { i, text -> BookSentence(text, "s$i", 0, i / book.size.toDouble()) }

    /** Every word of [text], a third of a second each from the start: (word, seconds). */
    private fun narration(text: List<String>): List<Pair<String, Double>> =
        text.flatMap { it.split(' ').filter(String::isNotBlank) }.mapIndexed { i, w -> w to i * 0.333 }

    /** The listening model as a fake: the narration's words in the stretch it's given (whose start and end the fake audio carries). */
    private class FakeSpeech(private val words: List<Pair<String, Double>>) : ReadAlongSpeech {
        var loads = 0
        var unloads = 0
        override fun load(path: String): Boolean {
            loads++
            return true
        }

        override fun transcribe(pcm: FloatArray, language: String?): String {
            val from = pcm[0].toDouble()
            val to = pcm[1].toDouble()
            return words.filter { it.second >= from && it.second < to }.joinToString("") { (w, t) ->
                val start = ((t - from) * 1000).toLong()
                "$start\t${start + 300}\t$w\n"
            }
        }

        override fun cancel() = Unit
        override fun unload() {
            unloads++
        }
    }

    private val bytes = ByteArray(100) { it.toByte() }
    private val spec = XRayModelSpec(
        "w", "w.bin", "https://models.example/w.bin", bytes.size.toLong(),
        SHA256().let { it.update(bytes); it.digest() }.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') },
    )

    private suspend fun readyModel(scope: CoroutineScope): XRayModelFiles {
        val client = HttpClient(MockEngine { respond(bytes, HttpStatusCode.OK) }) { expectSuccess = true }
        val files = XRayModelFiles(client, (dir / "model").toString(), Dispatchers.Unconfined, scope, spec = spec)
        files.start()
        files.state.first { it is XRayModelState.Ready }
        return files
    }

    private val shown = mutableListOf<String?>()
    private val audioCalls = mutableListOf<String>()
    private val audio = ReadAlongAudio(
        load = { urls, index, seconds -> audioCalls += "load ${urls.size} $index $seconds" },
        play = { audioCalls += "play" },
        pause = { audioCalls += "pause" },
        seek = { index, seconds -> audioCalls += "seek $index $seconds" },
        setSpeed = {},
        release = { audioCalls += "release" },
    )

    private fun controller(scope: CoroutineScope, model: XRayModelFiles, speech: ReadAlongSpeech, store: ReadAlongTimingsStore) =
        AiReadAlongController(
            bookKey = "s::b",
            bookLanguage = "en",
            audiobook = AiAudiobook("s::a", listOf(AiTrack("https://x/a.m4b", 0, 60_000)), listOf(Chapter("Chapter 1", 0), Chapter("Chapter 2", 30_000)), 60_000),
            loadSentences = { sentences },
            audio = audio,
            scope = scope,
            preferences = MutableStateFlow(ReadAlongPreferences()),
            updatePreferences = {},
            model = model,
            speech = speech,
            pcm = { _, from, to -> floatArrayOf(from.toFloat(), to.toFloat()) },
            store = store,
            worker = Dispatchers.Unconfined,
            now = { 0L },
            compute = Dispatchers.Unconfined,
        ).also { it.attachPage(ReadAloudPage(showSentence = { json, _ -> shown += json }, followSentence = {})) }

    @Test
    fun theAudiobookPlaysAndItsSentencesAreShadedThenKept() = runTest {
        val store = ReadAlongTimingsStore((dir / "timings").toString(), Dispatchers.Unconfined)
        val speech = FakeSpeech(narration(book))
        val c = controller(backgroundScope, readyModel(backgroundScope), speech, store)
        c.startHere(null)
        withTimeout(20_000) { c.state.first { it.active } }
        assertEquals("load 1 0 0.0", audioCalls.first())
        c.onAudioProgress(0, 0.2, playing = true, buffering = false)
        withTimeout(20_000) { c.shade.first { it == AiShade.SHADING } }
        c.onAudioProgress(0, 0.3, playing = true, buffering = false)
        assertEquals("s0", shown.last())
        c.onAudioProgress(0, 5.0, playing = true, buffering = false)
        assertEquals("s1", shown.last())
        assertEquals("Chapter 1", c.state.value.chapter)
        // The rest is matched ahead of the voice, judged a match, and kept.
        val saved = withTimeout(20_000) {
            var kept: SavedTimings? = null
            while (kept == null || kept.sentenceTimes().size < book.size) {
                kotlinx.coroutines.delay(100)
                kept = store.timings("s::b")
            }
            kept
        }
        assertEquals(book.indices.toList(), saved.sentenceTimes().map { it.sentence })
        assertNull(c.note.value)
        c.onAudioProgress(0, 40.0, playing = true, buffering = false)
        assertEquals("Chapter 2", c.state.value.chapter)
        c.next()
        assertTrue(audioCalls.last().startsWith("seek 0 "))
        c.stop()
        assertNull(shown.last())
    }

    @Test
    fun anAudiobookOfAnotherBookPlaysUnshadedAndNothingIsKept() = runTest {
        val store = ReadAlongTimingsStore((dir / "timings").toString(), Dispatchers.Unconfined)
        val other = List(20) { "Call me Ishmael some years ago never mind how long precisely having little money in my purse $it" }
        val c = controller(backgroundScope, readyModel(backgroundScope), FakeSpeech(narration(other)), store)
        c.startHere(null)
        c.onAudioProgress(0, 1.0, playing = true, buffering = false)
        withTimeout(20_000) { c.note.first { it == AiNote.NO_MATCH } }
        assertEquals(AiShade.NO_MATCH, c.shade.value)
        assertNull(store.timings("s::b"))
        assertTrue(shown.all { it == null })
    }

    @Test
    fun withoutTheModelItsDownloadIsAskedFirst() = runTest {
        val store = ReadAlongTimingsStore((dir / "timings").toString(), Dispatchers.Unconfined)
        val client = HttpClient(MockEngine { respond(bytes, HttpStatusCode.OK) }) { expectSuccess = true }
        val model = XRayModelFiles(client, (dir / "model2").toString(), Dispatchers.Unconfined, backgroundScope, spec = spec)
        val c = controller(backgroundScope, model, FakeSpeech(narration(book)), store)
        c.startHere(null)
        withTimeout(20_000) { c.downloadAsk.first { it } }
        assertTrue(audioCalls.isEmpty())
        c.downloadAnswered(true)
        withTimeout(20_000) { c.state.first { it.active } }
        assertNotNull(audioCalls.firstOrNull { it.startsWith("load") })
        model.state.first { it is XRayModelState.Ready }
    }
}
