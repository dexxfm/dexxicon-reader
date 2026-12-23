package net.dexxicon.reader.shared.reader.xray

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

/** issue #811, part 2 — X-Ray with the phone's AI: prompts, chunk sizes, answers good and bad, and the model's errors. */
class XRayAiBrainTest {
    private val passage = "By the time the caravan reached the second well, Mara walked beside the lead mule. " +
        "\"You'll want to keep up,\" said Tobin, who had crossed to Kesh four times. Mara laughed. " +
        "The Salt Guild had marked the road. Tobin waved at Mara."

    private val chunk = XRayChunk(chapter = 2, index = 0, text = passage, firstPage = 10, lastPage = 14)

    private val good = """{"names":[
        {"name":"Mara","kind":"person","note":"Walks beside the lead mule."},
        {"name":"Tobin","kind":"person","note":"Has crossed to Kesh four times."},
        {"name":"Kesh","kind":"place","note":""},
        {"name":"Salt Guild","kind":"term","note":"Marked the road."}
    ]}"""

    /** A model that answers from a list, one answer (or error) per call, and keeps what it was asked. */
    private class FakeModel(
        vararg answers: Any,
        override val contextTokens: Int = 4_000,
        override val maxOutputTokens: Int = 256,
        override val structured: Boolean = false,
    ) : XRayModel {
        override val id = "fake"
        private val queue = ArrayDeque(answers.toList())
        val prompts = mutableListOf<Pair<XRayTask, String>>()

        override suspend fun generate(task: XRayTask, instructions: String, prompt: String): String {
            prompts += task to prompt
            return when (val next = queue.removeFirstOrNull() ?: error("no more answers")) {
                is XRayModelException -> throw next
                is String -> next
                else -> error("bad fake answer")
            }
        }
    }

    private val noWait: suspend (Long) -> Unit = {}

    // Chunk sizes.

    @Test
    fun geminiNanoReadsFourThousandCharactersAtATime() {
        assertEquals(4_000, XRayAiBrain.chunkCharsFor(contextTokens = 4_000, maxOutputTokens = 256))
    }

    @Test
    fun applesModelReadsSevenThousandCharactersAtATime() {
        assertEquals(7_000, XRayAiBrain.chunkCharsFor(contextTokens = 4_096, maxOutputTokens = 1_000))
    }

    @Test
    fun chunkSizesStayWithinTheirLimits() {
        assertEquals(1_500, XRayAiBrain.chunkCharsFor(contextTokens = 900, maxOutputTokens = 256))
        assertEquals(12_000, XRayAiBrain.chunkCharsFor(contextTokens = 128_000, maxOutputTokens = 4_000))
        // Steps of 500, so a small change in what the model reports reads no book again.
        assertEquals(XRayAiBrain.chunkCharsFor(4_096, 1_000), XRayAiBrain.chunkCharsFor(4_090, 1_000))
    }

    @Test
    fun theBrainsChunkSizeAndIdComeFromItsModel() {
        val brain = XRayAiBrain(FakeModel())
        assertEquals(4_000, brain.chunkChars)
        assertEquals("ai-fake-${XRayAiBrain.PROMPT_VERSION}", brain.id)
        assertTrue(brain.summaries)
    }

    // Prompts.

    @Test
    fun theReadingPromptListsOnlyKnownNamesInThePassage() {
        val known = listOf(XRayKnown("Mara", XRayKind.PERSON), XRayKnown("Varenne", XRayKind.PLACE), XRayKnown("Kesh", XRayKind.PLACE))
        val prompt = XRayPrompts.read(passage, known)
        assertTrue("Mara (person)" in prompt)
        assertTrue("Kesh (place)" in prompt)
        assertFalse("Varenne" in prompt)
        assertTrue(prompt.endsWith(passage.trim()))
    }

    @Test
    fun theReadingPromptHasNoKnownLineWithoutKnownNames() {
        assertEquals("Passage:\n${passage.trim()}", XRayPrompts.read(passage, emptyList()))
    }

    @Test
    fun knownNamesAreCapped() {
        val text = (1..100).joinToString(" ") { "Name$it" }
        val known = (1..100).map { XRayKnown("Name$it", XRayKind.PERSON) }
        assertTrue(XRayPrompts.knownIn(text, known).size <= XRayPrompts.MAX_KNOWN)
    }

