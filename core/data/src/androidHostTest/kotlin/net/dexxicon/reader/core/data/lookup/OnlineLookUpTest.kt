package net.dexxicon.reader.core.data.lookup

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpStatusCode
import java.io.IOException
import java.util.Collections
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** issue #619 — reading Wiktionary's and Wikipedia's answers, and what's sent to them. */
class OnlineLookUpTest {
    private val asked: MutableList<HttpRequestData> = Collections.synchronizedList(mutableListOf())

    private fun site(answers: Map<String, String>) = OnlineLookUp(
        HttpClient(
            MockEngine { request ->
                asked += request
                answers[request.url.toString()]?.let { respond(it) } ?: respondError(HttpStatusCode.NotFound)
            },
        ) { expectSuccess = true },
    )

    private val definition = "https://en.wiktionary.org/api/rest_v1/page/definition"

    // As Wiktionary sends it, with its links and labels cut down.
    private val krempe = """{"de":[{"partOfSpeech":"Noun","language":"German","definitions":[
        {"definition":"<span class=\"usage-label-sense\"></span> <a rel=\"mw:WikiLink\" href=\"/wiki/brim\" title=\"brim\">brim</a>",
         "examples":["die <b>Krempe</b> des Hutes"]}]}],
        "other":[{"partOfSpeech":"Noun","language":"Silesian","definitions":[{"definition":"other"}]}]}"""

    private val bank = """{"en":[
        {"partOfSpeech":"Symbol","language":"Translingual","definitions":[{"definition":"a code"}]},
        {"partOfSpeech":"Noun","language":"English","definitions":[{"definition":""},
          {"definition":"An <a href=\"/wiki/institution\">institution</a> where one can place money &amp; borrow it:\n<ol><li>finer</li></ol>"}]},
        {"partOfSpeech":"Verb","language":"English","definitions":[{"definition":"<style>.x{}</style>To put into a bank ( money ) ."}]}],
        "nl":[{"partOfSpeech":"Noun","language":"Dutch","definitions":[{"definition":"bench"}]}]}"""

    @Test
    fun `a word is explained in the book's language`() = runBlocking<Unit> {
        val found = site(mapOf("$definition/Krempe" to krempe)).define("Krempe", "de") as LookUpResult.Found
        assertThat(found.value.entries)
            .containsExactly(WordEntry("Krempe", "noun", listOf(WordMeaning("brim", listOf("die Krempe des Hutes")))))
        assertThat(found.value.source).isEqualTo(DictionarySource.WIKTIONARY)
        assertThat(found.value.otherLanguage).isNull()
    }

    @Test
    fun `without an entry in the book's language, the nearest says what language it is`() = runBlocking<Unit> {
        val found = site(mapOf("$definition/Krempe" to krempe)).define("Krempe", "en") as LookUpResult.Found
        assertThat(found.value.otherLanguage).isEqualTo("German")
    }

    @Test
    fun `HTML, empty meanings and shared symbols are left out`() = runBlocking<Unit> {
        val found = site(mapOf("$definition/bank" to bank)).define("bank", null) as LookUpResult.Found
        assertThat(found.value.entries.map { it.partOfSpeech to it.meanings.map { m -> m.text } }).containsExactly(
            "noun" to listOf("An institution where one can place money & borrow it"),
            "verb" to listOf("To put into a bank (money) ."),
        ).inOrder()
        assertThat(found.value.otherLanguage).isNull()
    }

    @Test
    fun `a word that's only a form of another is explained by that one too`() = runBlocking<Unit> {
        fun entry(html: String) = """{"fr":[{"partOfSpeech":"Verb","language":"French","definitions":[{"definition":"$html"}]}]}"""
        val form = "third-person of <span class=\\\"form-of-definition-link\\\"><i><a rel=\\\"x\\\" href=\\\"/wiki/signaler\\\" title=\\\"signaler\\\">signaler</a></i></span>"
        val pages = mapOf("$definition/signala" to entry(form), "$definition/signaler" to entry("to signal"))
        val found = site(pages).define("signala", "fr") as LookUpResult.Found
        assertThat(found.value.entries.map { it.headword to it.meanings.single().text })
            .containsExactly("signala" to "third-person of signaler", "signaler" to "to signal").inOrder()
        // Without the other word's page, what the first said still stands.
        val alone = site(pages - "$definition/signaler").define("signala", "fr") as LookUpResult.Found
        assertThat(alone.value.entries.map { it.headword }).containsExactly("signala")
    }

