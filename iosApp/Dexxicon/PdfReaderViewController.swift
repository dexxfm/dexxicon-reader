import UIKit
import PDFKit
import ReadiumShared
import ReadiumStreamer
import ReadiumNavigator
import SharedKit

/// Backed by Apple's own PDFKit via Readium's `PDFNavigatorViewController` — no bundled native
/// PDF library needed at all.
///
/// Phase 3 of the shared-reader-chrome redesign (issue #183): this class now only owns what's
/// genuinely native — downloading/opening the publication, the real
/// `PDFNavigatorViewController`, and translating a portable `TocEntry`/page number into a real
/// `Locator`/`Link` jump. The chrome itself (top bar with title, bookmarks/TOC/display-settings
/// sheets, page-number bottom bar) is `:shared`'s `PdfReaderScreen`, embedded via
/// `MainViewControllerKt.PdfReaderViewController(...)` once the navigator is ready.
///
/// Simpler than `EpubReaderViewController`: no highlights/decorations (PDF has bookmarks only)
/// and no remote-resume banner —
/// `PdfProgressBridge.initialLocatorJson` already resolves the local-vs-server position before
/// this class ever sees it, so there's no separate `positions()` lookup to do here either.
///
/// `serverId`/`bookId`/`digestUrl` mirror `EpubReaderViewController`'s own reasoning — no iOS
/// reader recorded reading position before Phase 2 introduced this shape.
final class PdfReaderViewController: UIViewController {
    private let url: URL
    private let authHeader: String?
    private let serverId: String
    private let bookId: String
    private let digestUrl: String?

    private let loadingIndicator = UIActivityIndicatorView(style: .large)
    private var navigator: PDFNavigatorViewController?
    private var publication: Publication?
    /// Flattened table of contents — index in this array is the `TocEntry.ref` string the
    /// shared chrome hands back to `goToToc(_:)`, mirroring the EPUB reader's own `flatToc`.
    private var flatToc: [(depth: Int, link: Link)] = []
    private var tocEntries: [TocEntry] = []
    private var currentLocator: Locator?
    private var saveTask: Task<Void, Never>?
    /// issue #809 — the page to show when one page becomes two, or back.
    private let spreadKeeper = PdfSpreadKeeper()
    /// issue #805 — the Curl page turn, and the settings it goes by.
    private let curlTurner = PageCurlTurner()
    private var curlPreferences: DatastoreReaderDisplayPreferences?
    /// The settings last given to Readium, to lay the PDF out again for a new size (issue #809).
    private var pdfPreferences: PDFPreferences?
    private var spreadTask: Task<Void, Never>?
    /// issue #823 — holds settings back while Readium shows no page (opening, or laying out again).
    private let layoutGate = PdfLayoutGate()
    /// issue #811, part 4 — X-Ray reads the PDF's pages from a PDFKit copy of its own.
    private var xrayPages: PdfXRayPages?

    init(url: URL, authHeader: String?, serverId: String, bookId: String, digestUrl: String?) {
        self.url = url
        self.authHeader = authHeader
        self.serverId = serverId
        self.bookId = bookId
        self.digestUrl = digestUrl
        super.init(nibName: nil, bundle: nil)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) {
        fatalError("init(coder:) is not supported")
    }

    override func viewWillTransition(to size: CGSize, with coordinator: UIViewControllerTransitionCoordinator) {
        // issue #809 — a curl under way stops first: its stills are of the old layout.
        curlTurner.cancel()
        spreadKeeper.sizeWillChange()
        super.viewWillTransition(to: size, with: coordinator)
        coordinator.animate(alongsideTransition: nil) { [weak self] _ in self?.spreadKeeper.sizeDidChange() }
    }

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        // issue #811, part 4 — X-Ray (and its Look up sheet) stop with the reader; off next time.
        if isBeingDismissed || isMovingFromParent || navigationController?.isBeingDismissed == true {
            LookUpBridgeKt.lookUpCloseBook()
            XRayBridgeKt.xrayCloseBook()
            xrayPages = nil
        }
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .systemBackground

        loadingIndicator.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(loadingIndicator)
        NSLayoutConstraint.activate([
            loadingIndicator.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            loadingIndicator.centerYAnchor.constraint(equalTo: view.centerYAnchor),
        ])
        loadingIndicator.startAnimating()

