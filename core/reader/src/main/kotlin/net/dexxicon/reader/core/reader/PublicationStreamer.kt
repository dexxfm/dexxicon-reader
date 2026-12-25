package net.dexxicon.reader.core.reader

import org.readium.r2.shared.util.http.HttpContainer
import org.readium.r2.shared.publication.Metadata
import org.readium.r2.shared.publication.Manifest
import org.readium.r2.shared.publication.LocalizedString
import org.readium.r2.shared.publication.Link
import net.dexxicon.reader.core.model.PageStreamInfo
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import net.dexxicon.reader.core.common.DexxiconDispatcher
import net.dexxicon.reader.core.common.DexxiconError
import net.dexxicon.reader.core.common.Dispatcher
import net.dexxicon.reader.core.common.Outcome
import net.dexxicon.reader.core.common.ebook.ChapterRepair
import net.dexxicon.reader.core.model.epubCoverAlone
import org.readium.r2.shared.publication.Layout
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.resource.TransformingContainer
import org.readium.r2.shared.util.resource.map
import org.readium.r2.shared.publication.services.PerResourcePositionsService
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.asset.Asset
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.http.HttpClient
import org.readium.r2.shared.util.mediatype.MediaType
import org.readium.adapter.pdfium.document.PdfiumDocumentFactory
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.DefaultPublicationParser
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.readium.r2.shared.util.RelativeUrl
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.data.Container
import org.readium.r2.shared.util.data.ReadError
import org.readium.r2.shared.util.resource.InMemoryResource
import org.readium.r2.shared.util.resource.Resource
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Opens a Readium [Publication] from a remote URL (streamed via the shared authenticated
 * OkHttp client — no full download) or from an already-downloaded local file. Shared by
 * every in-app reader (EPUB, comic, PDF…).
 */
@Singleton
class PublicationStreamer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val httpClient: HttpClient,
    @Dispatcher(DexxiconDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val assetRetriever = AssetRetriever(context.contentResolver, httpClient)

    private val publicationOpener = PublicationOpener(
        publicationParser = DefaultPublicationParser(
            context = context,
            httpClient = httpClient,
            assetRetriever = assetRetriever,
            pdfFactory = PdfiumDocumentFactory(context),
        ),
    )

    suspend fun open(
        url: String,
        mediaType: MediaType,
        onCreatePublication: Publication.Builder.() -> Unit = {},
    ): Outcome<Publication> = withContext(io) {
        val absolute = AbsoluteUrl(url)
            ?: return@withContext Outcome.Failure(DexxiconError.Parse("This book has an invalid address"))
        val asset = assetRetriever.retrieve(absolute, mediaType).getOrNull()
            ?: return@withContext Outcome.Failure(
                DexxiconError.Network("Couldn't open the book file on the server"),
            )
        openAsset(asset, onCreatePublication)
    }

    suspend fun open(
        file: File,
        mediaType: MediaType,
        onCreatePublication: Publication.Builder.() -> Unit = {},
    ): Outcome<Publication> = withContext(io) {
        val asset = assetRetriever.retrieve(file, mediaType).getOrNull()
            ?: return@withContext Outcome.Failure(
                DexxiconError.Parse("Couldn't read the downloaded file"),
            )
        openAsset(asset, onCreatePublication)
    }

    /**
     * issue #349 — a comic served page by page (a Kavita chapter made of several files): a
     * publication whose reading order is the page images themselves, each fetched over HTTP as
     * the reader reaches it.
     */
    fun openPages(stream: PageStreamInfo, title: String): Outcome<Publication> {
        val urls = (0 until stream.count).map { index ->
            AbsoluteUrl(stream.pageUrl(index))
                ?: return Outcome.Failure(DexxiconError.Parse("This comic has an invalid page address"))
        }
        val imageType = MediaType(stream.mediaType) ?: MediaType.JPEG
        val manifest = Manifest(
            metadata = Metadata(localizedTitle = LocalizedString(title)),
            readingOrder = urls.map { Link(href = it, mediaType = imageType) },
        )
        val container = HttpContainer(baseUrl = null, entries = urls.toSet(), client = httpClient)
        // One position per page, as the CBZ parser gives an archive: the reader's locators then
        // carry the page and the share read, which is what progress sync goes by.
        val services = Publication.ServicesBuilder(positions = PerResourcePositionsService.createFactory(imageType))
        return Outcome.Success(Publication(manifest, container, services))
    }

    /**
     * issue #923 — a CBR, read page by page. Its pages come in the order Readium gives a CBZ's and
     * under the same addresses, so places saved when CBRs were repacked as CBZs still fit. (Readium
     * itself would first read every page through, to see what kind of image it is.)
     */
    internal fun openRar(comic: RarComic): Outcome<Publication> {
        val container = RarContainer(comic, io)
        val pages = container.entries
            .filterNot { it.filename?.startsWith(".") == true }
            .sortedBy { it.toString() }
            .map { Link(href = it, mediaType = imageType(it.extension?.value)) }
        if (pages.isEmpty()) return Outcome.Failure(DexxiconError.Parse("This comic has no pages the app can show"))
        val manifest = Manifest(metadata = Metadata(conformsTo = setOf(Publication.Profile.DIVINA)), readingOrder = pages)
        val services = Publication.ServicesBuilder(positions = PerResourcePositionsService.createFactory(MediaType("image/*")!!))
        return Outcome.Success(Publication(manifest, container, services))
    }

    private fun imageType(extension: String?): MediaType? = when (extension?.lowercase()) {
        "jpg", "jpeg" -> MediaType.JPEG
        "png" -> MediaType.PNG
        "gif" -> MediaType.GIF
        "webp" -> MediaType.WEBP
        "bmp" -> MediaType.BMP
        "avif" -> MediaType.AVIF
        "jxl" -> MediaType.JXL
        else -> null
    }

    private suspend fun openAsset(
        asset: Asset,
        onCreatePublication: Publication.Builder.() -> Unit,
    ): Outcome<Publication> =
        publicationOpener.open(
            asset,
            allowUserInteraction = false,
            onCreatePublication = {
                repairChapters()
                coverAlone()
                onCreatePublication()
            },
        ).fold(
            onSuccess = { Outcome.Success(it) },
            onFailure = { Outcome.Failure(DexxiconError.Parse(it.message)) },
        )
}