    @Test
    fun theJsonShapeIsDescribedOnlyWhenTheModelDoesntShapeItsAnswer() {
        assertTrue(XRayPrompts.READ_FORMAT in XRayPrompts.readInstructions(structured = false))
        assertFalse(XRayPrompts.READ_FORMAT in XRayPrompts.readInstructions(structured = true))
    }

    @Test
    fun theSummaryPromptHasTheNotesInBookOrder() {
        val notes = listOf(XRayNote(0, 30, "Later note."), XRayNote(0, 4, "First note."))
        val prompt = XRayPrompts.summary("Tobin", XRayKind.PERSON, notes, maxChars = 1_000)
        assertTrue(prompt.startsWith("Tobin is a person in the book."))
        assertTrue(prompt.indexOf("First note.") < prompt.indexOf("Later note."))
    }

    @Test
    fun aLongSummaryPromptKeepsTheFirstAndNewestNotes() {
        val notes = (1..50).map { XRayNote(0, it, "Note number $it on the page.") }
        val prompt = XRayPrompts.summary("Tobin", XRayKind.PERSON, notes, maxChars = 200)
        assertTrue("Note number 1 on" in prompt)
        assertTrue("Note number 50 on" in prompt)
        assertFalse("Note number 20 on" in prompt)
    }

    // Answers.

    @Test
    fun aGoodAnswerGivesNamesKindsAndNotes() {
        val read = assertNotNull(XRayAnswers.read(good, chunk, emptyList()))
        val kinds = read.found.associate { it.name to it.kind }
        assertEquals(XRayKind.PERSON, kinds["Mara"])
        assertEquals(XRayKind.PLACE, kinds["Kesh"])
        assertEquals(XRayKind.TERM, kinds["Salt Guild"])
        assertTrue(read.found.all { it.sure })
        assertEquals(3, read.found.first { it.name == "Mara" }.times)
        // An empty note isn't kept.
        assertEquals(setOf("Mara", "Tobin", "Salt Guild"), read.notes.map { it.name }.toSet())
    }

    @Test
    fun aNoteIsOnThePageOfTheNamesLastMentionInThePiece() {
        val read = assertNotNull(XRayAnswers.read(good, chunk, emptyList()))
        val mara = read.notes.first { it.name == "Mara" }
        assertEquals(XRayAnswers.pageAt(chunk, passage.lastIndexOf("Mara")), mara.page)
        assertTrue(mara.page in 10..14)
    }

    @Test
    fun anAnswerInACodeBlockOrWithWordsAroundItIsRead() {
        val wrapped = "Here are the names:\n```json\n$good\n```\nI hope this helps."
        assertEquals(4, XRayAnswers.read(wrapped, chunk, emptyList())?.found?.size)
    }

    @Test
    fun anAnswerCutOffPartWayKeepsTheNamesItFinished() {
        val cut = good.substring(0, good.indexOf("\"Kesh\"") + 10)
        val read = assertNotNull(XRayAnswers.read(cut, chunk, emptyList()))
        assertEquals(listOf("Mara", "Tobin"), read.found.map { it.name })
    }

    @Test
    fun anAnswerThatIsNotJsonIsNothing() {
        assertNull(XRayAnswers.read("I'm sorry, I can't help with that.", chunk, emptyList()))
        assertNull(XRayAnswers.read("", chunk, emptyList()))
        assertNull(XRayAnswers.read("{\"names\": [ {\"name\": \"Ma", chunk, emptyList()))
    }

    @Test
    fun anEmptyListIsAnAnswerWithNoNames() {
        val read = assertNotNull(XRayAnswers.read("{\"names\": []}", chunk, emptyList()))
        assertTrue(read.found.isEmpty())
    }

    @Test
    fun namesNotInThePassageAreDropped() {
        val answer = """{"names":[{"name":"Gandalf","kind":"person"},{"name":"Mara","kind":"person"}]}"""
        assertEquals(listOf("Mara"), XRayAnswers.read(answer, chunk, emptyList())?.found?.map { it.name })
    }

    @Test
    fun aNameTakesTheKnownOrWrittenSpelling() {
        val answer = """{"names":[{"name":"MARA","kind":"person"},{"name":"the salt guild","kind":"term"}]}"""
        val names = XRayAnswers.read(answer, chunk, listOf(XRayKnown("Mara", XRayKind.PERSON)))?.found?.map { it.name }
        assertEquals(listOf("Mara", "Salt Guild"), names)
    }