        Task { await openPublication() }
    }

    @MainActor
    private func openPublication() async {
        // Same AbsoluteURL requirement as EpubReaderViewController — Foundation's URL doesn't
        // conform, so Readium's own types: FileURL for a downloaded PDF (issue #357; HTTPURL
        // rejects `file://`, so it never opened), HTTPURL for a remote one.
        let source: (any AbsoluteURL)?
        if url.isFileURL {
            source = FileURL(url: url)
        } else {
            source = HTTPURL(string: url.absoluteString)
        }
        guard let sourceURL = source else {
            showError("Couldn't open this PDF.")
            return
        }

        let httpClient = DefaultHTTPClient(
            additionalHeaders: authHeader.map { ["Authorization": $0] }
        )
        let assetRetriever = AssetRetriever(httpClient: httpClient)
        let publicationOpener = PublicationOpener(
            parser: DefaultPublicationParser(
                httpClient: httpClient,
                assetRetriever: assetRetriever,
                pdfFactory: DefaultPDFDocumentFactory()
            )
        )

        // issue #707 — the server's place is asked for while the file opens, not after.
        async let place = placeFromBridge()

        // A PDF is read whole before its first page shows, so it's fetched once and opened from
        // here (issue #707), as a book behind a Digest login already was (issue #329: its header
        // signs a single request).
        var openURL = sourceURL
        if !url.isFileURL {
            guard let local = try? await RemoteFileCache.download(url: url, authHeader: authHeader, extension: "pdf"),
                  let localURL = FileURL(url: local) else {
                showError("Couldn't open this PDF.")
                return
            }
            openURL = localURL
        }

        // issue #499 — told it's a PDF, rather than left to guess from the server's Content-Type
        // and the bytes. Guessing, a small ZIP answered for a PDF was opened as an archive, and
        // Readium 3.11.0's remote-ZIP setup underflows on a ZIP under 64 KB when memory is low
        // (always, on the simulator) and crashes. Now anything that isn't a PDF just fails to open.
        let pdf = Format(specifications: .pdf, mediaType: .pdf, fileExtension: "pdf")
        guard case let .success(asset) = await assetRetriever.retrieve(url: openURL, format: pdf) else {
            showError("Couldn't open this PDF.")
            return
        }

        guard case let .success(publication) = await publicationOpener.open(
            asset: asset,
            allowUserInteraction: true
        ) else {
            showError("Couldn't open this PDF.")
            return
        }
        self.publication = publication

        // issue #183: same flattened order as the EPUB reader's own — `manifest
        // .tableOfContents`, not `publication.tableOfContents` (Publication doesn't forward
        // that one property, confirmed against its real source).
        flatToc = Self.flatten(publication.manifest.tableOfContents)
        tocEntries = flatToc.enumerated().map { index, entry in
            TocEntry(depth: Int32(entry.depth), title: entry.link.title ?? entry.link.href, ref: String(index))
        }

        // issue #183: PdfProgressBridge already resolved the local-vs-server position (PDF has
        // no remote-resume banner, so there's nothing left for this class to decide) — just
        // parse whatever it hands back and open there.
        let initialJson = await place
        let initialLocator = initialJson.flatMap { try? Locator(jsonString: $0) }

        do {
            OpenBookTraceBridgeKt.openBookFileReady()
            let nav = try PDFNavigatorViewController(
                publication: publication,
                initialLocation: initialLocator,
                config: .init()
            )
            nav.delegate = self
            navigator = nav
            currentLocator = initialLocator
            embedChrome(nav)
            startXRay(file: openURL.url, publication: publication)
        } catch {
            NSLog("[PdfReader] PDFNavigatorViewController init threw: \(error)")
            showError("Couldn't open this PDF.")
        }
    }

    /// Where the book was left, as locator JSON (see `PdfProgressBridge`).
    private func placeFromBridge() async -> String? {
        await withCheckedContinuation { (continuation: CheckedContinuation<String?, Never>) in
            MainViewControllerKt.pdfProgressBridge().initialLocatorJson(
                serverId: serverId, bookId: bookId, digestUrl: digestUrl
            ) { json in
                continuation.resume(returning: json)
            }
        }
    }

    /// Wires this reader's own bridge (issue #183) and embeds `:shared`'s `PdfReaderScreen`
    /// (which itself embeds `navigator` via `UIKitViewController`) as this view controller's
    /// sole child — replacing the loading indicator.
    private func embedChrome(_ nav: PDFNavigatorViewController) {
        loadingIndicator.stopAnimating()
        loadingIndicator.removeFromSuperview()

        pushState()
        MainViewControllerKt.setPdfReaderActions(
            goToPage: { [weak self] page in self?.goToPage(Int(page.int32Value)) },
            goToLocatorJson: { [weak self] json in self?.goToLocatorJson(json) },
            goToToc: { [weak self] entry in self?.goToToc(entry) },
            submitPreferences: { [weak self] prefs in self?.submitPreferences(prefs) }
        )
        MainViewControllerKt.pdfReaderSetChapterStarts(
            starts: flatToc.map { Self.pageNumber(from: $0.link.href).map { String($0) } ?? "" }.joined(separator: ",")
        )

        let chrome = MainViewControllerKt.PdfReaderViewController(
            onBack: { [weak self] in self?.dismiss(animated: true) },
            navigatorViewController: nav,
            serverId: serverId,
            bookId: bookId,
            onFullscreenChange: { [weak self] fullscreen in
                guard let self else { return }
                FullScreenReaderPresentation.setFullscreen(fullscreen.boolValue, for: self)
            },
            curl: curlTurner.controller
        )
        setUpCurl(nav)
        addChild(chrome)
        chrome.view.frame = view.bounds
        chrome.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(chrome.view)
        chrome.didMove(toParent: self)
    }

    /// issue #811, part 4 — X-Ray for this PDF, offered once `:shared` has found text in it (not for
    /// scanned pages). Its pages are read from a PDFKit document of their own, off the main thread.
    private func startXRay(file: URL, publication: Publication) {
        let title = publication.metadata.title ?? ""
        LookUpBridgeKt.lookUpOpenBook(
            serverId: serverId, bookId: bookId, title: title, language: publication.metadata.language?.code.bcp47
        )
        let pages = PdfXRayPages(url: file)
        xrayPages = pages
        let pageCount = max(publication.metadata.numberOfPages ?? publication.readingOrder.count, 1)
        XRayBridgeKt.xrayOpenPdf(
            serverId: serverId,
            bookId: bookId,
            title: title,
            pageCount: Int32(pageCount),
            readPage: { page, done in pages.text(page: Int(page.int32Value)) { _ = done($0) } }
        )
    }

    /// Pushes the current screen/locator state — called once right after the navigator is
    /// ready, and again from `locationDidChange` on every position change.
    private func pushState() {
        let pageCount = max(publication?.metadata.numberOfPages ?? publication?.readingOrder.count ?? 1, 1)
        MainViewControllerKt.updatePdfReaderState(
            state: PdfReaderNativeState(
                screenState: PdfReaderUiStateReady(
                    title: publication?.metadata.title ?? "",
                    toc: tocEntries,
                    pageCount: Int32(pageCount),
                    currentTocRef: currentTocRef()
                ),
                currentLocatorJson: try? currentLocator?.jsonString()
            )
        )
    }

    /// issue #805 — Curl: a swipe on the page curls it over, when the PDF is paginated. Its pages
    /// don't turn on a tap here (as on Android), so it's swipes only.
    private func setUpCurl(_ nav: PDFNavigatorViewController) {
        curlTurner.isOn = { [weak self] in
            guard let prefs = self?.curlPreferences else { return false }
            return prefs.curls(reduceMotion: UIAccessibility.isReduceMotionEnabled) && !prefs.scroll
        }
        curlTurner.isRTL = { [weak nav] in nav?.settings.readingProgression == .rtl }
        // Two pages side by side: the right one turns over the spine between them.
        curlTurner.isSpread = { [weak nav] in nav.map { Self.curlPages(of: $0).count == 2 } ?? false }
        curlTurner.isSelecting = { [weak nav] in nav?.pdfView?.currentSelection != nil }
        curlTurner.isZoomed = { [weak nav] in
            guard let pdfView = nav?.pdfView else { return false }
            return pdfView.scaleFactor > pdfView.minScaleFactor * 1.01
        }
        curlTurner.move = { [weak self] readingForward in await self?.movePage(readingForward) ?? false }
        curlTurner.stillView = { [weak nav] in nav?.view }
        curlTurner.pageView = { [weak nav] in nav?.view }
        // issue #813 — the page turns from its own edges, not the grey round it.
        curlTurner.pageRect = { [weak nav] in
            guard let nav else { return nil }
            let pages = Self.curlPages(of: nav)
            guard let first = pages.first else { return nil }
            let rect = pages.dropFirst().reduce(first) { $0.union($1) }
            let spine = pages.count == 2 ? (pages[0].maxX + pages[1].minX) / 2 : nil
            return (rect, spine)
        }
        curlTurner.install(on: view)
        // issue #813 — the reader's bars give the PDF view more or less room, and Readium only fits
        // the page to it again when the page changes: the first curl after the bars hid would lay
        // the next page out bigger than the one turning over it. Fit it again as soon as the room
        // changes, with Readium's own fit (it does so when the visible pages change), unless the
        // reader has zoomed in.
        let watcher = CurlSizeWatcher(frame: nav.view.bounds)
        watcher.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        watcher.isUserInteractionEnabled = false
        watcher.resized = { [weak self, weak nav] in
            guard let self, let nav else { return }
            self.spreadFollowsSize(nav)
            guard let pdfView = nav.pdfView, self.curlTurner.isOn() else { return }
            guard pdfView.scaleFactor <= pdfView.minScaleFactor * 1.01 else { return }
            NotificationCenter.default.post(name: .PDFViewVisiblePagesChanged, object: pdfView)
        }
        nav.view.insertSubview(watcher, at: 0)
        curlTurner.refresh()
    }

    /// issue #809 — Readium picks one page or two (its Auto spread) from its view's size while the
    /// device turns, but the reader's chrome (Compose) gives that view its new size only afterwards:
    /// the PDF came out two pages in portrait and one in landscape, a turn behind. Once the view has
    /// its new size, a layout that doesn't fit it is made again, the page kept as for a turn.
    private func spreadFollowsSize(_ nav: PDFNavigatorViewController) {
        spreadTask?.cancel()
        spreadTask = Task { [weak self, weak nav] in
            // Readium's own layout for the turn, and the page the keeper picks for it, come first:
            // until Readium has laid out it has no position, and laying out again then would open the
            // PDF at its first page, or lose the page the keeper moves to.
            for _ in 0..<30 {
                try? await Task.sleep(nanoseconds: 100_000_000)
                guard !Task.isCancelled, let self, let nav else { return }
                if !self.spreadKeeper.isChanging, nav.currentLocation != nil { break }
            }
            guard !Task.isCancelled, let self, let nav, !self.spreadKeeper.isChanging, nav.currentLocation != nil
            else { return }
            self.layOutForSize(nav)
        }
    }

    private func layOutForSize(_ nav: PDFNavigatorViewController) {
        guard nav.settings.spread == .auto, let pdfView = nav.pdfView, let prefs = pdfPreferences else { return }
        let bounds = nav.view.bounds
        guard bounds.width > 0, bounds.height > 0 else { return }
        // As Readium decides: two pages when wider than tall, but never in a sideways scroll.
        let fitsTwo = bounds.width > bounds.height && !(nav.settings.scroll && pdfView.displayDirection != .vertical)
        let twoUp = pdfView.displayMode == .twoUp || pdfView.displayMode == .twoUpContinuous
        guard twoUp != fitsTwo else { return }
        spreadKeeper.sizeWillChange()
        nav.submitPreferences(prefs)
        spreadKeeper.sizeDidChange()
    }

    /// issue #813 — where the page (or the two pages of a spread, left to right) the PDF view shows
    /// lies in the navigator's view: PDFKit letterboxes a page whose shape isn't the screen's.
    private static func curlPages(of nav: PDFNavigatorViewController) -> [CGRect] {
        guard let pdfView = nav.pdfView else { return [] }
        let shown: [PDFPage]
        if pdfView.displayMode == .twoUp {
            shown = pdfView.visiblePages
        } else {
            shown = pdfView.currentPage.map { [$0] } ?? []
        }
        let bounds = nav.view.bounds
        let rects = shown
            .map { page in pdfView.convert(pdfView.convert(page.bounds(for: pdfView.displayBox), from: page), to: nav.view) }
            .filter { $0.width >= 1 && $0.height >= 1 && $0.intersects(bounds) }
            .sorted { $0.minX < $1.minX }
        return Array(rects.prefix(2))
    }

    /// issue #805 — a page on or back with no animation, under the curl.
    private func movePage(_ readingForward: Bool) async -> Bool {
        guard let navigator else { return false }
        if let pdfView = navigator.pdfView, let document = pdfView.document, let page = pdfView.currentPage {
            if pdfView.displayMode == .twoUp {
                // PDFKit knows how its spreads pair the pages.
                if readingForward, pdfView.canGoToNextPage {
                    pdfView.goToNextPage(nil)
                    return true
                }
                if !readingForward, pdfView.canGoToPreviousPage {
                    pdfView.goToPreviousPage(nil)
                    return true
                }
            } else {
                let index = document.index(for: page) + (readingForward ? 1 : -1)
                if index >= 0, index < document.pageCount, let target = document.page(at: index) {
                    pdfView.go(to: target)
                    return true
                }
            }
        }
        // A publication of several PDF files: the next or last one.
        return readingForward
            ? await navigator.goForward(options: NavigatorGoOptions())
            : await navigator.goBackward(options: NavigatorGoOptions())
    }

    private func currentTocRef() -> String? {
        guard let currentPage = currentLocator?.locations.position else { return nil }
        return flatToc.enumerated()
            .compactMap { index, entry -> (index: Int, page: Int)? in
                guard let page = Self.pageNumber(from: entry.link.href), page <= currentPage else { return nil }
                return (index, page)
            }
            .max { lhs, rhs in
                lhs.page == rhs.page ? lhs.index < rhs.index : lhs.page < rhs.page
            }
            .map { String($0.index) }
    }

    private static func pageNumber(from href: String) -> Int? {
        guard let fragment = href.split(separator: "#", maxSplits: 1).last,
              let page = fragment.split(separator: "&").first(where: { $0.hasPrefix("page=") }) else {
            return nil
        }
        return Int(page.dropFirst("page=".count))
    }

    /// The page slider (and a bookmark with an extractable page number) resolve to a plain
    /// page — build a locator against the publication's first reading-order resource, the
    /// same base Android's own `goToPage`/`goToBookmark` use for a single-resource PDF.
    private func goToPage(_ page: Int) {
        Task {
            var target = currentLocator
            if target == nil, let firstLink = publication?.readingOrder.first {
                target = await publication?.locate(firstLink)
            }
            target?.locations.position = page
            // Readium goes by a `page=` fragment before the position: the current page's would win.
            target?.locations.fragments = ["page=\(page)"]
            guard let target else { return }
            _ = await navigator?.go(to: target, options: .init())
        }
    }

    private func goToLocatorJson(_ json: String) {
        guard let locator = try? Locator(jsonString: json) else { return }
        Task { _ = await navigator?.go(to: locator, options: .init()) }
    }

    private func goToToc(_ entry: TocEntry) {
        guard let index = Int(entry.ref), flatToc.indices.contains(index) else { return }
        Task { _ = await navigator?.go(to: flatToc[index].link, options: .init()) }
    }

    /// The Swift-side equivalent of Android's `PdfPreferencesMapping.kt` — deliberately as
    /// narrow as that one: PDFKit/PDFium both only honour fit + scroll axis here, and the page
    /// background comes from the shared chrome's own `Scaffold` colour, not the engine.
    ///
    /// issue #823 — Readium lays the PDF out again for them at the page it shows, or at page 1 while
    /// it shows none: still opening the book (the settings arrive just as it does) or laying it out
    /// again. Until it shows a page they wait, for `locationDidChange` to hand them over.
    private func submitPreferences(_ prefs: DatastoreReaderDisplayPreferences) {
        curlPreferences = prefs
        curlTurner.refresh()
        let showing = navigator?.currentLocation != nil
        if let layout = layoutGate.offer(preferences: prefs, showing: showing) {
            give(layout)
        }
    }

    private func give(_ layout: PdfLayout) {
        let pdfPrefs = PDFPreferences(
            fit: layout.fitWidth ? .width : .page,
            scroll: layout.scroll,
            scrollAxis: layout.scroll ? .vertical : .horizontal
        )
        pdfPreferences = pdfPrefs
        navigator?.submitPreferences(pdfPrefs)
    }

    /// issue #823 — settings that waited for a page, once Readium shows one. Not from within
    /// `locationDidChange` itself: Readium reports page 1 there as it gives its view the document,
    /// before it goes to the page it opens at.
    private func giveHeldLayout() {
        guard layoutGate.holding else { return }
        Task { @MainActor [weak self] in
            guard let self, self.navigator?.currentLocation != nil, let layout = self.layoutGate.showing() else { return }
            self.give(layout)
        }
    }

    private func showError(_ message: String) {
        OpenBookTraceBridgeKt.openBookFailed()
        loadingIndicator.stopAnimating()
        loadingIndicator.removeFromSuperview()

        let label = UILabel()
        label.text = message
        label.textAlignment = .center
        label.numberOfLines = 0
        label.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(label)
        NSLayoutConstraint.activate([
            label.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            label.centerYAnchor.constraint(equalTo: view.centerYAnchor),
            label.leadingAnchor.constraint(greaterThanOrEqualTo: view.leadingAnchor, constant: 24),
            label.trailingAnchor.constraint(lessThanOrEqualTo: view.trailingAnchor, constant: -24),
        ])
    }

    private static func flatten(_ links: [Link], depth: Int = 0) -> [(depth: Int, link: Link)] {
        links.flatMap { link in [(depth, link)] + flatten(link.children, depth: depth + 1) }
    }
}

