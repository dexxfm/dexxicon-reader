package net.dexxicon.reader.core.data.lookup

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.Deflater
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * issue #768 — StarDict dictionaries read in place, and reader.dict's articles laid out for the
 * sheet. The articles follow reader.dict's own StarDict template; the dictionary around them is
 * built here, a few words long.
 */
class StarDictTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val fs = FileSystem.SYSTEM

    private val delineate = " /dɪˈlɪn.i.eɪt/ · /dəˈlɪn.i.eɪt/\n<p><b>verb</b></p><ol><li>To sketch out, draw or trace an outline.</li>" +
        "<li>To describe, explain or depict something in detail.</li><ol style=\"list-style-type:lower-alpha\"><li>In words.</li>" +
        "<li>In pictures.</li></ol></ol><p>From Latin <i>dēlīneātus</i>, from <i>dēlīneō</i>, “to sketch out”.</p>"
    private val run = "<p><b>verb</b></p><ol><li>To move swiftly.</li></ol><p><b>noun</b></p><ol><li>Act of running.</li></ol>"
    private val turkey = "<p><b>proper noun</b></p><ol><li>A country in Asia Minor.</li></ol>"
    private val bird = "<p><b>noun</b></p><ol><li>A large bird.</li></ol><ol><li>From Turkey, the country.</li><li>Via “turkey-cock”.</li></ol>"
    private val fruit = "<p><b>nom</b> <i>féminin</i></p><ol><li>Fruit du pommier &amp; de ses variétés.</li></ol>"

    /** A dictionary's files as reader.dict writes them: .idx in StarDict's order, .syn for forms, .dict packed by dictzip. */
    private fun dictionary(
        words: List<Pair<String, String>>,
        forms: List<Pair<String, String>> = emptyList(),
        name: String = "reader.dict EN",
        piece: Int = 64,
        dictzip: Boolean = true,
    ): Map<String, ByteArray> {
        val sorted = words.sortedWith { a, b -> SortedRecords.compare(a.first.toByteArray(), b.first.toByteArray()) }
        val data = ByteArrayOutputStream()
        val idx = ByteArrayOutputStream()
        sorted.forEach { (word, article) ->
            val bytes = article.toByteArray()
            idx.write(word.toByteArray() + 0 + ByteBuffer.allocate(8).putInt(data.size()).putInt(bytes.size).array())
            data.write(bytes)
        }
        val syn = ByteArrayOutputStream()
        forms.sortedWith { a, b -> SortedRecords.compare(a.first.toByteArray(), b.first.toByteArray()) }.forEach { (form, word) ->
            syn.write(form.toByteArray() + 0 + ByteBuffer.allocate(4).putInt(sorted.indexOfFirst { it.first == word }).array())
        }
        val ifo = "StarDict's dict ifo file\nversion=3.0.0\nbookname=$name\nwordcount=${sorted.size}\nidxfilesize=${idx.size()}\n" +
            (if (forms.isNotEmpty()) "synwordcount=${forms.size}\n" else "") + "sametypesequence=h\n"
        return buildMap {
            put("en.ifo", ifo.toByteArray())
            put("en.idx", idx.toByteArray())
            if (forms.isNotEmpty()) put("en.syn", syn.toByteArray())
            put("en.dict.dz", if (dictzip) dictZip(data.toByteArray(), piece) else gzip(data.toByteArray()))
        }
    }

    /** dictzip's format: gzip whose header lists pieces of [piece] bytes, each packed on its own. */
    private fun dictZip(data: ByteArray, piece: Int): ByteArray {
        val pieces = data.toList().chunked(piece).map { chunk ->
            val deflater = Deflater(9, true)
            deflater.setInput(chunk.toByteArray())
            val out = ByteArray(chunk.size * 2 + 64)
            val size = deflater.deflate(out, 0, out.size, Deflater.FULL_FLUSH)
            deflater.end()
            out.copyOf(size)
        }
        val ra = ByteBuffer.allocate(6 + pieces.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .putShort(1).putShort(piece.toShort()).putShort(pieces.size.toShort())
        pieces.forEach { ra.putShort(it.size.toShort()) }
        val extra = ByteBuffer.allocate(4 + ra.capacity()).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .put('R'.code.toByte()).put('A'.code.toByte()).putShort(ra.capacity().toShort()).put(ra.array())
        val out = ByteArrayOutputStream()
        // Flags: extra field and a file name.
        out.write(byteArrayOf(0x1f, 0x8b.toByte(), 8, 12, 0, 0, 0, 0, 2, 3))
        out.write(ByteBuffer.allocate(2).order(java.nio.ByteOrder.LITTLE_ENDIAN).putShort(extra.capacity().toShort()).array())
        out.write(extra.array())
        out.write("en.dict".toByteArray() + 0)
        pieces.forEach(out::write)
        return out.toByteArray()
    }

    private fun gzip(data: ByteArray): ByteArray = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(data) } }.toByteArray()

    private fun zip(files: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            files.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }.toByteArray()

    private fun prepared(files: Map<String, ByteArray>): StarDictBook {
        val folder = temp.newFolder()
        files.forEach { (name, bytes) -> File(folder, StarDictFiles.role(name)!!).writeBytes(bytes) }
        StarDictFiles.prepare(fs, folder.toOkioPath())
        return StarDictFiles.open(fs, folder.toOkioPath())
    }

    private val english = listOf("delineate" to delineate, "run" to run, "Turkey" to turkey, "turkey" to bird) +
        (1..120).map { "word$it" to "<p><b>noun</b></p><ol><li>Filler $it.</li></ol>" }

    // --- Reading the files ----------------------------------------------------------------------

    @Test
    fun `a word is found among many, read across dictzip's pieces`() {
        val book = prepared(dictionary(english, piece = 50))
        val found = book.lookUp("delineate").single()
        assertThat(found.headword).isEqualTo("delineate")
        assertThat(found.fields.single().text).isEqualTo(delineate)
        assertThat(book.lookUp("word77").single().fields.single().text).contains("Filler 77.")
        assertThat(book.lookUp("word121")).isEmpty()
        assertThat(book.lookUp("aardvark")).isEmpty()
    }

    @Test
    fun `a form listed in the syn file finds its word`() {
        val book = prepared(dictionary(english, forms = listOf("ran" to "run", "running" to "run", "delineated" to "delineate")))
        assertThat(book.lookUp("ran").map { it.headword }).containsExactly("run")
        assertThat(book.lookUp("delineated").map { it.headword }).containsExactly("delineate")
    }

    @Test
    fun `the spelling as selected comes first, then other cases`() {
        val book = prepared(dictionary(english))
        assertThat(book.lookUp("Turkey").map { it.headword }).containsExactly("Turkey", "turkey").inOrder()
        assertThat(book.lookUp("turkey").map { it.headword }).containsExactly("turkey", "Turkey").inOrder()
        assertThat(book.lookUp("Delineate").map { it.headword }).containsExactly("delineate")
    }

    @Test
    fun `plain gzip is unpacked once when it's added`() {
        val folder = temp.newFolder()
        dictionary(english, dictzip = false).forEach { (name, bytes) -> File(folder, StarDictFiles.role(name)!!).writeBytes(bytes) }
        StarDictFiles.prepare(fs, folder.toOkioPath())
        assertThat(File(folder, StarDictFiles.PLAIN).exists()).isTrue()
        assertThat(File(folder, StarDictFiles.PACKED).exists()).isFalse()
        assertThat(StarDictFiles.open(fs, folder.toOkioPath()).lookUp("run").single().fields.single().text).isEqualTo(run)
    }

    @Test
    fun `a dictionary that isn't whole is refused`() {
        val files = dictionary(english)
        val cut = files + ("en.idx" to files.getValue("en.idx").copyOf(files.getValue("en.idx").size - 3))
        val folder = temp.newFolder()
        cut.forEach { (name, bytes) -> File(folder, StarDictFiles.role(name)!!).writeBytes(bytes) }
        assertThat(runCatching { StarDictFiles.prepare(fs, folder.toOkioPath()) }.isFailure).isTrue()
        assertThat(StarDictInfo.parse("bookname=Nothing\nwordcount=3")).isNull()
    }

    // --- reader.dict's articles -------------------------------------------------------------------

    @Test
    fun `reader dict's article has its pronunciation, meanings, narrower meanings and history`() {
        val parts = ArticleText.readerDict("delineate", delineate)
        assertThat(parts.pronunciation).isEqualTo("/dɪˈlɪn.i.eɪt/ · /dəˈlɪn.i.eɪt/")
        val entry = parts.entries.single()
        assertThat(entry.partOfSpeech).isEqualTo("verb")
        assertThat(entry.meanings.map { it.text })
            .containsExactly("To sketch out, draw or trace an outline.", "To describe, explain or depict something in detail.").inOrder()
        assertThat(entry.meanings[1].sub).containsExactly("In words.", "In pictures.").inOrder()
        assertThat(parts.history).containsExactly("From Latin dēlīneātus, from dēlīneō, “to sketch out”.")
    }

    @Test
    fun `each part of speech is an entry, and a gender goes with it`() {
        assertThat(ArticleText.readerDict("run", run).entries.map { it.partOfSpeech }).containsExactly("verb", "noun").inOrder()
        val pomme = ArticleText.readerDict("pomme", fruit)
        assertThat(pomme.entries.single().partOfSpeech).isEqualTo("nom féminin")
        assertThat(pomme.entries.single().meanings.single().text).isEqualTo("Fruit du pommier & de ses variétés.")
        assertThat(pomme.pronunciation).isNull()
        assertThat(ArticleText.readerDict("turkey", bird).history).containsExactly("From Turkey, the country.", "Via “turkey-cock”.").inOrder()
    }

    @Test
    fun `another dictionary's article is kept as it reads`() {
        val html = ArticleText.anyDictionary("pomme", listOf(StarDictField('h', "<b>pomme</b><br>apple<br/><i>la pomme</i> — the apple<script>x()</script>")))
        assertThat(html.entries.single().meanings.map { it.text }).containsExactly("apple", "la pomme — the apple").inOrder()
        assertThat(html.entries.single().numbered).isFalse()
        val plain = ArticleText.anyDictionary("chat", listOf(StarDictField('t', "ʃa"), StarDictField('m', "cat\n\ntomcat")))
        assertThat(plain.pronunciation).isEqualTo("ʃa")
        assertThat(plain.entries.single().meanings.map { it.text }).containsExactly("cat", "tomcat").inOrder()
        val xdxf = ArticleText.anyDictionary("Haus", listOf(StarDictField('x', "<k>Haus</k> <tr>haʊ̯s</tr> <dtrn>house</dtrn>")))
        assertThat(xdxf.pronunciation).isEqualTo("haʊ̯s")
        assertThat(xdxf.entries.single().meanings.map { it.text }).containsExactly("house")
    }

    // --- The dictionaries on the phone ------------------------------------------------------------

    private class Site(var file: ByteArray, var etag: String = "one") {
        var heads = 0
        var gets = 0
    }

    private fun dictionaries(site: Site, root: File, clock: () -> Long = { 1_000L }): Dictionaries {
        val client = HttpClient(
            MockEngine { request ->
                if (request.method == HttpMethod.Head) {
                    site.heads++
                    respond(ByteArray(0), headers = headersOf("ETag", "\"${site.etag}\""))
                } else {
                    site.gets++
                    respond(site.file, headers = headersOf("ETag" to listOf("\"${site.etag}\""), "Content-Length" to listOf("${site.file.size}")))
                }
            },
        )
        val wordNet = EnglishDictionary(HttpClient(MockEngine { respondError(HttpStatusCode.NotFound) }), root.path, Dispatchers.Unconfined)
        return Dictionaries(client, root.path, Dispatchers.Unconfined, wordNet, fs, clock) { "https://example.com/dict-$it-$it.zip" }
    }

    @Test
    fun `reader dict's dictionary downloads, then explains words without internet`() = runBlocking {
        val root = temp.newFolder()
        val site = Site(zip(dictionary(english, forms = listOf("ran" to "run"))))
        val shelf = dictionaries(site, root)
        assertThat(shelf.download("en")).isNull()
        val here = shelf.shelf.value.dictionaries.single()
        assertThat(here.kind).isEqualTo(DictionaryKind.READER_DICT)
        assertThat(here.language).isEqualTo("en")
        assertThat(here.version).isEqualTo("one")
        val found = shelf.lookUp("ran", "en").single()
        assertThat(found.entries.map { it.headword }).containsExactly("run", "run")
        assertThat(found.dictionaryId).isEqualTo(Dictionaries.readerDictId("en"))
        assertThat(shelf.lookUp("ran", "fr")).isEmpty()

        // Read again after the app restarts, from the list it kept.
        val again = dictionaries(Site(ByteArray(0)), root)
        assertThat(again.load().dictionaries.map { it.id }).containsExactly(Dictionaries.readerDictId("en"))
        assertThat(again.lookUp("delineate", "en").single().pronunciation).isEqualTo("/dɪˈlɪn.i.eɪt/ · /dəˈlɪn.i.eɪt/")
    }

    @Test
    fun `a download that isn't a dictionary leaves nothing behind`() = runBlocking {
        val root = temp.newFolder()
        val shelf = dictionaries(Site("<html>Not here</html>".toByteArray()), root)
        assertThat(shelf.download("en")).isNotNull()
        assertThat(shelf.shelf.value.dictionaries).isEmpty()
        assertThat(shelf.shelf.value.downloads).isEmpty()
        assertThat(root.list()!!.filter { it.endsWith(".pending") }).isEmpty()
    }

    @Test
    fun `a newer file on reader dict's site is noticed, at most once a week`() = runBlocking {
        val root = temp.newFolder()
        var now = 1_000L
        val site = Site(zip(dictionary(english)))
        val shelf = dictionaries(site, root) { now }
        shelf.download("en")
        site.etag = "two"
        shelf.checkForUpdates()
        assertThat(site.heads).isEqualTo(0)
        now += 8L * 24 * 60 * 60 * 1000
        shelf.checkForUpdates()
        assertThat(site.heads).isEqualTo(1)
        assertThat(shelf.shelf.value.newer).containsExactly(Dictionaries.readerDictId("en"))
        shelf.checkForUpdates()
        assertThat(site.heads).isEqualTo(1)

        // Updating downloads it again in the same place.
        shelf.download("en")
        assertThat(shelf.shelf.value.newer).isEmpty()
        assertThat(shelf.shelf.value.dictionaries.single().version).isEqualTo("two")
    }

    @Test
    fun `a dictionary of your own is checked, its language guessed, and added where the reader says`() = runBlocking {
        val root = temp.newFolder()
        val shelf = dictionaries(Site(ByteArray(0)), root)
        val chosen = temp.newFolder()
        val french = dictionary(listOf("pomme" to fruit, "été" to "<p><b>nom</b></p><ol><li>Saison.</li></ol>"), name = "Français–English")
        val zipFile = File(chosen, "dict-fra-eng.zip").apply { writeBytes(zip(french)) }
        val result = shelf.inspect(listOf(zipFile.toOkioPath()), "dict-fra-eng.zip") as ImportResult.Ready
        assertThat(result.import.name).isEqualTo("Français–English")
        assertThat(result.import.words).isEqualTo(2)
        assertThat(result.import.language).isEqualTo("fr")
        shelf.add(result.import, "fr")
        val added = shelf.shelf.value.dictionaries.single()
        assertThat(added.kind).isEqualTo(DictionaryKind.OWN)
        assertThat(added.fileName).isEqualTo("dict-fra-eng.zip")
        assertThat(shelf.lookUp("Pomme", "fr").single().entries.single().partOfSpeech).isEqualTo("")

        // Loose files work as well as a .zip; anything else is refused.
        val loose = temp.newFolder()
        val files = french.map { (name, bytes) -> File(loose, name).apply { writeBytes(bytes) }.toOkioPath() }
        assertThat(shelf.inspect(files, "en.ifo")).isInstanceOf(ImportResult.Ready::class.java)
        val text = File(loose, "notes.txt").apply { writeText("hello") }.toOkioPath()
        assertThat(shelf.inspect(listOf(text), "notes.txt")).isEqualTo(ImportResult.Failed(ImportProblem.NOT_STARDICT))
    }

    @Test
    fun `a language's dictionaries keep the reader's order, and can be removed`() = runBlocking {
        val root = temp.newFolder()
        val shelf = dictionaries(Site(zip(dictionary(english))), root)
        shelf.download("en")
        val chosen = temp.newFolder()
        val own = File(chosen, "mine.zip").apply { writeBytes(zip(dictionary(english, name = "My English"))) }
        shelf.add((shelf.inspect(listOf(own.toOkioPath()), "mine.zip") as ImportResult.Ready).import, "en")
        val ids = shelf.shelf.value.dictionaries.map { it.id }
        assertThat(shelf.lookUp("run", "en").map { it.dictionaryId }).containsExactlyElementsIn(ids).inOrder()

        shelf.reorder("en", ids.reversed())
        assertThat(shelf.lookUp("run", "en").map { it.dictionaryId }).containsExactlyElementsIn(ids.reversed()).inOrder()
        shelf.remove(ids.first())
        assertThat(shelf.shelf.value.dictionaries.map { it.id }).containsExactly(ids.last())
        assertThat(File(root, ids.first()).exists()).isFalse()
    }

    // --- Its language -----------------------------------------------------------------------------

    @Test
    fun `a dictionary's language is guessed from its name, then its letters`() {
        assertThat(LanguageGuess.guess("French–English dictionary", "x.zip", emptyList())).isEqualTo("fr")
        assertThat(LanguageGuess.guess("Wörterbuch", "dict-deu-eng.zip", emptyList())).isEqualTo("de")
        assertThat(LanguageGuess.guess("reader.dict IT", "dict-it-it.zip", emptyList())).isEqualTo("it")
        assertThat(LanguageGuess.guess("Словарь", "slovar.zip", listOf("дом", "кот", "мир", "окно"))).isEqualTo("ru")
        assertThat(LanguageGuess.guess("Mon dictionnaire", "mine.zip", listOf("été", "élève", "garçon", "forêt", "pomme"))).isEqualTo("fr")
        assertThat(LanguageGuess.guess("Something", "mine.zip", listOf("cat", "dog"))).isEqualTo("en")
    }
}