    @Test
    fun commonWordsAndPartsOfWordsAreNotNames() {
        val answer = """{"names":[{"name":"They","kind":"person"},{"name":"Mar","kind":"person"},{"name":"Captain","kind":"person"}]}"""
        assertEquals(emptyList(), XRayAnswers.read(answer, chunk, emptyList())?.found)
    }

    @Test
    fun everydayWordsInLowerCaseAreNotNames() {
        val text = "Old Hessa rode the last mule along the road and ate figs with the salt guild."
        val piece = chunk.copy(text = text)
        val answer = """{"names":[{"name":"road","kind":"term"},{"name":"figs","kind":"term"},{"name":"salt guild","kind":"term"}]}"""
        assertEquals(emptyList(), XRayAnswers.read(answer, piece, emptyList())?.found)
        // Unless the book itself lists it (a glossary entry is known already).
        val known = listOf(XRayKnown("salt guild", XRayKind.TERM))
        assertEquals(listOf("salt guild"), XRayAnswers.read(answer, piece, known)?.found?.map { it.name })
    }

    @Test
    fun oldOrYoungBeforeANameIsLeftOut() {
        val piece = chunk.copy(text = "Old Hessa rode the last mule and hummed.")
        val answer = """{"names":[{"name":"Old Hessa","kind":"person"}]}"""
        assertEquals(listOf("Hessa"), XRayAnswers.read(answer, piece, emptyList())?.found?.map { it.name })
    }

    @Test
    fun otherKeyNamesAndKindsAreUnderstood() {
        val answer = """[{"n":"Tobin","type":"Character","description":"A caravan hand."},{"n":"Kesh","k":"city"}]"""
        val read = assertNotNull(XRayAnswers.read(answer, chunk, emptyList()))
        assertEquals(XRayKind.PERSON, read.found.first { it.name == "Tobin" }.kind)
        assertEquals(XRayKind.PLACE, read.found.first { it.name == "Kesh" }.kind)
        assertEquals("A caravan hand.", read.notes.single().text)
    }

    @Test
    fun kindsTheModelMightUseAreMapped() {
        assertEquals(XRayKind.PERSON, XRayAnswers.kindOf("person"))
        assertEquals(XRayKind.PERSON, XRayAnswers.kindOf(" Characters "))
        assertEquals(XRayKind.PLACE, XRayAnswers.kindOf("location"))
        assertEquals(XRayKind.TERM, XRayAnswers.kindOf("organization"))
        assertEquals(XRayKind.NAME, XRayAnswers.kindOf("banana"))
        assertEquals(XRayKind.NAME, XRayAnswers.kindOf(null))
    }

    @Test
    fun aLongNoteIsCutAtAWord() {
        val long = (1..80).joinToString(" ") { "word$it" }
        val answer = """{"names":[{"name":"Tobin","kind":"person","note":"$long"}]}"""
        val note = XRayAnswers.read(answer, chunk, emptyList())!!.notes.single().text
        assertTrue(note.length <= XRayAnswers.MAX_NOTE_CHARS + 1)
        assertTrue(note.endsWith("…"))
    }

    @Test
    fun aSummaryLosesItsHeadingAndQuotes() {
        assertEquals("A caravan hand who likes to talk.", XRayAnswers.summary("Summary: \"A caravan hand   who likes to talk.\""))
        assertNull(XRayAnswers.summary("   "))
    }

    @Test
    fun aLongSummaryIsCutAtASentence() {
        val long = (1..60).joinToString(" ") { "Sentence number $it is here." }
        val summary = assertNotNull(XRayAnswers.summary(long))
        assertTrue(summary.length <= XRayAnswers.MAX_SUMMARY_CHARS)
        assertTrue(summary.endsWith("."))
    }

    // The brain, with a fake model.

    @Test
    fun aGoodAnswerIsUsedAtOnce() = runTest {
        val model = FakeModel(good)
        val read = XRayAiBrain(model, noWait).read(chunk, emptyList())
        assertEquals(1, model.prompts.size)
        assertEquals(4, read.found.size)
    }

    @Test
    fun aBadAnswerIsAskedForOnceMore() = runTest {
        val model = FakeModel("not json", good)
        val read = XRayAiBrain(model, noWait).read(chunk, emptyList())
        assertEquals(2, model.prompts.size)
        assertEquals(4, read.found.size)
    }

    @Test
    fun twoBadAnswersReadThePieceThePlainWay() = runTest {
        val model = FakeModel("not json", "still not json")
        val read = XRayAiBrain(model, noWait).read(chunk, emptyList())
        assertEquals(2, model.prompts.size)
        // The plain finder's guesses: not sure, and no notes.
        assertTrue(read.found.any { it.name == "Mara" && !it.sure })
        assertTrue(read.notes.isEmpty())
    }