extension PdfReaderViewController {
    /// Presents the reader full-screen, dismissed by the standard edge-swipe gesture (issue
    /// #176). `hidesNavigationBar: true` (issue #183) — the shared chrome draws its own
    /// `BackPill` as part of its Compose content, same reason the EPUB/player screens pass it.
    static func presentable(url: URL, authHeader: String?, serverId: String, bookId: String, digestUrl: String?) -> UIViewController {
        let reader = PdfReaderViewController(
            url: url, authHeader: authHeader, serverId: serverId, bookId: bookId, digestUrl: digestUrl
        )
        return FullScreenReaderPresentation.wrap(reader, hidesNavigationBar: true)
    }
}

extension PdfReaderViewController: PDFNavigatorDelegate {
    func navigator(_ navigator: VisualNavigator, didTapAt point: CGPoint) {
        let width = navigator.view.bounds.width
        guard width > 0,
              MainViewControllerKt.epubTapDirection(position: Float(point.x / width), turnsPages: true) == "center"
        else { return }
        MainViewControllerKt.pdfReaderToggleChrome()
    }

    /// Pushes the new position into the shared chrome and schedules a debounced (~1s, same
    /// cadence as Android's `locatorUpdates.debounce(1_000)`) save via `PdfProgressBridge`.
    func navigator(_ navigator: Navigator, locationDidChange locator: Locator) {
        OpenBookTraceBridgeKt.openBookFirstPage()
        currentLocator = locator
        pushState()
        if let page = spreadKeeper.locationChanged() {
            goToPage(page)
        }
        giveHeldLayout()

        saveTask?.cancel()
        saveTask = Task { [serverId, bookId] in
            try? await Task.sleep(nanoseconds: 1_000_000_000)
            guard !Task.isCancelled, let json = try? locator.jsonString() else { return }
            MainViewControllerKt.pdfProgressBridge().save(
                serverId: serverId,
                bookId: bookId,
                locatorJson: json,
                percent: locator.locations.totalProgression.map { KotlinDouble(double: $0) }
            )
        }
    }

