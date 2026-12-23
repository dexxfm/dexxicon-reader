package net.dexxicon.reader.core.common

import kotlin.test.Test
import kotlin.test.assertEquals

/** issue #900 */
class AlphabeticalTest {
    private data class Book(val title: String, val series: String? = null)

    private fun sorted(vararg text: String) = text.toList().sortedWith(alphabeticalOrder())

    @Test
    fun accentedLettersStandWithTheirPlainOnes() {
        assertEquals(listOf("Dune", "Émile", "Emma", "Zola"), sorted("Zola", "Emma", "Émile", "Dune"))
        // The accent written as a character of its own, as some files have it.
        assertEquals(listOf("Dune", "E\u0301mile", "Emma", "Zola"), sorted("Zola", "Emma", "E\u0301mile", "Dune"))
    }

    @Test
    fun caseMakesNoDifference() {
        assertEquals(listOf("apple", "Banana", "cherry"), sorted("cherry", "Banana", "apple"))
    }

    @Test
    fun otherAlphabetsHaveTheirOwnOrderAfterLatin() {
        // By character code Ё comes before А.
        assertEquals(listOf("Zola", "Анна", "Ёлка", "Идиот"), sorted("Идиот", "Ёлка", "Zola", "Анна"))
    }

    @Test
    fun thingsWithoutATextComeLast() {
        val books = listOf(Book("a"), Book("b", "Émile"), Book("c", "Zola"), Book("d", "Dune"))
        assertEquals(listOf("d", "b", "c", "a"), books.sortedWith(alphabeticallyNullsLast { it.series }).map { it.title })
    }
}