    @Test
    fun aFailedOrRefusedCallCountsAsABadAnswer() = runTest {
        val model = FakeModel(XRayModelException(XRayModelError.REFUSED), XRayModelException(XRayModelError.OTHER))
        val read = XRayAiBrain(model, noWait).read(chunk, emptyList())
        assertEquals(2, model.prompts.size)
        assertTrue(read.found.none { it.sure })
    }

    @Test
    fun aBusyModelIsWaitedFor() = runTest {
        val waits = mutableListOf<Long>()
        val model = FakeModel(XRayModelException(XRayModelError.BUSY), XRayModelException(XRayModelError.BUSY, retryAfterMs = 5_000), good)
        val read = XRayAiBrain(model) { waits += it }.read(chunk, emptyList())
        assertEquals(4, read.found.size)
        assertEquals(listOf(1_000L, 5_000L), waits)
    }

    @Test
    fun aModelOutOfItsAllowancePausesTheReading() = runTest {
        val paused = assertFailsWith<XRayBrainPaused> {
            XRayAiBrain(FakeModel(XRayModelException(XRayModelError.QUOTA)), noWait).read(chunk, emptyList())
        }
        assertEquals(XRayModelError.QUOTA, paused.reason)
    }

    @Test
    fun aModelRefusingTheBackgroundPausesTheReading() = runTest {
        val paused = assertFailsWith<XRayBrainPaused> {
            XRayAiBrain(FakeModel(XRayModelException(XRayModelError.BACKGROUND)), noWait).read(chunk, emptyList())
        }
        assertEquals(XRayModelError.BACKGROUND, paused.reason)
    }

    @Test
    fun aPieceTooLongIsReadInHalves() = runTest {
        val model = FakeModel(XRayModelException(XRayModelError.TOO_LONG), good, good, good, good)
        val read = XRayAiBrain(model, noWait).read(chunk, emptyList())
        // Cut at sentences, so two or three parts.
        assertTrue(model.prompts.size in 3..4)
        // Each half's prompt holds part of the passage.
        assertTrue(model.prompts.drop(1).all { it.second.length < model.prompts.first().second.length })
        assertTrue(read.found.any { it.name == "Mara" })
    }

    @Test
    fun aSummaryIsWrittenFromTheNotes() = runTest {
        val model = FakeModel("A caravan hand who likes to talk.")
        val summary = XRayAiBrain(model, noWait).summary("Tobin", XRayKind.PERSON, listOf(XRayNote(0, 4, "Talks a lot.")))
        assertEquals(XRaySummary.Text("A caravan hand who likes to talk."), summary)
        assertEquals(XRayTask.SUMMARY, model.prompts.single().first)
        assertTrue("Talks a lot." in model.prompts.single().second)
    }

    @Test
    fun noNotesMeansNotEnoughAndNoCall() = runTest {
        val model = FakeModel()
        assertEquals(
            XRaySummary.Failed(XRaySummaryProblem.NOT_ENOUGH),
            XRayAiBrain(model, noWait).summary("Tobin", XRayKind.PERSON, emptyList()),
        )
        assertTrue(model.prompts.isEmpty())
    }

    // issue #852 — a summary that can't be written says why.

    private val tobin = listOf(XRayNote(0, 4, "Talks a lot."), XRayNote(0, 9, "Has crossed to Kesh four times."))

    private suspend fun summaryWith(vararg answers: Any): Pair<XRaySummary, FakeModel> {
        val model = FakeModel(*answers)
        return assertNotNull(XRayAiBrain(model, noWait).summary("Tobin", XRayKind.PERSON, tobin)) to model
    }

    @Test
    fun aSummaryOutOfTheDailyAllowanceSaysSo() = runTest {
        assertEquals(XRaySummary.Failed(XRaySummaryProblem.DAILY_LIMIT), summaryWith(XRayModelException(XRayModelError.QUOTA)).first)
    }

    @Test
    fun eachModelErrorGivesItsReasonAfterOneCall() = runTest {
        for (error in XRayModelError.entries.filter { it != XRayModelError.BUSY && it != XRayModelError.TOO_LONG }) {
            val (summary, model) = summaryWith(XRayModelException(error))
            assertEquals(XRaySummary.Failed(XRaySummaryProblem.of(error)), summary, "$error")
            assertEquals(1, model.prompts.size, "$error")
        }
    }