/** The pages of [comic] as Readium's resources. */
private class RarContainer(private val comic: RarComic, private val io: CoroutineDispatcher) : Container<Resource> {
    /** Pages are unpacked one at a time. */
    private val turn = Mutex()

    override val entries: Set<Url> = comic.paths.mapNotNullTo(LinkedHashSet(), Url::fromDecodedPath)

    override fun get(url: Url): Resource? {
        val path = (url as? RelativeUrl)?.path?.takeIf { it in comic.paths } ?: return null
        return InMemoryResource(sourceUrl = null, properties = Resource.Properties()) {
            withContext(io) {
                turn.withLock {
                    try {
                        comic.page(path)?.let { Try.success(it) } ?: Try.failure(ReadError.Decoding("No page at $path"))
                    } catch (e: Exception) {
                        Try.failure(ReadError.Decoding(e))
                    }
                }
            }
        }
    }

    override fun close() = comic.close()
}

/**
 * issue #889: a chapter that isn't well-formed XML shows the web view's red error box instead of
 * its text, so every XHTML file goes through [ChapterRepair], which leaves a good one alone. It
 * runs only when a file is read: a book's page count comes from the archive, not from here. Files
 * the book declares as `text/html` are read as HTML, which forgives anything.
 */
internal fun Publication.Builder.repairChapters() {
    val chapters = (manifest.readingOrder + manifest.resources)
        .filter { it.mediaType?.matches(MediaType.XHTML) == true }
        .mapTo(HashSet()) { it.url().normalize() }
    if (chapters.isEmpty()) return
    container = TransformingContainer(container) { url, resource ->
        if (url.removeFragment().normalize() !in chapters) return@TransformingContainer resource
        resource.map { bytes -> Try.success(ChapterRepair.repair(bytes) ?: bytes) }
    }
}

/**
 * issue #467: a reflowable EPUB's cover page keeps to one column, so two-page mode shows it
 * alone and centred rather than in the left half of a spread (see [epubCoverAlone]). Readium
 * already gives a fixed-layout book's cover a spread of its own.
 */
internal fun Publication.Builder.coverAlone() {
    if (manifest.metadata.layout == Layout.FIXED) return
    val cover = manifest.readingOrder.firstOrNull()?.takeIf { it.mediaType?.isHtml == true } ?: return
    val coverUrl = cover.url()
    container = TransformingContainer(container) { url, resource ->
        if (!url.isEquivalent(coverUrl)) return@TransformingContainer resource
        resource.map { bytes -> Try.success(epubCoverAlone(bytes.decodeToString())?.encodeToByteArray() ?: bytes) }
    }
}
