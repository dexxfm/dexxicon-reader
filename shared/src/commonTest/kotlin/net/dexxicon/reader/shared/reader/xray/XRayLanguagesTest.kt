package net.dexxicon.reader.shared.reader.xray

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** issue #897 — X-Ray in German, and in languages without capital letters. */
class XRayLanguagesTest {
    private val german = """
        Am Morgen ging Mara über die alte Brücke zum Haus. Das Haus stand am Fluss, und der Fluss war still.
        „Hast du die Glocke gehört?“, fragte Tobias. Er saß vor der Tür und hatte ein Netz in der Hand.
        Sie schüttelte den Kopf. Dann legte Mara die Tasche auf den Tisch, und Tobias sah aus dem Fenster.
        Es war kalt, und das Wasser stieg. Am Abend kam auch Jonas mit dem Hund an die Tür, weil Jonas nicht schlafen konnte.
        „Das ist nicht gut“, sagte Mara, und Jonas nahm sich ein Stück Brot. Die Brücke war nass, aber der Hund lief noch zum Fluss.
        Später fand Jonas im Haus eine Lampe, und die Lampe brannte die ganze Nacht. Mit der Lampe ging Jonas zurück.
    """.trimIndent()

    private val chinese = "林小雨走到河边，看见老张坐在船上。老张问林小雨：“你要去青石镇吗？”她点了点头。他们一起往青石镇走，天已经黑了。"

    private fun names(text: String): List<String> =
        XRayLearning.learn(XRaySaved(), XRayRead(XRayNameFinder.find(text)), 1, 1).names.map { it.name }

    private fun answer(vararg names: Pair<String, String>) =
        names.joinToString(",", "{\"names\":[", "]}") { (n, k) -> "{\"name\":\"$n\",\"kind\":\"$k\",\"note\":\"Somebody in the story.\"}" }

    @Test
    fun germanNounsAreNotNames() {
        val found = names(german)
        assertEquals(setOf("Mara", "Tobias", "Jonas"), found.toSet())
    }

    @Test
    fun englishIsReadAsBefore() {
        val text = "They came to Kesh by night. The gates of Kesh were shut, so Mara knocked. Then Mara waited."
        assertFalse(XRayScripts.isGerman(XRayWords.of(text)))
        assertEquals(setOf("Kesh", "Mara"), names(text).toSet())
    }

    @Test
    fun aScriptWithoutCapitalsIsTold() {
        assertEquals(false, XRayScripts.hasCapitals(chinese.repeat(6)))
        assertEquals(false, XRayScripts.hasCapitals("كان الرجل يجلس أمام الباب ويصلح شبكته. ".repeat(10)))
        assertEquals(true, XRayScripts.hasCapitals("Мара шла по дороге. ".repeat(20)))
        assertEquals(true, XRayScripts.hasCapitals("Mara walked beside the mule. ".repeat(12)))
        assertNull(XRayScripts.hasCapitals("第一章"))
    }

    @Test
    fun theModelsChineseNamesAreKept() {
        val chunk = XRayChunk(0, 0, chinese, 1, 2)
        val read = assertNotNull(XRayAnswers.read(answer("林小雨" to "person", "老张" to "person", "青石镇" to "place", "他们" to "person", "王先生" to "person"), chunk, emptyList()))
        // The pronoun, and the name that isn't in the passage, are left out.
        assertEquals(listOf("林小雨", "老张", "青石镇"), read.found.map { it.name })
        assertEquals(2, read.found.first().times)
        assertEquals(3, read.notes.size)
    }

    @Test
    fun aChineseNameIsFoundInsideItsSentence() {
        val book = XRayBook(listOf(XRayFile("c1.xhtml", "application/xhtml+xml", 1, 1)), emptyList())
        val mentions = XRayMentions.find(chinese, chinese.indices, listOf(XRayName("青石镇", XRayKind.PLACE)), book, 0, 0)
        assertEquals(2, mentions.size)
        assertEquals("青石镇", chinese.substring(mentions[0].offset, mentions[0].offset + 3))
    }

    @Test
    fun wordsWithSpacesStillStandOnTheirOwn() {
        assertTrue(XRayScripts.wholeWord("by Mara's mule", 3, 7))
        assertFalse(XRayScripts.wholeWord("Marathon", 0, 4))
        assertFalse(XRayScripts.wholeWord("والرجل", 1, 6))
    }

    @Test
    fun castListsInOtherLanguagesAreFound() {
        for (title in listOf("Personenverzeichnis", "Liste des personnages", "Personajes", "Действующие лица", "登場人物", "主要人物表", "Dramatis Personae")) {
            assertEquals(XRayKind.PERSON, XRayCastList.sectionKind(title), title)
        }
        for (title in listOf("Glossar", "Glossaire", "用語集")) assertEquals(XRayKind.NAME, XRayCastList.sectionKind(title), title)
        assertNull(XRayCastList.sectionKind("第三章 河边的人物和他们的故事都在这里了"))
        assertEquals("林小雨" to "一个住在河边的女孩。", XRayCastList.parse("林小雨：一个住在河边的女孩。", XRayKind.PERSON))
        assertNull(XRayCastList.parse("road, the way they took", XRayKind.PERSON))
    }

    @Test
    fun aBookReadBeforeThisWithoutANameIsReadAgain() {
        val brain = XRayPlainBrain()
        val old = XRaySaved(brain = brain.id, chunkChars = brain.chunkChars, book = "b", finished = true)
        assertFalse(XRayBrains.fits(old, brain, "b"))
        assertTrue(XRayBrains.fits(old.copy(noCapitals = true), brain, "b"))
        assertTrue(XRayBrains.fits(old.copy(names = listOf(XRayName("Mara"))), brain, "b"))
    }
}
