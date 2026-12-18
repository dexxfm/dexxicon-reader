package net.dexxicon.reader.shared.cawpile

import net.dexxicon.reader.core.model.Cawpile
import net.dexxicon.reader.core.model.CawpileKind

/** issue #783 — one of the seven counts: its letter, name and question (BookOrbit's own words). */
data class CawpileSlot(val letter: Char, val name: String, val hint: String)

/** issue #783 — the words on the CAWPILE screens, as BookOrbit's website has them. */
object CawpileTexts {
    const val TITLE = "Rate with CAWPILE"
    const val KIND_LABEL = "Kind of book"
    const val SCORE_ALL = "Score all seven to save."
    const val REMOVE = "Remove CAWPILE scores"
    const val CARD_TITLE = "YOUR CAWPILE SCORES"
    const val DETAIL_HINT = "Score it on seven counts out of 10, and %s sets the stars."
    const val SWITCH_TITLE = "Rate with CAWPILE"
    const val SWITCH_NOTE = "Score a book on seven counts out of 10 and let BookOrbit set the stars. Turning it off keeps saved scores."
    /** issue #802 — the button under the stars on every screen that rates a book. */
    const val BUTTON = "Rate with CAWPILE"

    private val FICTION = listOf(
        CawpileSlot('C', "Characters", "Did the people feel real?"),
        CawpileSlot('A', "Atmosphere", "Could you see and feel the setting?"),
        CawpileSlot('W', "Writing", "Did the prose work for you?"),
        CawpileSlot('P', "Plot", "Did the story hold together and move?"),
        CawpileSlot('I', "Intrigue", "Did you want to keep reading?"),
        CawpileSlot('L', "Logic", "Did the world and its people make sense?"),
        CawpileSlot('E', "Enjoyment", "How much did you enjoy it?"),
    )

    private val NON_FICTION = listOf(
        CawpileSlot('C', "Credibility", "Was it well researched and sourced?"),
        CawpileSlot('A', "Authenticity", "Did it say something of its own?"),
        CawpileSlot('W', "Writing", "Did the prose work for you?"),
        CawpileSlot('P', "Personal impact", "Did it change how you think or act?"),
        CawpileSlot('I', "Intrigue", "Did you want to keep reading?"),
        CawpileSlot('L', "Logic", "Was it clear and well argued?"),
        CawpileSlot('E', "Enjoyment", "How much did you enjoy it?"),
    )

    fun slots(kind: CawpileKind): List<CawpileSlot> = if (kind == CawpileKind.NONFICTION) NON_FICTION else FICTION

    fun kindName(kind: CawpileKind): String = if (kind == CawpileKind.NONFICTION) "Non-fiction" else "Fiction"

    /** The menu's second line for each kind. */
    fun kindNote(kind: CawpileKind): String =
        if (kind == CawpileKind.NONFICTION) "Credibility, authenticity, personal impact…" else "Characters, atmosphere, plot…"

    /** "4 of 7 scored". */
    fun progress(scores: List<Int?>): String = "${scores.count { it != null }} of ${Cawpile.SLOTS} scored"

    /** The chip beside the stars, and what a screen reader says for it. */
    fun chip(score: Double): String = "CAWPILE ${Cawpile.format(score)}"
    fun chipDescription(score: Double): String = "CAWPILE score ${Cawpile.format(score)} out of 10. Change it"

    /** "Sets 4 stars". */
    fun starsLine(stars: Int): String = "Sets $stars star${if (stars == 1) "" else "s"}"
}
