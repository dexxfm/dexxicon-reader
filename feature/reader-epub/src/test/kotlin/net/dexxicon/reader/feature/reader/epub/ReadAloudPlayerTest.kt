package net.dexxicon.reader.feature.reader.epub

import android.app.Application
import android.os.Looper
import android.speech.tts.TextToSpeech
import androidx.media3.common.Player
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import net.dexxicon.reader.core.datastore.ReadAloudPreferences
import net.dexxicon.reader.shared.reader.readaloud.ReadAloudBook
import net.dexxicon.reader.shared.reader.readaloud.ReadAloudController
import net.dexxicon.reader.shared.reader.readaloud.ReadAloudPage
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.LocalizedString
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Manifest
import org.readium.r2.shared.publication.Metadata
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.content.DefaultContentService
import org.readium.r2.shared.publication.services.content.contentServiceFactory
import org.readium.r2.shared.publication.services.content.iterators.HtmlResourceContentIterator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.data.ReadError
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.mediatype.MediaType
import org.readium.r2.shared.util.resource.SingleResourceContainer
import org.readium.r2.shared.util.resource.StringResource
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowTextToSpeech

/** issue #730 — "Read from here" while a voice is already reading. */
@OptIn(ExperimentalReadiumApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReadAloudPlayerTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val marked = mutableListOf<String>()
    private val lent = mutableListOf<Player>()
    private var givenBack = 0
    private val ready = mutableSetOf<TextToSpeech>()

    private val session = object : VoiceSession {
        override fun lend(reader: ReadAloudPlayer, voice: Player) {
            lent += voice
        }

        override fun giveBack(reader: ReadAloudPlayer) {
            givenBack++
        }
    }

    private val player = ReadAloudPlayer(
        application = RuntimeEnvironment.getApplication(),
        publication = book("<p>One is here.</p><p>Two is here.</p><p>Three is here.</p><p>Four is here.</p>"),
        session = session,
        scope = scope,
        locateHere = { paragraph(1) },
    )
    private val controller = ReadAloudController(
        book = ReadAloudBook(language = "en", chapters = emptyList()),
        engine = player.engine,
        scope = scope,
        preferences = flowOf(ReadAloudPreferences()),
        updatePreferences = {},
        now = { 0L },
    ).also { player.controller = it }

    init {
        controller.attachPage(
            ReadAloudPage(
                showSentence = { json, _ -> json?.let { marked += Locator.fromJSON(org.json.JSONObject(it))?.text?.highlight.orEmpty() } },
                followSentence = {},
            ),
        )
    }

    @After
    fun close() {
        controller.release()
        scope.cancel()
    }

    @Test
    fun `the mark goes to the chosen paragraph while a voice is reading`() {
        controller.startHere()
        waitFor { marked.isNotEmpty() }
        assertThat(marked.first()).isEqualTo("One is here.")
        marked.clear()

        controller.startAt(paragraph(3).toJSON().toString())
        waitFor { marked.isNotEmpty() }

        assertThat(marked.first()).isEqualTo("Three is here.")
        assertThat(lent.distinct()).hasSize(2)
        assertThat(givenBack).isEqualTo(0)
    }

    @Test
    fun `a voice stopped while it gets ready stays quiet`() {
        controller.startHere()
        waitFor { marked.isNotEmpty() }
        controller.startAt(paragraph(3).toJSON().toString())
        controller.stop()
        waitFor { givenBack == 1 }

        assertThat(controller.state.value.active).isFalse()
        assertThat(lent.distinct()).hasSize(1)
    }

    private fun waitFor(condition: () -> Boolean) {
        val until = System.nanoTime() + 10_000_000_000
        while (!condition()) {
            check(System.nanoTime() < until) { "Timed out; marked $marked, lent ${lent.size}, given back $givenBack, ${controller.state.value}" }
            // The phone's engine is ready a moment after it's asked for.
            ShadowTextToSpeech.getLastTextToSpeechInstance()?.takeIf(ready::add)
                ?.let { shadowOf(it).onInitListener.onInit(TextToSpeech.SUCCESS) }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun paragraph(n: Int) = Locator(
        href = Url("chapter.xhtml")!!,
        mediaType = MediaType.XHTML,
        locations = Locator.Locations(otherLocations = mapOf("cssSelector" to "html > body:nth-child(2) > p:nth-child($n)")),
    )

    private fun book(paragraphs: String): Publication {
        val html = "<html><head><title>Book</title></head><body>$paragraphs</body></html>"
        return Publication(
            manifest = Manifest(
                metadata = Metadata(localizedTitle = LocalizedString("Book"), languages = listOf("en")),
                readingOrder = listOf(Link(href = Url("chapter.xhtml")!!, mediaType = MediaType.XHTML)),
            ),
            container = SingleResourceContainer(Url("chapter.xhtml")!!, StringResource(html)),
            servicesBuilder = Publication.ServicesBuilder().apply {
                contentServiceFactory = DefaultContentService.createFactory(listOf(HtmlResourceContentIterator.Factory()))
            },
        )
    }
}
