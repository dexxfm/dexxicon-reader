package net.dexxicon.reader.shared.reader.lookup

import com.google.common.truth.Truth.assertThat
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import net.dexxicon.reader.shared.reader.xray.XRayBook
import net.dexxicon.reader.shared.reader.xray.XRayBookText
import net.dexxicon.reader.shared.reader.xray.XRayContentsEntry
import net.dexxicon.reader.shared.reader.xray.XRayController
import net.dexxicon.reader.shared.reader.xray.XRayEngine
import net.dexxicon.reader.shared.reader.xray.XRayFile
import net.dexxicon.reader.shared.reader.xray.XRayKind
import net.dexxicon.reader.shared.reader.xray.XRayMention
import net.dexxicon.reader.shared.reader.xray.XRayName
import net.dexxicon.reader.shared.reader.xray.XRayPlace
import net.dexxicon.reader.shared.reader.xray.XRayPlainBrain
import net.dexxicon.reader.shared.reader.xray.XRaySaved
import net.dexxicon.reader.shared.reader.xray.XRayStore
import org.junit.Test

/** issue #811 — a name X-Ray knows opens the Look up sheet on its X-Ray card, even with X-Ray off. */
class LookUpXRayTest {
    private val files = listOf(XRayFile("ch1.xhtml", "application/xhtml+xml", 1, 20))
    private val text = object : XRayBookText {
        override suspend fun files() = files
        override suspend fun contents() = listOf(XRayContentsEntry("One", "ch1.xhtml"))
        override suspend fun html(href: String): String? = null
    }

    private fun xray(): Pair<LookUpController, XRayController> {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val store = XRayStore(Files.createTempDirectory("xray").toString(), Dispatchers.Unconfined)
        val brain = XRayPlainBrain()
        runBlocking {
            store.save(
                "s", "b",
                XRaySaved(
                    brain = brain.id,
                    chunkChars = brain.chunkChars,
                    book = XRayBook(files, emptyList()).signature,
                    lengths = mapOf(0 to 1000),
                    names = listOf(XRayName("Mara", XRayKind.PERSON)),
                    mentions = listOf(XRayMention(0, 0, 0, offset = 10, page = 1, sentence = "Mara ran.")),
                ),
            )
        }
        val engine = XRayEngine(brain, text, store, "s", "b", work = Dispatchers.Unconfined)
        val xray = XRayController(scope, engine, store, brain, "The Salt Road")
        val lookUp = LookUpController(scope, FakePorts(), LookUpBook("s", "b", "The Salt Road", "en"))
        xray.lookUp = lookUp
        xray.atPlace(XRayPlace("ch1.xhtml", 0.5, 10, null))
        return lookUp to xray
    }

    @Test
    fun `a known name opens on the X-Ray card first`() {
        val (lookUp, _) = xray()
        lookUp.open(LookUpSelection("Mara", true, "Mara ran."))
        val state = lookUp.state.value!!
        assertThat(state.tab).isEqualTo(LookUpTab.XRAY)
        assertThat(state.tabs.first()).isEqualTo(LookUpTab.XRAY)
        assertThat(state.xray?.mentions).isEqualTo(1)
        assertThat(state.xray?.kind).isEqualTo(XRayKind.PERSON)
    }

    @Test
    fun `any other word has no X-Ray tab`() {
        val (lookUp, _) = xray()
        lookUp.open(LookUpSelection("delineate", true, ""))
        assertThat(lookUp.state.value!!.tabs).doesNotContain(LookUpTab.XRAY)
        assertThat(lookUp.state.value!!.tab).isEqualTo(LookUpTab.DICTIONARY)
    }

    @Test
    fun `a tapped underline opens its name's card`() {
        val (lookUp, xray) = xray()
        xray.tapped("xr0.0.10")
        assertThat(lookUp.state.value?.tab).isEqualTo(LookUpTab.XRAY)
        assertThat(lookUp.state.value?.selection?.text).isEqualTo("Mara")
    }

    @Test
    fun `the reader's note shows on the card`() {
        val (lookUp, xray) = xray()
        lookUp.open(LookUpSelection("Mara", true, ""))
        xray.setNote("Mara", "Brave")
        assertThat(lookUp.state.value?.xray?.yourNote).isEqualTo("Brave")
    }
}

