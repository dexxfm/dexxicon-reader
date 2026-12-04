package net.dexxicon.reader.core.serverapi.browse

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.Serializable

/**
 * issue #495 — BookOrbit's read-along routes (server 3.0+), the ones its own web reader uses:
 *   GET /api/v1/epub/{bookId}/media-overlay?fileId=            → [BookOrbitMediaOverlayPlaylist]
 *   GET /api/v1/epub/{bookId}/media-overlay/file/{path}?fileId= → one audio file (Range requests)
 *   PUT /api/v1/reading-progress                               → the narration position
 *   GET /api/v1/books/files/{fileId}/audioless-epub/download    → the EPUB without its audio
 */
class BookOrbitReadAlongApi(private val client: HttpClient) {
    suspend fun mediaOverlay(url: String): BookOrbitMediaOverlayPlaylist = client.get(url).body()

    suspend fun saveProgress(url: String, body: BookOrbitProgressWrites) {
        client.put(url) {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
    }
}

/** `EpubMediaOverlayPlaylist` (server `packages/types/src/epub.ts`), the fields used here. */
@Serializable
data class BookOrbitMediaOverlayPlaylist(
    val durationSeconds: Double? = null,
    val items: List<BookOrbitMediaOverlayItem> = emptyList(),
    val sections: List<BookOrbitMediaOverlaySection> = emptyList(),
    /** Every file the narration uses: its audio (what "Book only" leaves out) and its SMIL. */
    val resources: List<BookOrbitMediaOverlayResource> = emptyList(),
)

@Serializable
data class BookOrbitMediaOverlayResource(
    val href: String,
    val mediaType: String? = null,
    val size: Long? = null,
)

@Serializable
data class BookOrbitMediaOverlayItem(
    val sectionIndex: Int = 0,
    val textHref: String,
    val textFragment: String? = null,
    val audioHref: String,
    val clipBeginSeconds: Double = 0.0,
    val clipEndSeconds: Double? = null,
)

@Serializable
data class BookOrbitMediaOverlaySection(
    val index: Int,
    val href: String,
    val label: String? = null,
    val startSeconds: Double = 0.0,
)

/** `ReadingProgressWriteRequest`: one or more positions to save. */
@Serializable
data class BookOrbitProgressWrites(val writes: List<BookOrbitProgressWrite>)

/** A `kind: "narration"` write moves the file's narration position and leaves its text one. */
@Serializable
data class BookOrbitProgressWrite(
    val fileId: Long,
    val kind: String,
    /** 0–100. */
    val percentage: Double,
    val narration: BookOrbitNarrationPosition? = null,
)

@Serializable
data class BookOrbitNarrationPosition(
    val seconds: Double? = null,
    val fragment: String? = null,
    val sectionIndex: Int? = null,
)
