package net.dexxicon.reader.core.serverapi.annotation

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class BookOrbitAnnotationTest {
    @Test
    fun readsNumericAnnotationIdsFromBookEndpoint() {
        val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }
        val response = json.decodeFromString<List<BookOrbitAnnotationDto>>(
            """[{"id":123,"bookId":42,"cfi":"epubcfi(/6/2!/4/2,/1:0,/1:4)","text":"text","color":"#4ADE80","style":"squiggly","note":"note"}]""",
        )
        assertEquals(123L, response.single().id)
        assertEquals("epubcfi(/6/2!/4/2,/1:0,/1:4)", response.single().cfi)
        assertEquals("note", response.single().note)
        assertEquals("squiggly", response.single().style)
    }
}
