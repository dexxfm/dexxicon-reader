package net.dexxicon.reader.shared.reader.xray

import kotlin.coroutines.resume
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import net.dexxicon.reader.shared.appContainer
import net.dexxicon.reader.shared.epubChapterHrefs
import net.dexxicon.reader.shared.reader.epub.EpubReaderUiState
import net.dexxicon.reader.shared.reader.epub.hrefAndProgressionFromLocatorJson
import net.dexxicon.reader.shared.reader.lookup.lookUpSession
import net.dexxicon.reader.shared.reader.pdf.pageFromLocatorJson
import net.dexxicon.reader.shared.reader.pdf.PdfReaderUiState
import net.dexxicon.reader.shared.pdfChapterStarts
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.darwin.NSObjectProtocol

/**
 * issue #811 — X-Ray on iOS. Swift has the book's files and draws the underlines; the reading,
 * the card and the sheets are the same Kotlin Android uses. Swift calls these (`XRayBridgeKt`).
 */
private class XRaySession(val controller: XRayController, val scope: CoroutineScope, val observers: List<NSObjectProtocol>)

private var session: XRaySession? = null
private val current = MutableStateFlow<XRayController?>(null)

/** Part 4: a PDF's X-Ray while it's still finding out whether the PDF has text. */
private var opening: CoroutineScope? = null

/** The open book's X-Ray, for the reader's chrome. */
internal val xraySession: StateFlow<XRayController?> = current.asStateFlow()

/**
 * Starts X-Ray for the book that just opened (a reflowable EPUB; Swift doesn't call this for a
 * fixed-layout one). X-Ray stays off until it's turned on.
 *
 * [readResource] answers a file of the book as text (null when it can't), [applyMarks] draws the
 * underlines (the list replaces the last), and [goTo] goes to a Readium locator given as JSON.
 */
fun xrayOpenBook(
    serverId: String,
    bookId: String,
    title: String,
    readResource: (href: String, done: (String?) -> Unit) -> Unit,
    applyMarks: (List<XRayMark>) -> Unit,
    goTo: (String) -> Unit,
) {
    xrayCloseBook()
    val scope = MainScope()
    val controller = begin(scope, serverId, bookId, title, SwiftXRayText(readResource), underlines = true)
    controller.attachPage(XRayPage(goTo))
    scope.launch { controller.marks.collect { applyMarks(it) } }
    scope.launch {
        appContainer.epubReaderState.mapNotNull { it?.currentLocatorJson }.collect { json ->
            val (href, progression) = hrefAndProgressionFromLocatorJson(json)
            if (href != null) controller.atPlace(XRayPlace(href, progression ?: 0.0, pageFromLocatorJson(json), json))
        }
    }
    started(controller, scope)
}

/**
 * issue #811, part 4 — starts X-Ray for the PDF that just opened (after its chrome is up). It's
 * offered only when the PDF has text (not for scanned pages), so it looks first, and the X-Ray
 * button shows once it knows. [readPage] answers a page's text (1-based) from PDFKit, null when
 * it can't. The contents and the page come from the PDF reader's own state; X-Ray's jumps go to a page.
 */
fun xrayOpenPdf(
    serverId: String,
    bookId: String,
    title: String,
    pageCount: Int,
    readPage: (page: Int, done: (String?) -> Unit) -> Unit,
) {
    xrayCloseBook()
    val scope = MainScope()
    opening = scope
    scope.launch {
        val ready = appContainer.pdfReaderState.mapNotNull { it?.screenState as? PdfReaderUiState.Ready }.first()
        val starts = pdfChapterStarts.value
        val outline = ready.toc.mapIndexedNotNull { i, entry -> starts.getOrNull(i)?.let { page -> entry.title to page } }
        val text = XRayPdfText(pageCount, outline) { page ->
            suspendCancellableCoroutine { done -> readPage(page) { text -> if (done.isActive) done.resume(text) } }
        }
        if (!text.hasText()) return@launch
        opening = null
        val controller = begin(scope, serverId, bookId, title, text, underlines = false)
        controller.attachPage(
            XRayPage { json ->
                val page = pageFromLocatorJson(json) ?: return@XRayPage
                appContainer.pdfReaderActions?.goToPage?.invoke(page.coerceIn(1, maxOf(1, pageCount)))
            },
        )
        scope.launch {
            appContainer.pdfReaderState.mapNotNull { it?.currentLocatorJson }.collect { json ->
                pageFromLocatorJson(json)?.let { controller.atPage(it, json) }
            }
        }
        started(controller, scope)
    }
}

/** The book's X-Ray: Apple's own AI where the phone has it, else the downloaded model, else the plain way. */
private fun begin(
    scope: CoroutineScope,
    serverId: String,
    bookId: String,
    title: String,
    text: XRayBookText,
    underlines: Boolean,
): XRayController {
    val store = XRayStore(xrayDirectory(), Dispatchers.Default)
    // Apple's own AI where the phone has it (iOS 26, Apple Intelligence on), else the plain way.
    // Part 3: else the downloaded model (llama.cpp on Metal), on an iPhone with the memory for it.
    // #848: an iPhone that has Apple Intelligence but not ready (still downloading, or switched off)
    // waits for it, on the download pill, and is never offered the downloaded model.
    val setup = XRayLocalAi.setup(appleBuiltIn(scope))
    val brain = setup.brain
    val engine = XRayEngine(brain, text, store, serverId, bookId)
    val controller = XRayController(
        scope, engine, store, brain, title, setup.download, setup.noSummary, setup.onClose, underlines,
        builtInDownload = setup.builtInDownload,
    )
    scope.launch { lookUpSession.collect { controller.lookUp = it } }
    return controller
}

