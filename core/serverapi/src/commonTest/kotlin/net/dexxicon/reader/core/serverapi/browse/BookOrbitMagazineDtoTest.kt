package net.dexxicon.reader.core.serverapi.browse

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

/** issue #784 — BookOrbit 3.13.0's issue, years and magazine shapes, decimals as strings or numbers. */
class BookOrbitMagazineDtoTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }

    @Test
    fun issueNumbersReadFromStringsOrNumbers() {
        val issue = json.decodeFromString(
            BookOrbitIssue.serializer(),
            """{"date":"2024-07-01","precision":"month","endDate":"2024-08-01","number":"27.0","numberEnd":28,"volume":null,"label":"Summer","special":true}""",
        )
        assertEquals("27.0", issue.number.decimalText())
        assertEquals("28", issue.numberEnd.decimalText())
        assertNull(issue.volume.decimalText())
        assertEquals("Summer", issue.label)
        assertTrue(issue.special)
    }

    @Test
    fun yearsAndUndated() {
        val years = json.decodeFromString(
            BookOrbitSeriesYears.serializer(),
            """{"years":[{"year":2025,"bookCount":3,"readCount":1,"specialCount":1,"covers":[{"bookId":9,"coverVersion":"a"}]}],"undated":{"bookCount":2}}""",
        )
        assertEquals(2025, years.years.single().year)
        assertEquals(9L, years.years.single().covers.single().bookId)
        assertEquals(2, years.undated?.bookCount)
    }

    @Test
    fun aBookCarriesItsIssueAndMemberships() {
        val book = json.decodeFromString(
            BookOrbitBook.serializer(),
            """{"id":5,"issue":{"date":"2025-03-01","precision":"month"},"seriesMemberships":[{"seriesId":7,"seriesName":"Field & Lantern","kind":"periodical"}]}""",
        )
        assertEquals("2025-03-01", book.issue?.date)
        assertEquals("periodical", book.seriesMemberships.single().kind)
    }
}