    func navigator(_ navigator: PDFNavigatorViewController, setupPDFView view: PDFDocumentView) {
        spreadKeeper.setUp(view)
    }

    /// `NavigatorDelegate`'s one method with no default implementation. Non-fatal — nothing to
    /// surface yet in this reader.
    func navigator(_ navigator: Navigator, presentError error: NavigatorError) {}
}

/// issue #813 — tells when its superview (the PDF navigator's view) changes size; issue #809 uses it
/// to lay the PDF out again once the device has turned.
private final class CurlSizeWatcher: UIView {
    var resized: () -> Void = {}
    private var lastSize = CGSize.zero

    override func layoutSubviews() {
        super.layoutSubviews()
        guard bounds.size != lastSize else { return }
        let first = lastSize == .zero
        lastSize = bounds.size
        if !first { resized() }
    }
}

/// issue #811, part 4 — a PDF's page text for X-Ray: PDFKit's `PDFPage.string`, from a document
/// opened on its own queue (not the one on screen), answered on the main thread.
private final class PdfXRayPages {
    private let url: URL
    private let queue = DispatchQueue(label: "net.dexxicon.xray.pdf", qos: .utility)
    private var document: PDFKit.PDFDocument?
    private var opened = false

    init(url: URL) {
        self.url = url
    }

    func text(page: Int, done: @escaping (String?) -> Void) {
        queue.async { [self] in
            if !opened {
                opened = true
                document = PDFKit.PDFDocument(url: url)
            }
            let text = document?.page(at: page - 1)?.string
            DispatchQueue.main.async { done(text) }
        }
    }
}
