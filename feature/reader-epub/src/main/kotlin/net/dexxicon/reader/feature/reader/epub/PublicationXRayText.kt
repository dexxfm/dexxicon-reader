package net.dexxicon.reader.feature.reader.epub

import kotlinx.coroutines.CancellationException
import net.dexxicon.reader.core.common.Logger
import net.dexxicon.reader.shared.reader.xray.XRayBookText
import net.dexxicon.reader.shared.reader.xray.XRayContentsEntry
import net.dexxicon.reader.shared.reader.xray.XRayFile
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.positionsByReadingOrder
import org.readium.r2.shared.util.Url

/** issue #811 — the open book's text for X-Ray: its files in reading order, with Readium's pages. */
internal class PublicationXRayText(private val publication: Publication) : XRayBookText {
    override suspend fun files(): List<XRayFile> {
        val groups = try {
            publication.positionsByReadingOrder()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "No positions for X-Ray: ${e.message}")
            emptyList()
        }
        return publication.readingOrder.mapIndexed { i, link ->
            val group = groups.getOrNull(i).orEmpty()
            XRayFile(
                href = link.url().toString(),
                type = link.mediaType?.toString().orEmpty(),
                firstPage = group.firstOrNull()?.locations?.position ?: 0,
                pages = group.size,
            )
        }
    }

    override suspend fun contents(): List<XRayContentsEntry> =
        flattenToc(publication).map { (href, title) -> XRayContentsEntry(title, href) }

    override suspend fun html(href: String): String? {
        val resource = Url(href)?.let(publication::get) ?: return null
        return try {
            resource.read().getOrNull()?.decodeToString()
        } finally {
            resource.close()
        }
    }

    private companion object {
        const val TAG = "XRay"
    }
}
