package net.dexxicon.reader.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** issue #783 — CAWPILE's average, stars and kind, matching BookOrbit's own rules. */
class CawpileTest {

    @Test
    fun `the score is the mean rounded to one decimal, halves up`() {
        assertThat(Cawpile.score(listOf(8, 9, 8, 8, 9, 8, 9))).isEqualTo(8.4)
        assertThat(Cawpile.score(listOf(10, 10, 10, 10, 10, 10, 10))).isEqualTo(10.0)
        assertThat(Cawpile.score(listOf(1, 1, 1, 1, 1, 1, 1))).isEqualTo(1.0)
        // 32 / 7 = 4.571… → 4.6, which BookOrbit counts as three stars.
        assertThat(Cawpile.score(listOf(5, 5, 5, 5, 4, 4, 4))).isEqualTo(4.6)
        // 63 / 7 = 9.0 exactly.
        assertThat(Cawpile.score(listOf(9, 9, 9, 9, 9, 9, 9))).isEqualTo(9.0)
    }

    @Test
    fun `stars follow BookOrbit's bands`() {
        assertThat(Cawpile.stars(10.0)).isEqualTo(5)
        assertThat(Cawpile.stars(9.0)).isEqualTo(5)
        assertThat(Cawpile.stars(8.9)).isEqualTo(4)
        assertThat(Cawpile.stars(7.0)).isEqualTo(4)
        assertThat(Cawpile.stars(6.9)).isEqualTo(3)
        assertThat(Cawpile.stars(4.6)).isEqualTo(3)
        assertThat(Cawpile.stars(4.5)).isEqualTo(2)
        assertThat(Cawpile.stars(2.3)).isEqualTo(2)
        assertThat(Cawpile.stars(2.2)).isEqualTo(1)
        assertThat(Cawpile.stars(1.0)).isEqualTo(1)
    }

    @Test
    fun `a rating's stars come from its score`() {
        val rating = CawpileRating(CawpileKind.FICTION, listOf(8, 9, 8, 8, 9, 8, 9))
        assertThat(rating.score).isEqualTo(8.4)
        assertThat(rating.stars).isEqualTo(4)
    }

    @Test
    fun `a full set is seven whole scores from 1 to 10`() {
        assertThat(Cawpile.isComplete(listOf(1, 2, 3, 4, 5, 6, 10))).isTrue()
        assertThat(Cawpile.isComplete(listOf(1, 2, 3, 4, 5, 6, null))).isFalse()
        assertThat(Cawpile.isComplete(listOf(1, 2, 3, 4, 5, 6))).isFalse()
        assertThat(Cawpile.isComplete(listOf(0, 2, 3, 4, 5, 6, 7))).isFalse()
        assertThat(Cawpile.isComplete(listOf(11, 2, 3, 4, 5, 6, 7))).isFalse()
    }

    @Test
    fun `the score shows with one decimal`() {
        assertThat(Cawpile.format(8.4)).isEqualTo("8.4")
        assertThat(Cawpile.format(9.0)).isEqualTo("9.0")
        assertThat(Cawpile.format(10.0)).isEqualTo("10.0")
    }

    @Test
    fun `a non-fiction genre starts the book as non-fiction`() {
        assertThat(Cawpile.kindFromGenres(listOf("Biography"))).isEqualTo(CawpileKind.NONFICTION)
        assertThat(Cawpile.kindFromGenres(listOf("History", "Europe"))).isEqualTo(CawpileKind.NONFICTION)
        assertThat(Cawpile.kindFromGenres(listOf("Nonfiction"))).isEqualTo(CawpileKind.NONFICTION)
        assertThat(Cawpile.kindFromGenres(listOf("Non-Fiction"))).isEqualTo(CawpileKind.NONFICTION)
        assertThat(Cawpile.kindFromGenres(listOf("Self-Help"))).isEqualTo(CawpileKind.NONFICTION)
        assertThat(Cawpile.kindFromGenres(listOf("Popular Science"))).isEqualTo(CawpileKind.NONFICTION)
        assertThat(Cawpile.kindFromGenres(listOf("True Crime"))).isEqualTo(CawpileKind.NONFICTION)
    }

    @Test
    fun `fiction wins over a subject, and no genres means fiction`() {
        assertThat(Cawpile.kindFromGenres(emptyList())).isEqualTo(CawpileKind.FICTION)
        assertThat(Cawpile.kindFromGenres(listOf("Fantasy"))).isEqualTo(CawpileKind.FICTION)
        assertThat(Cawpile.kindFromGenres(listOf("Historical Fiction"))).isEqualTo(CawpileKind.FICTION)
        assertThat(Cawpile.kindFromGenres(listOf("Science Fiction"))).isEqualTo(CawpileKind.FICTION)
        assertThat(Cawpile.kindFromGenres(listOf("History", "Romance"))).isEqualTo(CawpileKind.FICTION)
        assertThat(Cawpile.kindFromGenres(listOf("Gothic", "Classics"))).isEqualTo(CawpileKind.FICTION)
    }
}