    @Test
    fun `a capital from the start of a sentence is tried without it`() = runBlocking<Unit> {
        val found = site(mapOf("$definition/bank" to bank)).define("Bank", "en")
        assertThat(found).isInstanceOf(LookUpResult.Found::class.java)
        assertThat(asked.map { it.url.encodedPath.substringAfterLast('/') }).containsExactly("Bank", "bank").inOrder()
    }

    @Test
    fun `only the word is sent, under the app's name`() = runBlocking<Unit> {
        site(emptyMap()).define("trois-mâts l’été", "fr")
        val request = asked.first()
        assertThat(request.url.toString()).isEqualTo("$definition/trois-m%C3%A2ts_l'%C3%A9t%C3%A9")
        assertThat(request.headers["User-Agent"]).isEqualTo("DexxiconReader")
    }

    @Test
    fun `no entry, no connection and a broken answer are told apart`() = runBlocking<Unit> {
        assertThat(site(emptyMap()).define("zzz", "en")).isEqualTo(LookUpResult.Missing)
        val offline = OnlineLookUp(HttpClient(MockEngine { throw IOException("offline") }))
        assertThat(offline.define("bank", "en")).isEqualTo(LookUpResult.Failed(LookUpFailure.NO_CONNECTION))
        assertThat(site(mapOf("$definition/bank" to "<html>")).define("bank", "en"))
            .isEqualTo(LookUpResult.Failed(LookUpFailure.UNAVAILABLE))
        val busy = OnlineLookUp(HttpClient(MockEngine { respondError(HttpStatusCode.TooManyRequests) }) { expectSuccess = true })
        assertThat(busy.article("Dante", listOf("en"))).isEqualTo(LookUpResult.Failed(LookUpFailure.UNAVAILABLE))
    }

    private fun summary(language: String) = "https://$language.wikipedia.org/api/rest_v1/page/summary"

    private val dante = """{"type":"standard","title":"Dante Alighieri","description":"italian poet","extract":"Dante was a poet. ",
        "thumbnail":{"source":"https://upload.wikimedia.org/dante.jpg","width":330},
        "content_urls":{"desktop":{"page":"https://en.wikipedia.org/wiki/Dante_Alighieri"},"mobile":{"page":"https://en.m.wikipedia.org/wiki/Dante_Alighieri"}}}"""

    @Test
    fun `an article's opening lines`() = runBlocking<Unit> {
        val found = site(mapOf("${summary("en")}/Dante" to dante)).article("Dante", listOf("de", "en")) as LookUpResult.Found
        assertThat(found.value).isEqualTo(
            WikiSummary(
                title = "Dante Alighieri",
                description = "Italian poet",
                extract = "Dante was a poet.",
                imageUrl = "https://upload.wikimedia.org/dante.jpg",
                articleUrl = "https://en.m.wikipedia.org/wiki/Dante_Alighieri",
            ),
        )
        // The reader's language first, then the next.
        assertThat(asked.map { it.url.host }).containsExactly("de.wikipedia.org", "en.wikipedia.org").inOrder()
    }

    @Test
    fun `a title that means several things says so`() = runBlocking<Unit> {
        val mercury = """{"type":"disambiguation","title":"Mercury","description":"Topics referred to by the same term",
            "extract":"Mercury most commonly refers to:","content_urls":{"mobile":{"page":"https://en.m.wikipedia.org/wiki/Mercury"}}}"""
        val found = site(mapOf("${summary("en")}/Mercury" to mercury)).article("Mercury", listOf("en")) as LookUpResult.Found
        assertThat(found.value.severalMeanings).isTrue()
        assertThat(found.value.description).isNull()
    }
}