/** X-Ray is up for the open book: it follows the app on and off screen, and the chrome shows it. */
private fun started(controller: XRayController, scope: CoroutineScope) {
    val center = NSNotificationCenter.defaultCenter
    val observers = listOf(
        center.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, NSOperationQueue.mainQueue) { _ ->
            controller.foreground(false)
        },
        center.addObserverForName(UIApplicationWillEnterForegroundNotification, null, NSOperationQueue.mainQueue) { _ ->
            controller.foreground(true)
        },
    )
    session = XRaySession(controller, scope, observers)
    current.value = controller
}

/** An underline was tapped: [id] as Swift applied it, its "#generation" stamp taken off. */
fun xrayTapped(id: String) {
    session?.controller?.tapped(id.substringBefore('#'))
}

/** The book closed: X-Ray stops (and is off next time); what it found is kept. */
fun xrayCloseBook() {
    opening?.cancel()
    opening = null
    val closing = session ?: return
    session = null
    current.value = null
    closing.controller.close()
    closing.observers.forEach { NSNotificationCenter.defaultCenter.removeObserver(it) }
    closing.scope.cancel()
}

/** The underline's colour for Swift: the app's teal, lighter on a dark page. */
fun xrayUnderlineArgb(darkPage: Boolean): Int = XRayUnderline.argb(darkPage)

/**
 * The book's text through Swift: its files and pages from the positions Swift counted for the
 * scrub bar ([epubChapterHrefs]), its contents from the reader's own list, each file read by Swift.
 */
private class SwiftXRayText(private val readResource: (String, (String?) -> Unit) -> Unit) : XRayBookText {
    override suspend fun files(): List<XRayFile> {
        val positionHrefs = epubChapterHrefs.filterNotNull().first().second
        val files = mutableListOf<XRayFile>()
        positionHrefs.forEachIndexed { i, href ->
            val last = files.lastOrNull()
            if (last != null && last.href == href) {
                files[files.lastIndex] = last.copy(pages = last.pages + 1)
            } else {
                files += XRayFile(href = href, type = "", firstPage = i + 1, pages = 1)
            }
        }
        return files
    }

    override suspend fun contents(): List<XRayContentsEntry> {
        val tocHrefs = epubChapterHrefs.filterNotNull().first().first
        val toc = appContainer.epubReaderState
            .mapNotNull { (it?.screenState as? EpubReaderUiState.Ready)?.toc }
            .first()
        return toc.zip(tocHrefs) { entry, href -> XRayContentsEntry(entry.title, href) }
    }

    override suspend fun html(href: String): String? = suspendCancellableCoroutine { done ->
        readResource(href) { text -> if (done.isActive) done.resume(text) }
    }
}

/** Where X-Ray keeps what it found: with the app's files, but not in an iCloud backup (it can be read again). */
private fun xrayDirectory(): String = supportFolder("xray")

/** issue #811, part 3 — where the downloaded AI model is kept: Application Support, not backed up. */
internal fun xrayModelDirectory(): String = supportFolder("xray-model").also { directory ->
    // Debug builds: a test model to download instead (test-model.json in that folder), and the
    // built-in AI hidden (ignore-built-in-ai), to try the download on a simulator with Apple Intelligence.
    @OptIn(kotlin.experimental.ExperimentalNativeApi::class)
    if (kotlin.native.Platform.isDebugBinary) {
        XRayLocalAi.testSpec = XRayModelSpec.testFile(directory)
        XRayLocalAi.ignoreBuiltIn = NSFileManager.defaultManager.fileExistsAtPath("$directory/${XRayModelFiles.NO_BUILT_IN_MARK}")
        XRayLocalAi.summaryErrorFile = "$directory/${XRayModelFiles.SUMMARY_ERROR_MARK}"
    }
}

/**
 * Debug builds (#848): the Apple Intelligence code ([AppleAiStatus]) written in the model folder's
 * [XRayModelFiles.APPLE_AI_MARK], while that file is there; null otherwise (and always in release).
 */
internal fun appleAiOverride(): Int? {
    @OptIn(kotlin.experimental.ExperimentalNativeApi::class)
    if (!kotlin.native.Platform.isDebugBinary) return null
    val path = "${supportFolder("xray-model")}/${XRayModelFiles.APPLE_AI_MARK}".toPath()
    return runCatching { FileSystem.SYSTEM.read(path) { readUtf8() }.trim().toInt() }.getOrNull()
}

@OptIn(ExperimentalForeignApi::class)
private fun supportFolder(name: String): String {
    val files = NSFileManager.defaultManager
    val support = requireNotNull(files.URLsForDirectory(NSApplicationSupportDirectory, NSUserDomainMask).firstOrNull() as? NSURL)
    val path = requireNotNull(support.path) + "/" + name
    if (!files.fileExistsAtPath(path)) {
        files.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)
        NSURL.fileURLWithPath(path).setResourceValue(true, forKey = NSURLIsExcludedFromBackupKey, error = null)
    }
    return path
}
