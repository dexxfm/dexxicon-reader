package net.dexxicon.reader.core.data.lookup

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toPath
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * issue #619 — Open English WordNet's files, read in place. The entries are the release's own
 * (Open English WordNet 2026, CC BY 4.0); the files around them are cut down to a few words.
 */
class WordNetDictionaryTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val licence = "  1 This software and database is being provided to you, the LICENSEE, by  \n  2 the Open English Wordnet team.  \n"

    /** A part's files: the index's offsets are worked out from where the data's lines really are. */
    private fun part(name: String, data: Map<String, String>, index: List<Pair<String, List<String>>>, exceptions: String = ""): Map<String, String> {
        val text = StringBuilder(licence)
        val offsets = data.mapValues { (_, line) ->
            val at = text.toString().toByteArray().size
            text.append("%08d ".format(at)).append(line).append("  \n")
            "%08d".format(at)
        }
        val lines = index.sortedBy { it.first }.joinToString("") { (lemma, senses) ->
            "$lemma ${name.first()} ${senses.size} 2 @ ~ ${senses.size} 0 ${senses.joinToString(" ") { offsets.getValue(it) }}  \n"
        }
        return mapOf("data.$name" to text.toString(), "index.$name" to licence + lines, "$name.exc" to exceptions)
    }

    private val files: Map<String, String> =
        part(
            "noun",
            mapOf(
                "wicked" to "18 n 01 wretch 1 002 @ 09025028 n 0000 ;u 06074842 n 0000 | performs some wicked deed",
                "sorry" to "18 n 02 poor_devil 0 wretch 0 001 @ 09246452 n 0000 | someone you feel sorry for",
                "cafe" to "06 n 01 café 0 001 @ 00000001 n 0000 | a small restaurant; \"they met in a café\"",
                "york" to "15 n 02 New_York 0 Greater_New_York 0 001 @ 00000001 n 0000 | the largest city in New York State",
                "cream" to "13 n 02 ice_cream 0 icecream 0 001 @ 00000001 n 0000 | frozen dessert",
                "running" to "04 n 01 running 0 001 @ 00000001 n 0000 | the act of running",
            ),
            listOf(
                Pair("wretch", listOf("wicked", "sorry")),
                Pair("poor_devil", listOf("sorry")),
                Pair("café", listOf("cafe")),
                Pair("new_york", listOf("york")),
                Pair("ice_cream", listOf("cream")),
                Pair("running", listOf("running")),
            ),
            exceptions = "mice mouse\n",
        ) + part(
            "verb",
            mapOf(
                "describe" to "32 v 01 delineate 0 002 @ 01028541 v 0000 + 06591339 n 0103 02 + 08 00 + 11 00 | describe in vivid detail",
                "define" to "42 v 02 define 3 delineate 1 006 @ 02201939 v 0000 01 + 11 00 | show the form or outline of; " +
                    "\"The tree was clearly defined by the light\"; \"The camera could define the smallest object\"",
                "run" to "38 v 01 run 0 020 @ 02118357 v 0000 | move fast by using one's feet",
                "flow" to "38 v 02 flow 0 run 1 001 @ 00000001 v 0000 | move along, of liquids",
                "up" to "40 v 01 give_up 0 001 @ 00000001 v 0000 | stop trying",
                "plan" to "31 v 01 plan 0 001 @ 00000001 v 0000 | have the will and intention to carry out some action",
            ),
            listOf(
                Pair("delineate", listOf("describe", "define")),
                Pair("define", listOf("define")),
                Pair("run", listOf("run", "flow")),
                Pair("plan", listOf("plan")),
                Pair("give_up", listOf("up")),
            ),
            exceptions = "gave give\nran run\nrunning run\n",
        ) + part(
            "adj",
            mapOf("active" to "00 a 02 active(p) 8 big 0 004 ! 00035048 a 0101 | engaged in full-time work; \"active duty\""),
            listOf(Pair("active", listOf("active")), Pair("big", listOf("active"))),
        ) + part("adv", mapOf("fast" to "02 r 01 fast 0 000 | quickly"), listOf(Pair("fast", listOf("fast"))))

    private fun dictionary(): WordNetDictionary {
        val folder = temp.newFolder()
        files.forEach { (name, text) -> File(folder, name).writeText(text) }
        return WordNetDictionary(folder.path.toPath(), FileSystem.SYSTEM)
    }

    @Test
    fun `a pronoun isn't found as something else spelled like it`() {
        listOf("his", "He", "it", "Who", "I").forEach { assertThat(EnglishForms.isLeftOut(it)).isTrue() }
        listOf("WHO", "IT", "hi", "her", "mine").forEach { assertThat(EnglishForms.isLeftOut(it)).isFalse() }
    }

    @Test
    fun `a word's meanings, examples and similar words`() {
        val entry = dictionary().lookUp("delineate").single()
        assertThat(entry.partOfSpeech).isEqualTo("verb")
        assertThat(entry.meanings).containsExactly(
            WordMeaning("describe in vivid detail"),
            WordMeaning(
                "show the form or outline of",
                listOf("The tree was clearly defined by the light", "The camera could define the smallest object"),
            ),
        ).inOrder()
        assertThat(entry.similar).containsExactly("define")
    }

    @Test
    fun `the first and last words of a file are found, and a word it lacks isn't`() {
        val words = dictionary()
        assertThat(words.lookUp("café").single().headword).isEqualTo("café")
        assertThat(words.lookUp("wretch").single().meanings).hasSize(2)
        listOf("aardvark", "krempe", "zzz", "this", "").forEach { assertThat(words.lookUp(it)).isEmpty() }
    }

    @Test
    fun `a word is found from the form it has in the book`() {
        val words = dictionary()
        assertThat(words.lookUp("Wretches").single().headword).isEqualTo("wretch")
        assertThat(words.lookUp("wretch’s").single().headword).isEqualTo("wretch")
        assertThat(words.lookUp("ran").single().headword).isEqualTo("run")
        assertThat(words.lookUp("gave up").single().headword).isEqualTo("give up")
        assertThat(words.lookUp("planned").single().headword).isEqualTo("plan")
        assertThat(words.lookUp("defining").single().headword).isEqualTo("define")
        assertThat(words.lookUp("biggest").single().headword).isEqualTo("big")
    }

    @Test
    fun `a word that is several things lists the one with most meanings first`() {
        assertThat(dictionary().lookUp("running").map { it.headword to it.partOfSpeech })
            .containsExactly("run" to "verb", "running" to "noun").inOrder()
    }

    @Test
    fun `names keep their capitals, and phrases their spaces`() {
        val words = dictionary()
        val city = words.lookUp("New York").single()
        assertThat(city.headword).isEqualTo("New York")
        assertThat(city.similar).containsExactly("Greater New York")
        assertThat(words.lookUp("ice creams").single().headword).isEqualTo("ice cream")
        assertThat(words.lookUp("ice-cream").single().headword).isEqualTo("ice cream")
    }

    @Test
    fun `where an adjective may stand isn't part of the word`() {
        assertThat(dictionary().lookUp("big").single().similar).containsExactly("active")
    }

    // --- Downloading it ---------------------------------------------------------------------

    private fun zip(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            (files + ("index.sense" to "not read")).forEach { (name, text) ->
                z.putNextEntry(ZipEntry("oewn2026/$name"))
                z.write(text.toByteArray())
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun download(root: File, sent: ByteArray, release: DictionaryRelease): EnglishDictionary =
        EnglishDictionary(HttpClient(MockEngine { respond(sent) }), root.path, Dispatchers.Unconfined, release)

    @Test
    fun `it downloads once, works, and goes again`() = runBlocking<Unit> {
        val root = temp.newFolder()
        val zip = zip()
        val release = DictionaryRelease("https://example.org/words.zip", zip.size.toLong(), sha256(zip))
        val dictionary = download(root, zip, release)
        assertThat(dictionary.load()).isEqualTo(DictionaryState.Absent)
        assertThat(dictionary.lookUp("delineate")).isEmpty()

        assertThat(dictionary.download()).isNull()
        val kept = files.values.sumOf { it.toByteArray().size.toLong() }
        assertThat(dictionary.state.value).isEqualTo(DictionaryState.Ready(kept))
        assertThat(dictionary.lookUp("delineate")).hasSize(1)
        assertThat(File(root, "english").list()).asList().doesNotContain("index.sense")
        assertThat(root.list()).asList().containsExactly("english")

        // Another launch finds it there.
        val later = EnglishDictionary(HttpClient(MockEngine { throw IOException("offline") }), root.path, Dispatchers.Unconfined, release)
        assertThat(later.load()).isEqualTo(DictionaryState.Ready(kept))
        assertThat(later.lookUp("wretches")).hasSize(1)

        later.remove()
        assertThat(later.state.value).isEqualTo(DictionaryState.Absent)
        assertThat(root.list()).isEmpty()
    }

    @Test
    fun `a file that isn't the one expected is thrown away`() = runBlocking<Unit> {
        val root = temp.newFolder()
        val zip = zip()
        val other = zip.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        val release = DictionaryRelease("https://example.org/words.zip", zip.size.toLong(), sha256(zip))
        val dictionary = download(root, other, release)
        assertThat(dictionary.download()).isEqualTo(LookUpFailure.UNAVAILABLE)
        assertThat(dictionary.state.value).isEqualTo(DictionaryState.Absent)
        assertThat(root.list()).isEmpty()
    }

    @Test
    fun `a download cut short says there was no connection`() = runBlocking<Unit> {
        val root = temp.newFolder()
        val zip = zip()
        val release = DictionaryRelease("https://example.org/words.zip", zip.size.toLong(), sha256(zip))
        val dictionary = download(root, zip.copyOf(zip.size - 10), release)
        assertThat(dictionary.download()).isEqualTo(LookUpFailure.NO_CONNECTION)
        assertThat(root.list()).isEmpty()
    }
}