    @Test
    fun aModelStillBusyAfterWaitingSaysBusy() = runTest {
        val busy = Array<Any>(5) { XRayModelException(XRayModelError.BUSY) }
        val (summary, model) = summaryWith(*busy)
        assertEquals(XRaySummary.Failed(XRaySummaryProblem.BUSY), summary)
        assertEquals(5, model.prompts.size)
    }

    @Test
    fun notesTooLongAreCutDownAndTriedAgain() = runTest {
        val (summary, model) = summaryWith(XRayModelException(XRayModelError.TOO_LONG), "A caravan hand.")
        assertEquals(XRaySummary.Text("A caravan hand."), summary)
        assertEquals(2, model.prompts.size)
    }

    @Test
    fun notesStillTooLongAfterCuttingSayTooMuch() = runTest {
        val tooLong = Array<Any>(3) { XRayModelException(XRayModelError.TOO_LONG) }
        val (summary, model) = summaryWith(*tooLong)
        assertEquals(XRaySummary.Failed(XRaySummaryProblem.TOO_MUCH), summary)
        assertEquals(3, model.prompts.size)
    }

    @Test
    fun anEmptyAnswerIsAskedForOnceMore() = runTest {
        assertEquals(XRaySummary.Text("A caravan hand."), summaryWith("  ", "A caravan hand.").first)
        val (summary, model) = summaryWith("", "\"\"")
        assertEquals(XRaySummary.Failed(XRaySummaryProblem.FAILED), summary)
        assertEquals(2, model.prompts.size)
    }

    @Test
    fun aModelThatThrowsSomethingElseFailsPlainly() = runTest {
        val model = object : XRayModel {
            override val id = "odd"
            override val contextTokens = 4_000
            override val maxOutputTokens = 256
            override suspend fun generate(task: XRayTask, instructions: String, prompt: String): String = error("out of memory")
        }
        assertEquals(XRaySummary.Failed(XRaySummaryProblem.FAILED), XRayAiBrain(model, noWait).summary("Tobin", XRayKind.PERSON, tobin))
    }

    @Test
    fun cancellingAReadCancelsTheModelsCallAndNothingElse() = runTest {
        val started = CompletableDeferred<Unit>()
        var fellBack = false
        val model = object : XRayModel {
            override val id = "slow"
            override val contextTokens = 4_000
            override val maxOutputTokens = 256
            override suspend fun generate(task: XRayTask, instructions: String, prompt: String): String {
                started.complete(Unit)
                awaitCancellation()
            }
        }
        val job = launch {
            XRayAiBrain(model, noWait).read(chunk, emptyList())
            fellBack = true
        }
        started.await()
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
        assertFalse(fellBack)
    }

    // Which brain.

    @Test
    fun withoutAModelThePlainBrainReads() {
        val brain = XRayBrains.pick(null)
        assertIs<XRayPlainBrain>(brain)
        assertFalse(brain.summaries)
    }

    @Test
    fun withAModelTheAiBrainReadsAndWritesSummaries() {
        val brain = XRayBrains.pick(FakeModel())
        assertIs<XRayAiBrain>(brain)
        assertTrue(brain.summaries)
        assertTrue(XRayBrains.isAi(brain.id))
        assertFalse(XRayBrains.isAi(XRayPlainBrain().id))
    }

    @Test
    fun aBookReadWithoutAiIsReadAgainWithAi() {
        val plain = XRayPlainBrain()
        val saved = XRaySaved(brain = plain.id, chunkChars = plain.chunkChars, book = "sig", names = listOf(XRayName("Mara")), finished = true)
        assertTrue(XRayBrains.fits(saved, plain, "sig"))
        assertFalse(XRayBrains.fits(saved, XRayAiBrain(FakeModel()), "sig"))
    }

    @Test
    fun aWholeBookReadWithAiIsKeptWhileTheAiIsAway() {
        val ai = XRayAiBrain(FakeModel())
        val finished = XRaySaved(brain = ai.id, chunkChars = ai.chunkChars, book = "sig", names = listOf(XRayName("Mara")), finished = true)
        assertTrue(XRayBrains.fits(finished, XRayPlainBrain(), "sig"))
        assertFalse(XRayBrains.fits(finished.copy(finished = false), XRayPlainBrain(), "sig"))
        assertFalse(XRayBrains.fits(finished, XRayPlainBrain(), "another edition"))
    }
}
