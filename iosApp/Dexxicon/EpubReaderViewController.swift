import UIKit
import ReadiumShared
import ReadiumStreamer
import ReadiumNavigator
import SharedKit

private struct DownloadedFont: Decodable {
    struct Face: Decodable {
        let path: String
        let style: String
        let weightMin: Int
        let weightMax: Int
    }
    let id: String
    let faces: [Face]
}

/// Real Readium Swift Toolkit EPUB reader (issue #101, following #99's plumbing) — also the
/// reader for MOBI/AZW3/FB2, which open as an EPUB the app makes from them (issue #620,
/// `ConvertedBooks` in shared Kotlin).
///
/// Phase 2 of the shared-reader-chrome redesign (issue #183): this class now only owns what's
/// genuinely native — downloading/opening the publication, the real `EPUBNavigatorViewController`,
/// decoration rendering, edge-tap + centre-tap (chrome toggle), the text-selection "Highlight"
/// menu item, and translating a portable `TocEntry`/`Bookmark`/`Highlight` into a real
/// `Locator`/`Link` jump. The chrome itself (top bar, TOC/bookmarks/highlights/display-settings
/// sheets) is `:shared`'s `EpubReaderScreen`, embedded via `MainViewControllerKt
/// .EpubReaderViewController(...)` once the navigator is ready — see `embedChrome(_:toc:)`.
///
/// Comics (CBZ/CBR) do **not** go through this class (issue #179) — see `ComicPagerViewController`.
///
/// Opens `url` — already an absolute, resolved acquisition URL — with `authHeader` — already
/// resolved by `:shared`'s `AppContainer.authHeaderProvider` — attached to every request.
///
/// `serverId`/`bookId` (issue #183) let this reader save/restore reading position and record
/// bookmarks/highlights against the same portable repositories Android already shares — no iOS
/// reader recorded any of this before this change. `digestUrl` is the acquisition URL, doubling
/// as the same "remote file reference" Android's readers keep even when reading a local copy.
final class EpubReaderViewController: UIViewController {
    private let url: URL
    private let authHeader: String?
    /// issue #613 — "Instant": a page turn without the slide. Set from the reader preferences.
    private var turnsInstantly = false
    /// issue #699 — "Tap edges to turn pages", for taps on the text as well as in the margins.
    private var tapTurnsPages = true
    /// issue #805 — the Curl page turn, and the settings it goes by.
    private let curlTurner = PageCurlTurner()
    private var curlPreferences: DatastoreReaderDisplayPreferences?
    private var curlTwoColumns = false
    /// The margins the navigator's view sits inside.
    private var pageMargins: (left: CGFloat, right: CGFloat) = (0, 0)
    private let serverId: String
    private let bookId: String
    private let digestUrl: String?

    private let loadingIndicator = UIActivityIndicatorView(style: .large)
    private var navigator: EPUBNavigatorViewController?
    private var publication: Publication?
    /// issue #529 — the book couldn't be opened: narration stops waiting for it.
    private var openFailed = false
    private var downloadedFonts: [DownloadedFont] = []
    private var verticalText = false
    /// Flattened table of contents — index in this array is the `TocEntry.ref` string the
    /// shared chrome hands back to `goToToc(_:)`, mirroring Android's own `flatToc` local.
    private var flatToc: [(depth: Int, link: Link)] = []
    private var remoteResumeLocator: Locator?
    private var currentLocator: Locator?
    private var currentLocatorJson: String?
    /// issue #809 — the page to show when one page becomes two, or back.
    private let spreadKeeper = EpubSpreadKeeper()
    private var tocEntries: [TocEntry] = []
    private var remoteResumePercentValue: Double?
    /// issue #462: "Jumping from A% to B% due to position sync." — the shared chrome shows it.
    private var syncNoticeValue: String?
    private var saveTask: Task<Void, Never>?
    private var chapterBarTask: Task<Void, Never>?
    private var lastPageTask: Task<Void, Never>?
    private var chapterPositionsTask: Task<Void, Never>?
    private var chapterBarsEnabled = false
    private var captureBookOrbitPosition = false
    private var positionPackage: (path: String, xml: String)?
    private var positionChapter: (href: String, xml: String)?
    /// issue #279: whether the page is dark (highlights then use `.strongHighlight`), and the
    /// last highlights applied, to re-apply them when the theme changes.
    private var darkPage = false
    private var lastHighlights: [ModelHighlight] = []
    /// issue #278: bumped on every `applyDecorations`, and part of each decoration's id — see
    /// there. `decoratedHref` is the resource the highlights were last re-applied for.
    private var decorationGeneration = 0
    /// issue #495 — the book's narration: its player, the sentence last marked (marked again
    /// when a new resource shows, as for highlights in #278), and a generation for its marks.
    private var readAlongPlayer: ReadAlongAudioPlayer?
    private var narratedSentence: (href: String, fragment: String, underline: Bool)?
    private var readAlongGeneration = 0
    // issue #611 — the phone's voice reading this book aloud.
    private var readAloudSpeaker: ReadAloudSpeaker?
    private var readAloudGeneration = 0
    /// issue #870 — Read Along (AI): the paired audiobook's player, its sound for the listening
    /// model, and a generation for its marks.
    private var readAlongAiPlayer: ReadAlongAudioPlayer?
    private var readAlongAiSound: ReadAlongAiSound?
    private var readAlongAiGeneration = 0
    /// issue #811 — X-Ray's underlines on the page, re-applied (as highlights, #278) when a new
    /// resource shows or the page turns dark, and a generation for their ids.
    private var xrayMarks: [XRayMark] = []
    private var xrayGeneration = 0
    private var decoratedHref: String?
    /// issue #619 — with "Look up a word as soon as it's selected" on: the wait for the selection
    /// to settle, and the one the sheet last came up for, so closing it doesn't bring it back.
    private var lookUpTask: Task<Void, Never>?
    fileprivate var lookedUpSelection: Locator?

    /// issue #620 — the book file's own format: a MOBI, AZW3 or FB2 opens as an EPUB made from it.
    private let format: ModelContentFormat

    /// issue #620 — whether the file is converted to an EPUB before it opens.
    private var isConverted: Bool { format.needsConversion }

    init(url: URL, authHeader: String?, serverId: String, bookId: String, digestUrl: String?, format: ModelContentFormat) {
        self.url = url
        self.authHeader = authHeader
        self.serverId = serverId
        self.bookId = bookId
        self.digestUrl = digestUrl
        self.format = format
        super.init(nibName: nil, bundle: nil)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) {
        fatalError("init(coder:) is not supported")
    }

    override func viewWillTransition(to size: CGSize, with coordinator: UIViewControllerTransitionCoordinator) {
        // issue #809 — a curl under way stops: its stills are of the old layout, and the new one
        // places the page (EpubSpreadKeeper).
        curlTurner.cancel()
        super.viewWillTransition(to: size, with: coordinator)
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

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        // issue #495 — narration stops with the reader.
        if isBeingDismissed || isMovingFromParent || navigationController?.isBeingDismissed == true {
            chapterBarTask?.cancel()
            lastPageTask?.cancel()
            chapterPositionsTask?.cancel()
            ReadAlongBridgeKt.readAlongClose()
            lookUpTask?.cancel()
            LookUpBridgeKt.lookUpCloseBook()
            // issue #811 — X-Ray stops with the reader, and is off next time.
            XRayBridgeKt.xrayCloseBook()
            readAlongPlayer = nil
            ReadAloudBridgeKt.readAloudCloseReader()
            ReadAloudBridgeKt.readAloudSetReadAlongHere(start: nil)
            // issue #870 — and Read Along (AI).
            ReadAlongAiBridgeKt.readAlongAiClose()
            readAlongAiPlayer = nil
            readAlongAiSound?.close()
            readAlongAiSound = nil
            readAloudSpeaker?.stopNow()
            readAloudSpeaker = nil
        }
    }

    @MainActor
    private func openPublication() async {
        let fontResult = await withCheckedContinuation { (continuation: CheckedContinuation<(String?, String?), Never>) in
            MainViewControllerKt.loadEpubFonts { json, error in
                continuation.resume(returning: (json, error))
            }
        }
        // PR #374 — downloaded fonts are extras: if they can't be read, open the book with its
        // own fonts rather than not at all (Settings › Fonts offers the reset).
        if let error = fontResult.1 {
            NSLog("[EpubReader] Downloaded fonts unavailable: \(error)")
        }
        if let data = fontResult.0?.data(using: .utf8),
           let fonts = try? JSONDecoder().decode([DownloadedFont].self, from: data) {
            downloadedFonts = fonts
        } else {
            NSLog("[EpubReader] Invalid downloaded font metadata")
            downloadedFonts = []
        }
        // issue #495 — whether the book has narration, found while the book downloads. issue #707 —
        // a downloaded book only waits for the answer if "Read along" was tapped: otherwise it
        // opens at once, and narration is offered when the server has answered.
        let waitsForNarration = !url.isFileURL
            || OpenBookTraceBridgeKt.readAlongRequested(serverId: serverId, bookId: bookId)
        let narrationTask = Task { @MainActor in await self.prepareReadAlong() }
        // issue #707 — the server's place is asked for while the book opens, not after.
        async let place = startFromBridge()
        // issue #170/#171: EPUB (and the EPUB made from a MOBI/AZW3/FB2, #620) is a ZIP
        // container, and Readium Swift Toolkit 3.11.0's ZIP-over-HTTP range streaming requests
        // a fixed ~6 MiB look-ahead window without ever clamping it to the file's real length —
        // see RemoteFileCache's doc comment for the confirmed root cause. Downloading the whole
        // file up front sidesteps ranged reads entirely.
        guard let fetchedURL = try? await RemoteFileCache.download(
            url: url, authHeader: authHeader, extension: isConverted ? format.name.lowercased() : "epub"
        ) else {
            showError("Couldn't open this book.")
            return
        }
        // issue #620 — a MOBI, AZW3 or FB2 opens as an EPUB made from it, next to the file.
        var localURL = fetchedURL
        if isConverted {
            let converted = await withCheckedContinuation { (continuation: CheckedContinuation<(String?, String?), Never>) in
                EbookConversionBridgeKt.convertEbookForReader(path: fetchedURL.path) { path, error in
                    continuation.resume(returning: (path, error))
                }
            }
            guard let path = converted.0 else {
                showError(converted.1 ?? "Couldn't open this book.")
                return
            }
            localURL = URL(fileURLWithPath: path)
        }
        guard let resolvedURL = FileURL(url: localURL) else {
            showError("Couldn't open this book.")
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

        let assetResult = await assetRetriever.retrieve(url: resolvedURL, mediaType: .epub)
        guard case let .success(asset) = assetResult else {
            if case let .failure(retrieveError) = assetResult {
                NSLog("[EpubReader] assetRetriever.retrieve failed: \(retrieveError)")
            }
            showError("Couldn't open this book.")
            return
        }

        let openResult = await publicationOpener.open(
            asset: asset,
            allowUserInteraction: true,
            onCreatePublication: { manifest, container, services in
                EpubChapterRepair.apply(manifest: manifest, container: &container)
                await Self.coverAlone(manifest: &manifest, container: &container, services: &services)
            }
        )
        guard case let .success(publication) = openResult else {
            if case let .failure(openError) = openResult {
                NSLog("[EpubReader] publicationOpener.open failed: \(openError)")
            }
            showError("Couldn't open this book.")
            return
        }
        self.publication = publication

        // issue #183: same flattened order as Android's own `flatten(publication
        // .tableOfContents)` — `manifest.tableOfContents`, not `publication.tableOfContents`
        // (Publication doesn't forward that one property, confirmed against its real source).
        flatToc = Self.flatten(publication.manifest.tableOfContents)
        tocEntries = flatToc.enumerated().map { index, entry in
            TocEntry(depth: Int32(entry.depth), title: entry.link.title ?? entry.link.href, ref: String(index))
        }

        // issue #183: restore the saved position (if any), and check whether the server has a
        // meaningfully newer one — same two steps Android's EpubReaderViewModel.load() does,
        // via EpubProgressBridge (closure-based; see its own doc comment for why).
        // issues #266/#274/#275: where to open — a tapped highlight's jump, else the resume point
        // — resolved here against the publication in the same order Android's
        // EpubReaderViewModel uses (see EpubProgressBridge.initialStart).
        let start = await place
        captureBookOrbitPosition = start.captureBookOrbitPosition
        let initialLocator = await locate(start, in: publication)
        let localPercent = initialLocator?.locations.totalProgression

        // issue #462: the server's position came with `start` (one request); it's offered only
        // when it's further on than where the book opened. Never over a jump the user asked for.
        let remote: EpubRemoteResume? = start.isJump ? nil
            : start.resumeOffer(localPercent: localPercent.map { KotlinDouble(double: $0) })
        syncNoticeValue = start.syncNotice
        let remotePercent = remote?.percent
        remoteResumePercentValue = remotePercent
        if captureBookOrbitPosition, let remote, let cfi = remote.epubCfi {
            remoteResumeLocator = await syncedLocator(cfi, progression: remote.percent, in: publication)
            if remoteResumeLocator == nil {
                NSLog("[EpubReader] Could not resolve remote EPUB CFI; using percentage")
            }
        }
        if remoteResumeLocator == nil, let target = remotePercent, case let .success(positions) = await publication.positions() {
            remoteResumeLocator = positions.min { lhs, rhs in
                abs((lhs.locations.totalProgression ?? 0) - target) < abs((rhs.locations.totalProgression ?? 0) - target)
            }
        }

        let narration = waitsForNarration ? await narrationTask.value : (available: false, autoStart: false)

        do {
            // issue #183: the custom text-selection menu items — their handlers
            // (`highlight(_:)` below) read `navigator.currentSelection` on tap, the pull-API
            // shape confirmed for Readium Swift (no selection-created event exists).
            // issue #619: "Look up" and "Translate" are the app's own, in place of Apple's two.
            // Below iOS 18 an app can't ask for a translation, so Apple's Translate stays there.
            var actions = [Self.lookUpAction]
            if #available(iOS 18.0, *) { actions.append(Self.translateAction) }
            actions.append(EditingAction(title: "Highlight", action: #selector(highlight(_:))))
            if narration.available || ReadAloudSpeaker.canRead(publication) {
                actions.append(EditingAction(title: "Read from here", action: #selector(readFromHere(_:))))
            }
            actions += [.copy, .share]
            if #unavailable(iOS 18.0) { actions.append(.translate) }
            LookUpBridgeKt.lookUpOpenBook(
                serverId: serverId, bookId: bookId,
                title: publication.metadata.title ?? "", language: publication.metadata.language?.code.bcp47
            )
            var config = EPUBNavigatorViewController.Configuration(editingActions: actions)
            verticalText = EPUBPreferencesEditor(
                initialPreferences: config.preferences,
                metadata: publication.metadata,
                defaults: config.defaults
            ).verticalText.effectiveValue
            // issue #707 — the reader's own settings from the start; see `epubPreferences(for:geometry:)`.
            let startPrefs = await withCheckedContinuation { continuation in
                MainViewControllerKt.loadEpubPreferences { continuation.resume(returning: $0) }
            }
            let window = view.window?.bounds.size ?? view.bounds.size
            config.preferences = epubPreferences(
                for: startPrefs,
                geometry: EpubMarginsKt.epubMarginGeometry(
                    preferences: startPrefs,
                    width: Float(window.width),
                    height: Float(window.height),
                    reflowable: publication.metadata.layout != .fixed,
                    verticalText: verticalText,
                    landscape: window.width > window.height
                )
            )
            if publication.metadata.layout != .fixed {
                if !verticalText {
                    config.readiumCSSRSProperties = CSSRSProperties(overrides: [
                        "--RS__pageGutter": "1px",
                        "--RS__colGap": "0px",
                        "--RS__colWidth": "auto",
                        "--RS__colCount": "var(--USER__colCount, 1)",
                        // issue #839 — the page margins alone set how wide the text is:
                        // Readium otherwise caps a line at 40rem, which grows and shrinks with
                        // the font size, so an iPad or small text left wide gaps whatever the
                        // margins. Its single-column rule sets the cap with !important; Readium
                        // writes these overrides with !important too, so this one wins.
                        "--RS__maxLineLength": "none",
                    ])
                }
                config.contentInset = [
                    .compact: (top: 0, bottom: 0),
                    .regular: (top: 0, bottom: 0),
                ]
            }
            // issue #279: Readium's own highlight template again at a stronger tint, for dark
            // pages (see `.strongHighlight`).
            config.decorationTemplates[.strongHighlight] = HTMLDecorationTemplate.defaultTemplates(alpha: 0.5)[.highlight]
            config.decorationTemplates[.strikeMark] = Self.markTemplate(style: "strikethrough")
            config.decorationTemplates[.squigglyMark] = Self.markTemplate(style: "squiggly")
            config.decorationTemplates[.invertMark] = Self.markTemplate(style: "invert")
            config.decorationTemplates[.xrayUnderline] = Self.xrayUnderlineTemplate()
            config.fontFamilyDeclarations = try downloadedFonts.map { family in
                let faces = try family.faces.map { face in
                    guard let file = FileURL(url: URL(fileURLWithPath: face.path)) else {
                        throw NSError(domain: "DownloadedFont", code: 1)
                    }
                    return CSSFontFace(
                        file: file,
                        style: face.style == "italic" ? .italic : .normal,
                        weight: .variable(face.weightMin...face.weightMax)
                    )
                }
                return CSSFontFamilyDeclaration(
                    fontFamily: ReadiumNavigator.FontFamily(rawValue: "dexxicon_\(family.id)"),
                    fontFaces: faces
                ).eraseToAnyHTMLFontFamilyDeclaration()
            }
            OpenBookTraceBridgeKt.openBookFileReady()
            let nav = try EPUBNavigatorViewController(
                publication: publication,
                initialLocation: initialLocator,
                config: config
            )
            nav.delegate = self
            navigator = nav
            currentLocator = initialLocator
            embedChrome(nav)
            // issue #611 — read aloud with the phone's voice, and "Read along" for the Listen menu.
            prepareReadAloud(publication)
            // issue #870 — Read Along (AI), for a paired audiobook.
            prepareReadAlongAi(publication)
            offerReadAlong(narration.available)
            if !waitsForNarration {
                Task { @MainActor [weak self] in
                    let late = await narrationTask.value
                    if late.available { self?.offerReadAlong(true) }
                }
            }
            // issue #495 — opened with "Read along": narration starts from this page once it shows.
            if narration.autoStart {
                Task { @MainActor in
                    try? await Task.sleep(nanoseconds: 600_000_000)
                    await self.startNarrationHere()
                }
            }
        } catch {
            NSLog("[EpubReader] EPUBNavigatorViewController init threw: \(error)")
            showError("Couldn't open this book.")
        }
    }

    /// Where to open the book (see `EpubProgressBridge.initialStart`).
    private func startFromBridge() async -> EpubStart {
        await withCheckedContinuation { (continuation: CheckedContinuation<EpubStart, Never>) in
            MainViewControllerKt.epubProgressBridge().initialStart(serverId: serverId, bookId: bookId, digestUrl: digestUrl, format: format) { start in
                continuation.resume(returning: start)
            }
        }
    }

    /// issue #495 — "Read along" in the Listen menu, for a book that has narration.
    private func offerReadAlong(_ available: Bool) {
        ReadAloudBridgeKt.readAloudSetReadAlongHere(start: available ? { [weak self] in
            Task { @MainActor in await self?.startNarrationHere() }
        } : nil)
    }

    /// Wires this reader's own bridge (issue #183) and embeds `:shared`'s `EpubReaderScreen`
    /// (which itself embeds `navigator` via `UIKitViewController`) as this view controller's
    /// sole child — replacing the loading indicator, the same "swap in the real content" shape
    /// the pre-#183 `embed(_:)` used for the bare navigator.
    private func embedChrome(_ nav: EPUBNavigatorViewController) {
        loadingIndicator.stopAnimating()
        loadingIndicator.removeFromSuperview()

        pushState()
        defer {
            // issue #583 — the chrome needs the position count to know the last page.
            if let publication {
                chapterPositionsTask = Task {
                    if case let .success(positions) = await publication.positions() {
                        guard !Task.isCancelled else { return }
                        MainViewControllerKt.epubReaderSetPositionCount(count: Int32(positions.count))
                        // issue #615 — the scrub bar's chapter names and marks.
                        MainViewControllerKt.epubReaderSetChapterHrefs(
                            tocHrefs: self.flatToc.map { $0.link.href },
                            positionHrefs: positions.map { $0.href.string }
                        )
                        var placed = Set<String>()
                        let starts = self.flatToc.map { entry -> String in
                            let href = entry.link.href.components(separatedBy: "#").first ?? entry.link.href
                            guard placed.insert(href).inserted,
                                  let position = positions.first(where: { $0.href.string == href })?.locations.position else {
                                return ""
                            }
                            return String(position)
                        }
                        MainViewControllerKt.epubReaderSetChapterStarts(starts: starts.joined(separator: ","))
                    }
                }
            }
        }
        MainViewControllerKt.setEpubReaderActions(
            goToBookmark: { [weak self] bookmark in self?.goToBookmark(bookmark) },
            goToHighlight: { [weak self] highlight in self?.goToHighlight(highlight) },
            goToToc: { [weak self] entry in self?.goToToc(entry) },
            jumpToRemoteResume: { [weak self] in
                guard let self, let target = self.remoteResumeLocator else { return }
                Task { _ = await self.navigator?.go(to: target, options: .init()) }
            },
            submitPreferences: { [weak self] prefs, geometry in self?.submitPreferences(prefs, geometry: geometry) },
            onMarginTap: { [weak self] direction in self?.handleMarginTap(direction) },
            applyHighlights: { [weak self] highlights in self?.applyDecorations(for: highlights) },
            goToPosition: { [weak self] position in self?.goToPosition(Int(position.int32Value)) }
        )
        // issue #183: registered once here (not inside applyDecorations, which can run many
        // times) — the tap listener itself doesn't depend on the current highlights list.
        nav.observeDecorationInteractions(inGroup: "highlights") { event in
            MainViewControllerKt.epubReaderSetActiveHighlight(id: Self.highlightId(fromDecorationId: event.decoration.id))
        }
        // issue #811 — X-Ray, for a book whose text flows: the book's files, the underlines,
        // a tap on one (its card), and X-Ray's jumps.
        if let publication, publication.metadata.layout != .fixed {
            XRayBridgeKt.xrayOpenBook(
                serverId: serverId,
                bookId: bookId,
                title: publication.metadata.title ?? "",
                readResource: { [weak self] href, done in
                    Task { @MainActor in
                        guard let self, let publication = self.publication else {
                            done(nil)
                            return
                        }
                        done(await self.readEpubResource(href, publication: publication))
                    }
                },
                applyMarks: { [weak self] marks in self?.applyXRayMarks(marks) },
                goTo: { [weak self] json in self?.goToLocatorJson(json) }
            )
            nav.observeDecorationInteractions(inGroup: "xray") { event in
                XRayBridgeKt.xrayTapped(id: event.decoration.id)
            }
        }
        setUpCurl(nav)

        let chrome = MainViewControllerKt.EpubReaderViewController(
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
        addChild(chrome)
        chrome.view.frame = view.bounds
        chrome.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(chrome.view)
        chrome.didMove(toParent: self)
    }

    /// Pushes the current screen/locator state — called once right after the navigator is
    /// ready, and again from `locationDidChange` on every position change.
    private func pushState() {
        currentLocatorJson = try? currentLocator?.jsonString()
        MainViewControllerKt.updateEpubReaderState(
            state: EpubReaderNativeState(
                screenState: EpubReaderUiStateReady(
                    title: publication?.metadata.title ?? "",
                    toc: tocEntries,
                    currentTocRef: currentTocRef(),
                    remoteResumePercent: remoteResumePercentValue.map { KotlinDouble(double: $0) },
                    hasRemoteResume: remoteResumePercentValue != nil,
                    syncNotice: syncNoticeValue,
                    isReflowable: publication?.metadata.layout != .fixed,
                    isVerticalText: verticalText
                ),
                currentLocatorJson: currentLocatorJson
            )
        )
    }

    private func currentTocRef() -> String? {
        guard let currentLocator else { return nil }
        let currentHref = currentLocator.href.string.components(separatedBy: "#").first ?? currentLocator.href.string
        let matches = flatToc.enumerated().filter { _, entry in
            entry.link.href.components(separatedBy: "#").first == currentHref
        }
        if let match = matches.first(where: { _, entry in
            entry.link.href.components(separatedBy: "#").count == 1
        }) {
            return String(match.offset)
        }
        return matches.first.map { String($0.offset) }
    }

    private func updateChapterBar() {
        chapterBarTask?.cancel()
        guard chapterBarsEnabled, publication?.metadata.layout != .fixed,
              let navigator, let locator = currentLocator,
              let locatorJson = currentLocatorJson,
              let script = MainViewControllerKt.epubReaderChapterBarScript(
                  tocHrefs: flatToc.map { $0.link.href }, currentHref: locator.href.string
              ) else { return }
        // The last answer stays up until this one arrives, so a page turn doesn't blank the
        // chapter values; the shared side drops it when the reader moves to another resource.
        chapterBarTask = Task { @MainActor in
            let result = await navigator.evaluateJavaScript(script)
            guard !Task.isCancelled, self.currentLocator == locator else { return }
            switch result {
            case let .success(value):
                let index = (value as? NSNumber)?.int32Value ?? -1
                MainViewControllerKt.epubReaderSetFragmentChapter(locatorJson: locatorJson, index: index)
            case let .failure(error):
                NSLog("[EpubReader] Could not resolve the visible chapter: \(error)")
                MainViewControllerKt.epubReaderSetFragmentChapter(locatorJson: locatorJson, index: -1)
            }
        }
    }

    /// issue #908 — tells the shared chrome whether the book's last page shows: the page is asked,
    /// as one of Readium's positions can be much less than a page on an iPad or with small text.
    private func updateLastPage() {
        lastPageTask?.cancel()
        guard let publication, publication.metadata.layout != .fixed,
              let navigator, let locator = currentLocator, let locatorJson = currentLocatorJson else { return }
        guard let last = publication.readingOrder.last,
              last.url().string.components(separatedBy: "#").first == locator.href.string.components(separatedBy: "#").first else {
            MainViewControllerKt.epubReaderSetLastPage(locatorJson: locatorJson, last: false)
            return
        }
        let script = MainViewControllerKt.epubReaderLastPageScript(scroll: navigator.settings.scroll)
        lastPageTask = Task { @MainActor in
            // Asked again once a slide, or a change of the text's size, has settled.
            for wait in [0, 400] {
                if wait > 0 { try? await Task.sleep(for: .milliseconds(wait)) }
                guard !Task.isCancelled else { return }
                let result = await navigator.evaluateJavaScript(script)
                guard !Task.isCancelled, self.currentLocator == locator else { return }
                if case let .success(value) = result, let shows = value as? Bool {
                    MainViewControllerKt.epubReaderSetLastPage(locatorJson: locatorJson, last: shows)
                }
            }
        }
    }

    /// issue #805 — Curl: swipes and taps on the page curl it over, in a paginated book.
    private func setUpCurl(_ nav: EPUBNavigatorViewController) {
        let fixed = publication?.metadata.layout == .fixed
        curlTurner.isOn = { [weak self] in
            guard let prefs = self?.curlPreferences else { return false }
            return prefs.curls(reduceMotion: UIAccessibility.isReduceMotionEnabled) && (fixed || !prefs.scroll)
        }
        curlTurner.isRTL = { [weak nav] in nav?.presentation.readingProgression == .rtl }
        // Two columns of a reflowable book are two pages; a fixed-layout spread turns as one sheet.
        curlTurner.isSpread = { [weak self] in !fixed && self?.curlTwoColumns == true }
        curlTurner.isSelecting = { [weak nav] in nav?.currentSelection != nil }
        curlTurner.isZoomed = { [weak nav] in nav.map { PageCurlTurner.zoomedIn($0.view) } ?? false }
        curlTurner.move = { [weak nav] readingForward in
            guard let nav else { return false }
            return readingForward
                ? await nav.goForward(options: NavigatorGoOptions())
                : await nav.goBackward(options: NavigatorGoOptions())
        }
        // The page view sits in a holder that draws it smaller while the controls show (issue #699).
        curlTurner.stillView = { [weak nav] in nav?.view.superview ?? nav?.view }
        curlTurner.place = { [weak nav] in
            guard let location = nav?.currentLocation else { return (nil, nil) }
            let key = "\(location.href.string)|\(location.locations.position ?? -1)|\(location.locations.progression ?? -1)"
            return (location.locations.totalProgression, key)
        }
        // issue #583 — a forward swipe on the last page goes on to the end of the book, as a tap does.
        curlTurner.onForwardDrag = { turned in MainViewControllerKt.epubReaderForwardTurn(turned: turned) }
        curlTurner.pageView = { [weak nav] in nav?.view }
        curlTurner.install(on: view)
        curlTurner.refresh()
    }

    private func goToBookmark(_ bookmark: ModelBookmark) {
        if bookmark.isForeign {
            // Chapter-level jump: match the label to a table-of-contents entry — same fallback
            // Android's own `goToBookmark()` uses for a bookmark made in a server's web reader.
            if let match = flatToc.first(where: { $0.link.title?.caseInsensitiveCompare(bookmark.title) == .orderedSame }) {
                Task { _ = await navigator?.go(to: match.link, options: .init()) }
            }
        } else {
            goToLocatorJson(bookmark.locatorJson)
        }
    }

    /// issue #615 — the scrub bar's jump: Readium position N (1-based).
    private func goToPosition(_ position: Int) {
        guard let publication else { return }
        Task {
            guard case let .success(positions) = await publication.positions(),
                  positions.indices.contains(position - 1) else { return }
            _ = await navigator?.go(to: positions[position - 1], options: .init())
        }
    }

    private func goToToc(_ entry: TocEntry) {
        guard let index = Int(entry.ref), flatToc.indices.contains(index) else { return }
        Task { _ = await navigator?.go(to: flatToc[index].link, options: .init()) }
    }

    /// issue #278: a BookOrbit (CFI-only) highlight has no locator of its own — see `locator(for:)`.
    private func goToHighlight(_ highlight: ModelHighlight) {
        Task {
            guard let locator = await locator(for: highlight) else { return }
            _ = await navigator?.go(to: locator, options: .init())
        }
    }

    private func goToLocatorJson(_ json: String) {
        guard let locator = try? Locator(jsonString: json) else { return }
        Task { _ = await navigator?.go(to: locator, options: .init()) }
    }

    /// The Swift-side equivalent of Android's `EpubPreferencesMapping.kt` — Readium Swift's
    /// own `EPUBPreferences` isn't a KMP type, so this mapping can't live in `:shared`.
    private func submitPreferences(_ prefs: DatastoreReaderDisplayPreferences, geometry: EpubMarginGeometry) {
        chapterBarsEnabled = MainViewControllerKt.epubReaderNeedsChapterBar(preferences: prefs)
        // issue #279: a stronger highlight tint on a dark page — re-applied when that changes.
        // issue #261: a painted palette is dark by its own background.
        let isDarkPage = theme(for: prefs) == Theme.dark || (prefs.paintedColors?.isDark ?? false)
        if isDarkPage != darkPage {
            darkPage = isDarkPage
            applyDecorations(for: lastHighlights)
            applyXRayMarks(xrayMarks)
        }
        turnsInstantly = prefs.turnsInstantly
        tapTurnsPages = prefs.tapNavigation
        curlPreferences = prefs
        curlTwoColumns = prefs.pageLayout == DatastoreReaderPageLayout.double_ ||
            (prefs.pageLayout == DatastoreReaderPageLayout.auto_ && geometry.spread)
        curlTurner.refresh()
        pageMargins = (left: CGFloat(geometry.left), right: CGFloat(geometry.right))
        if let navigator, let publication {
            spreadKeeper.layoutWillChange(toSpread: geometry.spread, navigator: navigator, publication: publication)
        }
        navigator?.submitPreferences(epubPreferences(for: prefs, geometry: geometry))
        updateChapterBar()
        updateLastPage()
    }

    private func theme(for prefs: DatastoreReaderDisplayPreferences) -> Theme {
        // issue #183: Kotlin enums bridge to Swift as a KotlinEnum-conforming class hierarchy,
        // not a true Swift enum — `switch`'s exhaustiveness/`@unknown default` checking doesn't
        // apply the same way, so this compares against the bridged static cases with `==`
        // instead (confirmed working shape via a real ios-ci compile error, not guessed).
        if prefs.theme == DatastoreReaderTheme.light {
            return Theme.light
        } else if prefs.theme == DatastoreReaderTheme.sepia {
            return Theme.sepia
        } else if prefs.theme == DatastoreReaderTheme.grey {
            return Theme.light
        } else if prefs.theme == DatastoreReaderTheme.dark {
            return Theme.dark
        } else if prefs.paintedColors != nil {
            // issue #261 — Sepia Dark, Midnight, Nord and the custom themes paint their own
            // colours (below) over a light base, as on Android.
            return Theme.light
        } else {
            return traitCollection.userInterfaceStyle == .dark ? Theme.dark : Theme.light
        }
    }

    /// The reader's settings as Readium's. issue #707 — the navigator is created with these as
    /// well, so the first page is laid out once, as it will stay.
    private func epubPreferences(
        for prefs: DatastoreReaderDisplayPreferences,
        geometry: EpubMarginGeometry
    ) -> EPUBPreferences {
        let resolvedTheme = theme(for: prefs)
        let fontFamily: ReadiumNavigator.FontFamily?
        if let id = prefs.customFontFamilyId, downloadedFonts.contains(where: { $0.id == id }) {
            fontFamily = ReadiumNavigator.FontFamily(rawValue: "dexxicon_\(id)")
        } else if prefs.fontFamily == DatastoreReaderFontFamily.serif {
            fontFamily = .serif
        } else if prefs.fontFamily == DatastoreReaderFontFamily.sansSerif {
            fontFamily = .sansSerif
        } else if prefs.fontFamily == DatastoreReaderFontFamily.cursive {
            fontFamily = .cursive
        } else if prefs.fontFamily == DatastoreReaderFontFamily.fantasy {
            fontFamily = .fantasy
        } else if prefs.fontFamily == DatastoreReaderFontFamily.monospace {
            fontFamily = .monospace
        } else if prefs.fontFamily == DatastoreReaderFontFamily.accessibleDfa {
            fontFamily = .accessibleDfA
        } else if prefs.fontFamily == DatastoreReaderFontFamily.iaWriterDuospace {
            fontFamily = .iaWriterDuospace
        } else if prefs.fontFamily == DatastoreReaderFontFamily.openDyslexic {
            fontFamily = .openDyslexic
        } else {
            fontFamily = nil
        }
        // Kotlin's optional numbers and flags arrive as KotlinDouble / KotlinBoolean.
        // issue #839 — E-ink justifies and hyphenates unless the reader chose otherwise.
        let typographySet = prefs.lineSpacing != nil || prefs.paragraphSpacing != nil ||
            prefs.paragraphIndent != nil || prefs.effectiveJustification != nil || prefs.effectiveHyphenation != nil
        var epubPrefs = EPUBPreferences(
            fontFamily: fontFamily,
            fontSize: prefs.fontScale,
            hyphens: prefs.effectiveHyphenation?.boolValue,
            lineHeight: prefs.lineSpacing?.doubleValue,
            paragraphIndent: prefs.paragraphIndent.map { $0.boolValue ? 1.0 : 0.0 },
            paragraphSpacing: prefs.paragraphSpacing?.doubleValue,
            publisherStyles: typographySet ? false : nil,
            scroll: prefs.scroll,
            textAlign: prefs.effectiveJustification.map { $0.boolValue ? .justify : .start },
            theme: resolvedTheme
        )
        // Grey isn't one of Readium's built-in themes; paint it on with explicit colours —
        // same packed-ARGB-int values Android's ThemeSwatch/EpubPreferencesMapping use, reused
        // as-is since Readium Swift's `Color(rawValue:)` is the same packed representation.
        if prefs.theme == DatastoreReaderTheme.grey {
            epubPrefs.backgroundColor = ReadiumNavigator.Color(rawValue: 0xFFC8CBCF)
            epubPrefs.textColor = ReadiumNavigator.Color(rawValue: 0xFF17181A)
        } else if let painted = prefs.paintedColors {
            // ARGB as Kotlin's Int (Int32 here): read the bits unsigned.
            epubPrefs.backgroundColor = ReadiumNavigator.Color(rawValue: Int(UInt32(bitPattern: painted.background)))
            epubPrefs.textColor = ReadiumNavigator.Color(rawValue: Int(UInt32(bitPattern: painted.text)))
        }
        // issue #183: Kotlin's `auto`/`double` enum cases are exported as `auto_`/`double_` —
        // both are Objective-C/C keywords, confirmed via a real ios-ci compile error.
        if prefs.pageLayout == DatastoreReaderPageLayout.auto_ {
            epubPrefs.columnCount = geometry.spread ? ColumnCount.two : ColumnCount.one
        } else if prefs.pageLayout == DatastoreReaderPageLayout.single {
            epubPrefs.columnCount = ColumnCount.one
        } else if prefs.pageLayout == DatastoreReaderPageLayout.double_ {
            epubPrefs.columnCount = ColumnCount.two
        }
        // issue #467: the same choice for fixed-layout books, which Readium lays out as spreads
        // of whole pages rather than columns — its own default pairs pages in landscape only,
        // so Two-page did nothing for them held upright. A spread there shows the cover on its
        // own (centred), then 1+2, 3+4. Auto follows the same landscape rule as the columns
        // (geometry.spread), as Android's EpubPreferencesMapping does.
        if prefs.pageLayout == DatastoreReaderPageLayout.auto_ {
            epubPrefs.spread = geometry.spread ? .always : .never
        } else if prefs.pageLayout == DatastoreReaderPageLayout.single {
            epubPrefs.spread = .never
        } else if prefs.pageLayout == DatastoreReaderPageLayout.double_ {
            epubPrefs.spread = .always
        }
        epubPrefs.pageMargins = geometry.spreadPageMargin
        // issue #613 — E-ink: heavier letters, as Android's EINK_FONT_WEIGHT (1.0 is normal).
        if prefs.theme == DatastoreReaderTheme.eink {
            epubPrefs.fontWeight = 1.5
        }
        return epubPrefs
    }

    private func handleMarginTap(_ direction: String) {
        guard let navigator else { return }
        switch direction {
        case "left": turnPage(navigator, physicallyForward: false)
        case "right": turnPage(navigator, physicallyForward: true)
        default: MainViewControllerKt.epubReaderToggleChrome()
        }
    }

    /// Renders highlight decorations — the Swift equivalent of Android's own
    /// `LaunchedEffect(navigator, highlights) { nav.applyDecorations(...) }`; called from
    /// `:shared`'s Compose code whenever the collected highlights list changes (issue #183 —
    /// Swift can't collect a Kotlin `Flow` directly, so this is a push, not a pull).
    ///
    /// issue #278: Readium Swift 3.11 can drop decorations applied while the navigator's first
    /// resource is still loading — the resource reads the (still empty) decoration list as it
    /// loads, but isn't marked loaded yet when `apply` looks for it — and its diffing then never
    /// re-sends an identical list, so highlights never showed at all. Each call therefore stamps
    /// a new generation into the decoration ids (Readium sees a fresh set and adds them to every
    /// loaded resource), and `locationDidChange` re-applies once a new resource is on screen.
    /// The generation also lets a slower, older call (its locators are resolved async) bail out.
    private func applyDecorations(for highlights: [ModelHighlight]) {
        lastHighlights = highlights
        guard let navigator else { return }
        decorationGeneration += 1
        let generation = decorationGeneration
        let darkPage = darkPage
        Task {
            var decorations: [Decoration] = []
            for h in highlights {
                guard let locator = await locator(for: h) else { continue }
                decorations.append(Decoration(
                    id: "\(h.id)#\(generation)",
                    locator: locator,
                    style: Self.highlightStyle(tint: UIColor(argb: h.color.argb), darkPage: darkPage, style: h.style.serverValue)
                ))
            }
            guard generation == decorationGeneration else { return }
            navigator.apply(decorations: decorations, in: "highlights")
        }
    }

    /// issue #811 — X-Ray's underlines for the resource on screen, in the app's teal (lighter on
    /// a dark page). Ids carry a generation, as the highlights' do (#278); `xrayTapped` drops it.
    private func applyXRayMarks(_ marks: [XRayMark]) {
        xrayMarks = marks
        guard let navigator else { return }
        xrayGeneration += 1
        let generation = xrayGeneration
        let tint = UIColor(argb: XRayBridgeKt.xrayUnderlineArgb(darkPage: darkPage))
        let style = Decoration.Style(id: .xrayUnderline, config: Decoration.Style.HighlightConfig(tint: tint, isActive: false))
        let decorations = marks.compactMap { mark -> Decoration? in
            guard let locator = try? Locator(jsonString: mark.locatorJson) else { return nil }
            return Decoration(id: "\(mark.id)#\(generation)", locator: locator, style: style)
        }
        navigator.apply(decorations: decorations, in: "xray")
    }

    /// The highlight id inside a decoration id stamped by `applyDecorations`.
    private static func highlightId(fromDecorationId id: String) -> String {
        String(id[..<(id.lastIndex(of: "#") ?? id.endIndex)])
    }

    /// issue #278: a highlight's locator, to paint it or go to it. One made in BookOrbit's web
    /// reader has only an EPUB CFI (its stored locator is `{}`), so it gets its chapter's locator
    /// carrying the highlighted text — Readium finds a locator's exact range from that quote.
    private func locator(for highlight: ModelHighlight) async -> Locator? {
        if let locator = try? Locator(jsonString: highlight.locatorJson) {
            return locator
        }
        guard let publication, let index = EpubReaderBridgeKt.cfiChapterIndex(highlight: highlight)?.intValue else {
            return nil
        }
        return await Self.chapterLocator(index, text: highlight.text, in: publication)
    }

    /// issues #274/#278: the reading-order item at `index`, pinned to `text` when there is one.
    /// issue #467: a reflowable EPUB's cover page keeps to one column, so two-page mode shows it
    /// alone and centred rather than in the left half of a spread — the shared
    /// `epubCoverAlone` rule, the same one Android's `PublicationStreamer` applies. Readium
    /// already gives a fixed-layout book's cover a spread of its own.
    private static func coverAlone(
        manifest: inout Manifest,
        container: inout Container,
        services: inout PublicationServicesBuilder
    ) async {
        guard manifest.metadata.layout != .fixed,
              let cover = manifest.readingOrder.first,
              cover.mediaType?.isHTML == true
        else { return }
        let coverURL = cover.url()
        container = TransformingContainer(container: container) { href, resource in
            guard href.isEquivalentTo(coverURL) else { return resource }
            return resource.map { data in
                guard let html = String(data: data, encoding: .utf8),
                      let alone = EpubReaderBridgeKt.epubCoverAloneHtml(html: html)
                else { return data }
                return Data(alone.utf8)
            }
        }
    }

    private static func chapterLocator(_ index: Int, text: String?, in publication: Publication) async -> Locator? {
        guard publication.readingOrder.indices.contains(index),
              let chapter = await publication.locate(publication.readingOrder[index]) else {
            return nil
        }
        guard let text, !text.isEmpty else { return chapter }
        return chapter.copy(text: { $0.highlight = text })
    }

    /// Adds a "Highlight" item to the text-selection menu (see `Configuration.editingActions`
    /// above) — on tap, reads the current selection (a pull API; Readium Swift has no
    /// selection-created event) and hands it straight to the already-portable
    /// `HighlightRepository` via `epubReaderAddHighlight` — entirely native-triggered, so it
    /// never touches the shared chrome at all, mirroring Android's `HighlightSelectionCallback`.
    @objc private func highlight(_ sender: Any?) {
        guard let navigator, let locator = navigator.currentSelection?.locator else { return }
        Task { @MainActor in
            let key = await saveSelectedRange(navigator)
            navigator.clearSelection()
            await addHighlight(locator, rangeKey: key, note: nil)
            await forgetRange(key, navigator)
        }
    }

    /// Keeps the selected range on the page, for `captureCfi` once the selection has gone. Answers
    /// the key it's under, or nil when nothing could be kept.
    @MainActor
    private func saveSelectedRange(_ navigator: EPUBNavigatorViewController) async -> String? {
        let key = UUID().uuidString
        let saved = await navigator.evaluateJavaScript("""
            (function() {
                const s = window.getSelection();
                if (!s || s.rangeCount !== 1 || s.isCollapsed) return false;
                window.__dexxiconHighlightRanges ||= {};
                window.__dexxiconHighlightRanges["\(key)"] = s.getRangeAt(0).cloneRange();
                return true;
            })()
            """)
        guard case let .success(value) = saved, (value as? Bool) == true else { return nil }
        return key
    }

    @MainActor
    private func forgetRange(_ key: String?, _ navigator: EPUBNavigatorViewController) async {
        guard let key else { return }
        await navigator.evaluateJavaScript("delete window.__dexxiconHighlightRanges?.['\(key)']")
    }

    /// Highlights the selection at `locator`, kept on the page under `rangeKey`.
    @MainActor
    private func addHighlight(_ locator: Locator, rangeKey: String?, note: String?) async {
        guard let navigator, let publication, let text = locator.text.highlight, !text.isEmpty,
              let json = try? locator.jsonString() else { return }
        var cfi: String?
        // issue #620 — an EPUB CFI means nothing for the server's MOBI, AZW3 or FB2 file.
        if let rangeKey, !isConverted {
            cfi = await captureCfi(publication: publication, navigator: navigator, locator: locator, text: text, key: rangeKey)
        }
        if cfi == nil && !isConverted {
            NSLog("[EpubReader] Could not verify the selected EPUB position; saving locally")
        }
        MainViewControllerKt.epubReaderAddHighlight(
            serverId: serverId,
            bookId: bookId,
            locatorJson: json,
            progression: locator.locations.totalProgression ?? 0,
            text: text,
            chapterTitle: locator.title,
            cfi: cfi,
            sourceUrl: url.absoluteString,
            note: note
        )
    }

    // MARK: issue #619 — look up and translate

    fileprivate static let lookUpAction = EditingAction(title: "Look up", action: #selector(lookUpSelection(_:)))
    fileprivate static let translateAction = EditingAction(title: "Translate", action: #selector(translateSelection(_:)))

    @objc private func lookUpSelection(_ sender: Any?) {
        Task { @MainActor in await openLookUp() }
    }

    @objc private func translateSelection(_ sender: Any?) {
        Task { @MainActor in await openLookUp(translate: true) }
    }

    /// Opens the sheet on what's selected. The selection goes with the sheet, unless the sheet came
    /// up by itself: it's then still there for highlighting or copying.
    @MainActor
    private func openLookUp(translate: Bool = false, byItself: Bool = false) async {
        guard let navigator, let locator = navigator.currentSelection?.locator else { return }
        let key = await saveSelectedRange(navigator)
        var noting: Task<Void, Never>?
        LookUpBridgeKt.lookUpOpen(
            text: locator.text.highlight, before: locator.text.before, after: locator.text.after, translate: translate,
            onNote: { [weak self] note in
                noting = Task { @MainActor in await self?.addHighlight(locator, rangeKey: key, note: note) }
            },
            onClosed: { [weak self] in
                Task { @MainActor in
                    await noting?.value
                    guard let self, let navigator = self.navigator else { return }
                    await self.forgetRange(key, navigator)
                    if !byItself { navigator.clearSelection() }
                }
            }
        )
    }

    /// The selection changed: with the setting on, one word opens the sheet once it has settled.
    fileprivate func selectionChanged(_ selection: Selection) {
        lookUpTask?.cancel()
        let locator = selection.locator
        guard locator != lookedUpSelection, LookUpBridgeKt.lookUpOpensItself(text: locator.text.highlight) else { return }
        lookUpTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 600_000_000)
            guard !Task.isCancelled, let self, self.navigator?.currentSelection?.locator == locator else { return }
            self.lookedUpSelection = locator
            await self.openLookUp(byItself: true)
        }
    }

    private func captureCfi(
        publication: Publication, navigator: EPUBNavigatorViewController, locator: Locator, text: String, key: String
    ) async -> String? {
        guard let container = await readEpubResource("META-INF/container.xml", publication: publication),
              let packagePath = MainViewControllerKt.epubRootFilePath(containerXml: container),
              let package = await readEpubResource(packagePath, publication: publication),
              let step = MainViewControllerKt.epubSpineStep(
                  packageXml: package, packagePath: packagePath, chapterHref: locator.href.string
              ),
              let chapter = await readEpubResource(locator.href.string, publication: publication) else {
            return nil
        }
        let script = MainViewControllerKt.epubCfiScript(
            chapterXml: chapter, spineStep: step.int32Value, expectedText: text, selectionKey: key
        )
        switch await navigator.evaluateJavaScript(script) {
        case let .success(value): return value as? String
        case let .failure(error):
            NSLog("[EpubReader] EPUB selection capture failed: \(error)")
            return nil
        }
    }

    /// issue #529 — a file of the book by its decoded path from the EPUB's root (narration's
    /// SMIL and audio), which may hold spaces or other characters a plain `AnyURL` won't take.
    static func readEpubData(_ path: String, publication: Publication) async -> Data? {
        guard let url = RelativeURL(path: path)?.anyURL ?? AnyURL(string: path),
              let resource = publication.get(url) else { return nil }
        switch await resource.read() {
        case let .success(data): return data
        case let .failure(error):
            NSLog("[EpubReader] EPUB file read failed (\(path)): \(error)")
            return nil
        }
    }

    private func readEpubResource(_ href: String, publication: Publication) async -> String? {
        guard let resourceURL = AnyURL(string: href), let resource = publication.get(resourceURL) else { return nil }
        switch await resource.read() {
        case let .success(data): return String(data: data, encoding: .utf8)
        case let .failure(error):
            NSLog("[EpubReader] EPUB resource read failed: \(error)")
            return nil
        }
    }

    private func positionPackage(in publication: Publication) async -> (path: String, xml: String)? {
        if let positionPackage { return positionPackage }
        guard let container = await readEpubResource("META-INF/container.xml", publication: publication),
              let path = MainViewControllerKt.epubRootFilePath(containerXml: container),
              let xml = await readEpubResource(path, publication: publication) else { return nil }
        positionPackage = (path, xml)
        return positionPackage
    }

    private func positionChapter(_ href: String, in publication: Publication) async -> String? {
        if let positionChapter, positionChapter.href == href { return positionChapter.xml }
        guard let xml = await readEpubResource(href, publication: publication) else { return nil }
        positionChapter = (href, xml)
        return xml
    }

    private func syncedLocator(_ cfi: String, progression: Double?, in publication: Publication) async -> Locator? {
        guard let package = await positionPackage(in: publication),
              let prefix = cfi.range(of: #"^epubcfi\(/6/(\d+)"#, options: .regularExpression),
              let step = Int32(cfi[prefix].split(separator: "/").last ?? ""),
              let href = MainViewControllerKt.epubSpineHref(packageXml: package.xml, packagePath: package.path, step: step),
              let link = publication.readingOrder.first(where: { $0.href.components(separatedBy: "#").first == href }),
              let xml = await positionChapter(href, in: publication),
              let anchor = MainViewControllerKt.epubCfiAnchor(cfi: cfi, chapterXml: xml),
              let locator = await publication.locate(link) else { return nil }
        return locator.copy(locations: { $0.totalProgression = progression }, text: {
            $0.highlight = anchor.text
            $0.before = anchor.before
            $0.after = anchor.after
        })
    }

    private func capturePosition(_ locator: Locator, in publication: Publication, navigator: EPUBNavigatorViewController) async -> String? {
        let href = locator.href.string
        guard let package = await positionPackage(in: publication),
              let step = MainViewControllerKt.epubSpineStep(packageXml: package.xml, packagePath: package.path, chapterHref: href),
              !Task.isCancelled, currentLocator == locator else { return nil }
        let key = UUID().uuidString
        let result = await navigator.evaluateJavaScript(MainViewControllerKt.epubVisibleRangeScript(key: key))
        var cfi: String?
        if case let .success(value) = result, let text = value as? String {
            // issue #462: the page keeps the chapter once it has it — send it only the first time.
            func position(_ chapter: String?) async -> String? {
                let script = MainViewControllerKt.epubPositionScript(
                    chapterXml: chapter, spineStep: step.int32Value, text: text, key: key
                )
                if case let .success(value) = await navigator.evaluateJavaScript(script) { return value as? String }
                return nil
            }
            cfi = await position(nil)
            if MainViewControllerKt.epubPositionNeedsSource(result: cfi) {
                cfi = nil
                if let chapter = await positionChapter(href, in: publication) {
                    cfi = await position(chapter)
                }
            }
            if MainViewControllerKt.epubPositionNeedsSource(result: cfi) { cfi = nil }
        }
        await navigator.evaluateJavaScript("delete window.__dexxiconHighlightRanges?.['\(key)']")
        guard !Task.isCancelled, currentLocator == locator else { return nil }
        return cfi
    }

    private func showError(_ message: String) {
        OpenBookTraceBridgeKt.openBookFailed()
        openFailed = true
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

extension EpubReaderViewController {
    /// Presents the reader full-screen, dismissed by the standard edge-swipe gesture (issue
    /// #176). `hidesNavigationBar: true` (issue #183) — the shared chrome draws its own
    /// `BackPill` as part of its Compose content, same reason the player screen passes it.
    /// issues #274/#275: the first usable of the start's locator, reading-order item (a
    /// BookOrbit CFI highlight's chapter) and whole-book progression; nil opens the book's start.
    private func locate(_ start: EpubStart, in publication: Publication) async -> Locator? {
        if let json = start.locatorJson, let locator = try? Locator(jsonString: json) {
            return locator
        }
        if let cfi = start.epubCfi {
            if let locator = await syncedLocator(cfi, progression: start.progression?.doubleValue, in: publication) {
                return locator
            }
            NSLog("[EpubReader] Could not resolve synced EPUB CFI; using percentage")
        }
        if let index = start.spineIndex?.intValue,
           let locator = await Self.chapterLocator(index, text: start.text, in: publication) {
            return locator
        }
        // issue #617 — picked up from the book's audiobook: its chapter in the contents.
        if let title = start.chapterTitle {
            let links = Self.flatten(publication.manifest.tableOfContents).map { $0.link }
            let index = EpubReaderBridgeKt.contentsIndexMatching(titles: links.map { $0.title ?? "" }, wanted: title)
            if index >= 0, let locator = await publication.locate(links[Int(index)]) {
                return locator
            }
        }
        if let progression = start.progression?.doubleValue {
            return await publication.locate(progression: progression)
        }
        return nil
    }

    static func presentable(
        url: URL, authHeader: String?, serverId: String, bookId: String, digestUrl: String?, format: ModelContentFormat
    ) -> UIViewController {
        let reader = EpubReaderViewController(
            url: url, authHeader: authHeader,
            serverId: serverId, bookId: bookId, digestUrl: digestUrl, format: format
        )
        return FullScreenReaderPresentation.wrap(reader, hidesNavigationBar: true)
    }
}

/// Edge-tap page turning (issue #108) plus, as of issue #183, a centre tap toggling the shared
/// chrome's visibility — the Swift equivalent of Android's own `EdgeTapNavigator(onCenterTap =
/// ...)`. This hooks Readium's own extension point rather than adding a competing gesture
/// recognizer: `EPUBNavigatorViewController` already forwards unhandled taps to
/// `delegate?.navigator(self, didTapAt:)` internally.
extension EpubReaderViewController: EPUBNavigatorDelegate {
    /// issue #699 — the page already sits clear of the notch. Readium would add the window's top
    /// inset again, and on an iPad that one changes with the status bar, which re-splits the book.
    func navigatorContentInset(_ navigator: VisualNavigator) -> UIEdgeInsets? {
        UIEdgeInsets(top: 0, left: 0, bottom: view.window?.safeAreaInsets.bottom ?? 0, right: 0)
    }

    /// issue #619 — always shown; this is also how the reader hears that text was selected.
    func navigator(_ navigator: SelectableNavigator, shouldShowMenuForSelection selection: Selection) -> Bool {
        selectionChanged(selection)
        return true
    }

    /// issue #619 — "Look up" for a word or two, "Translate" for more.
    func navigator(_ navigator: SelectableNavigator, canPerformAction action: EditingAction, for selection: Selection) -> Bool {
        guard action == Self.lookUpAction || action == Self.translateAction else { return true }
        let label = LookUpBridgeKt.lookUpMenuLabel(text: selection.locator.text.highlight)
        return label == (action == Self.lookUpAction ? "Look up" : "Translate")
    }

    func navigator(_ navigator: VisualNavigator, didTapAt point: CGPoint) {
        lookedUpSelection = nil
        // issue #699 — the zones are the screen's, not the page view's: that sits inside the page's
        // margins, and is drawn smaller while the controls show.
        let space: UIView = navigator.view.superview ?? navigator.view
        let x = navigator.view.convert(point, to: space).x + pageMargins.left
        let width = space.bounds.width + pageMargins.left + pageMargins.right
        guard width > 0 else { return }

        handleMarginTap(
            MainViewControllerKt.epubTapDirection(position: Float(x / width), turnsPages: tapTurnsPages)
        )
    }

    private func turnPage(_ navigator: VisualNavigator, physicallyForward: Bool) {
        // The way the book itself reads, as on Android (issue #707): its genre was used here, which
        // turned a left-to-right book tagged as manga backwards, and an Arabic one too.
        let readingForward = physicallyForward != (navigator.presentation.readingProgression == .rtl)
        let options: NavigatorGoOptions = turnsInstantly ? NavigatorGoOptions() : .animated
        Task {
            // issue #805 — with Curl, a short curl.
            switch await curlTurner.playTurn(readingForward: readingForward) {
            case let .curled(turned):
                if readingForward { MainViewControllerKt.epubReaderForwardTurn(turned: turned) }
                return
            case .dropped:
                return
            case .notCurled:
                break
            }
            if readingForward {
                // issue #583 — the shared chrome decides whether this turn went past the end.
                let turned = await navigator.goForward(options: options)
                MainViewControllerKt.epubReaderForwardTurn(turned: turned)
            } else {
                _ = await navigator.goBackward(options: options)
            }
        }
    }

    /// Pushes the new position into the shared chrome and schedules a debounced (~1.5s, same
    /// cadence as Android's `locatorUpdates.debounce(1_500)`) save via `EpubProgressBridge`.
    func navigator(_ navigator: Navigator, locationDidChange locator: Locator) {
        OpenBookTraceBridgeKt.openBookFirstPage()
        currentLocator = locator
        pushState()
        updateChapterBar()
        updateLastPage()
        if let navigator = self.navigator, let publication {
            spreadKeeper.locationChanged(navigator: navigator, publication: publication)
        }

        // issue #278: a newly displayed resource gets the highlights re-applied (see
        // `applyDecorations` for the Readium race this works around).
        let href = locator.href.string
        if href != decoratedHref {
            decoratedHref = href
            applyDecorations(for: lastHighlights)
            applyXRayMarks(xrayMarks)
            if let sentence = narratedSentence {
                showNarratedSentence(href: sentence.href, fragment: sentence.fragment, underline: sentence.underline)
            }
        }

        saveTask?.cancel()
        saveTask = Task { [serverId, bookId] in
            try? await Task.sleep(nanoseconds: 1_500_000_000)
            guard !Task.isCancelled, let json = try? locator.jsonString() else { return }
            let cfi: String?
            if captureBookOrbitPosition, let publication, let navigator = self.navigator {
                cfi = await capturePosition(locator, in: publication, navigator: navigator)
                if cfi == nil && !Task.isCancelled {
                    NSLog("[EpubReader] Could not verify the visible EPUB position; syncing percentage")
                }
            } else {
                cfi = nil
            }
            guard !Task.isCancelled, currentLocator == locator else { return }
            MainViewControllerKt.epubProgressBridge().save(
                serverId: serverId,
                bookId: bookId,
                locatorJson: json,
                percent: locator.locations.totalProgression.map { KotlinDouble(double: $0) },
                epubCfi: cfi
            )
        }
    }

    /// `NavigatorDelegate`'s one method with no default implementation. Non-fatal — nothing to
    /// surface yet in this reader.
    func navigator(_ navigator: Navigator, presentError error: NavigatorError) {}
}

private extension UIColor {
    /// Same packed-ARGB-`Int` representation `HighlightColor.argb` and Compose's own
    /// `Color(Int)` constructor use — see `HighlightColor`'s own doc comment.
    convenience init(argb: Int32) {
        let value = UInt32(bitPattern: argb)
        let a = CGFloat((value >> 24) & 0xFF) / 255
        let r = CGFloat((value >> 16) & 0xFF) / 255
        let g = CGFloat((value >> 8) & 0xFF) / 255
        let b = CGFloat(value & 0xFF) / 255
        self.init(red: r, green: g, blue: b, alpha: a)
    }
}

/// issue #279: a highlight painted at a stronger tint (Readium's highlight template at 50%
/// alpha), for dark pages — at the default 30% a yellow highlight read as dim olive on black.
/// A style of its own because the navigator's templates are fixed once it's created, while the
/// reader theme can change mid-book.
private extension Decoration.Style.Id {
    static let strongHighlight: Decoration.Style.Id = "strongHighlight"
    static let strikeMark: Decoration.Style.Id = "strikeMark"
    static let squigglyMark: Decoration.Style.Id = "squigglyMark"
    static let invertMark: Decoration.Style.Id = "invertMark"
    static let xrayUnderline: Decoration.Style.Id = "xrayUnderline"
}

// MARK: issue #495 — read-along

extension EpubReaderViewController {
    /// Asks `:shared` whether the book being opened has narration and, when it does, sets up
    /// the player and the page hooks it drives. Answers whether there is narration and whether
    /// "Read along" asked for it to start.
    @MainActor
    fileprivate func prepareReadAlong() async -> (available: Bool, autoStart: Bool) {
        let player = ReadAlongAudioPlayer(authHeader: authHeader)
        // issue #529 — a book that carries its own narration: its audio comes out of the EPUB.
        player.bookAudio = { [weak self] path in
            guard let publication = await self?.openedPublication() else { return nil }
            return await Self.readEpubData(path, publication: publication)
        }
        let page = ReadAlongSwiftPage(
            show: { [weak self] href, fragment, underline in
                DispatchQueue.main.async {
                    self?.showNarratedSentence(href: href, fragment: fragment, underline: underline.boolValue)
                }
            },
            follow: { [weak self] href, fragment in
                DispatchQueue.main.async { self?.followNarratedSentence(href: href, fragment: fragment) }
            }
        )
        let answer = await withCheckedContinuation { (continuation: CheckedContinuation<(Bool, Bool), Never>) in
            ReadAlongBridgeKt.readAlongOpen(
                serverId: serverId,
                bookId: bookId,
                sourceUrl: url.absoluteString,
                audio: player.audio,
                page: page,
                readEntry: { [weak self] path, done in
                    Task { @MainActor in
                        // This starts while the book downloads; its files are there once it opens.
                        guard let publication = await self?.openedPublication(),
                              let data = await Self.readEpubData(path, publication: publication) else {
                            done(nil)
                            return
                        }
                        done(String(data: data, encoding: .utf8))
                    }
                },
                labels: { [weak self] in self?.narrationLabels() ?? [:] },
                onReady: { available, autoStart in
                    continuation.resume(returning: (available.boolValue, autoStart.boolValue))
                }
            )
        }
        if answer.0 { readAlongPlayer = player }
        return (answer.0, answer.1)
    }

    /// issue #529 — the book once it has opened (narration is set up while it downloads); nil
    /// when it couldn't be opened.
    fileprivate func openedPublication() async -> Publication? {
        while publication == nil && !openFailed && !Task.isCancelled {
            try? await Task.sleep(nanoseconds: 100_000_000)
        }
        return publication
    }

    /// The contents' chapter titles by document path, to name the narration's chapters.
    fileprivate func narrationLabels() -> [String: String] {
        var labels: [String: String] = [:]
        for (_, link) in flatToc {
            let href = link.href.components(separatedBy: "#")[0]
            if let title = link.title, !title.isEmpty, labels[href] == nil { labels[href] = title }
        }
        return labels
    }

    /// The reading-order locator for a narrated sentence: its document, pointed at its element.
    fileprivate func narrationLocator(href: String, fragment: String?) async -> Locator? {
        guard let publication else { return nil }
        let index = Int(ReadAlongBridgeKt.readAlongDocumentIndex(
            href: href,
            readingOrder: publication.readingOrder.map { $0.href }
        ))
        guard publication.readingOrder.indices.contains(index),
              let base = await publication.locate(publication.readingOrder[index]) else { return nil }
        guard let fragment else { return base }
        return base.copy(locations: {
            $0.fragments = [fragment]
            $0.progression = nil
            $0.totalProgression = nil
            $0.position = nil
            if !fragment.contains("\"") {
                $0.otherLocations["cssSelector"] = .string("[id=\"\(fragment)\"]")
            }
        })
    }

    /// Marks the sentence being read, shaded or underlined in the app's teal; a nil `href` clears it.
    fileprivate func showNarratedSentence(href: String?, fragment: String?, underline: Bool) {
        guard let navigator else { return }
        readAlongGeneration += 1
        let generation = readAlongGeneration
        guard let href, let fragment else {
            narratedSentence = nil
            navigator.apply(decorations: [], in: "readalong")
            return
        }
        narratedSentence = (href, fragment, underline)
        let dark = darkPage
        Task { @MainActor in
            guard let locator = await self.narrationLocator(href: href, fragment: fragment),
                  generation == self.readAlongGeneration else { return }
            let tint = Self.readAlongTint(dark: dark, underline: underline)
            let style = Self.highlightStyle(tint: tint, darkPage: dark, style: underline ? "underline" : "highlight")
            navigator.apply(
                decorations: [Decoration(id: "readalong#\(generation)", locator: locator, style: style)],
                in: "readalong"
            )
        }
    }

    /// Turns to the sentence being read unless it already shows.
    fileprivate func followNarratedSentence(href: String, fragment: String?) {
        guard let navigator else { return }
        Task { @MainActor in
            if let fragment, let here = (self.currentLocator ?? navigator.currentLocation)?.href.string,
               ReadAlongBridgeKt.readAlongDocumentIndex(href: href, readingOrder: [here]) == 0,
               case let .success(value) = await navigator.evaluateJavaScript(ReadAlongBridgeKt.readAlongVisibleScript(id: fragment)),
               (value as? Bool) == true {
                return
            }
            guard let locator = await self.narrationLocator(href: href, fragment: fragment) else { return }
            // issue #805 — a page turn curls.
            await self.curlTurner.follow { _ = await navigator.go(to: locator, options: .init()) }
        }
    }

    /// "Read along" from the page on screen: its first narrated sentence, else the next
    /// document that has some.
    @MainActor
    fileprivate func startNarrationHere() async {
        guard let navigator, let publication else { return }
        let href = (currentLocator ?? navigator.currentLocation)?.href.string
            ?? publication.readingOrder.first?.href ?? ""
        var visible: String?
        if let script = ReadAlongBridgeKt.readAlongFirstVisibleScript(href: href),
           case let .success(value) = await navigator.evaluateJavaScript(script) {
            visible = value as? String
        }
        ReadAlongBridgeKt.readAlongStartHere(
            href: href,
            visibleId: visible,
            readingOrder: publication.readingOrder.map { $0.href }
        )
    }

    /// The selection menu's "Read from here". Narrated books read along from the sentence the selection
    /// starts in (else the next); the phone's voice reads from the selected paragraph (issue #611). With
    /// both there and neither playing, the Listen menu asks which.
    @objc fileprivate func readFromHere(_ sender: Any?) {
        guard let navigator else { return }
        let selection = navigator.currentSelection?.locator
        let readingAloud = ReadAloudBridgeKt.readAloudActive()
        let readingAlong = ReadAlongBridgeKt.readAlongActive()
        let canReadAlong = readAlongPlayer != nil && !readingAloud
        let canReadAloud = readAloudSpeaker != nil && !readingAlong
        Task { @MainActor in
            var alongFragment: String?
            var alongHref: String?
            if canReadAlong, let href = selection?.href.string ?? self.currentLocator?.href.string,
               let script = ReadAlongBridgeKt.readAlongSelectionScript(href: href),
               case let .success(value) = await navigator.evaluateJavaScript(script) {
                alongHref = href
                alongFragment = value as? String
            }
            var aloudJson: String?
            if canReadAloud, let selection, let json = try? selection.jsonString() {
                var paragraph: String?
                if case let .success(value) = await navigator.evaluateJavaScript(ReadAloudBridgeKt.readAloudSelectionScript()) {
                    paragraph = value as? String
                }
                aloudJson = ReadAloudBridgeKt.readAloudSelectionLocator(locatorJson: json, cssSelector: paragraph)
            }
            navigator.clearSelection()
            let readAlong: (() -> Void)? = alongFragment.map { id in { ReadAlongBridgeKt.readAlongPlayFrom(href: alongHref ?? "", fragment: id) } }
            let readAloud: (() -> Void)? = aloudJson.map { json in { ReadAloudBridgeKt.readAloudStartAt(locatorJson: json) } }
            if let readAlong, let readAloud, !readingAloud, !readingAlong {
                ReadAloudBridgeKt.readAloudAsk(readAlong: readAlong, readAloud: readAloud)
            } else if let readAlong {
                readAlong()
            } else if let readAloud {
                readAloud()
            }
        }
    }

    /// The same teal as Android's read-along mark.
    fileprivate static func readAlongTint(dark: Bool, underline: Bool) -> UIColor {
        let rgb: (CGFloat, CGFloat, CGFloat) = dark
            ? (0x6F, 0xC2, 0xA9)
            : (underline ? (0x00, 0x69, 0x5C) : (0x2E, 0x9E, 0x86))
        return UIColor(red: rgb.0 / 255, green: rgb.1 / 255, blue: rgb.2 / 255, alpha: 1)
    }
}

private extension EpubReaderViewController {
    static func highlightStyle(tint: UIColor, darkPage: Bool, style: String) -> Decoration.Style {
        let config = Decoration.Style.HighlightConfig(tint: tint, isActive: false)
        switch style {
        case "underline": return .underline(tint: tint)
        case "strikethrough": return Decoration.Style(id: .strikeMark, config: config)
        case "squiggly": return Decoration.Style(id: .squigglyMark, config: config)
        case "invert": return Decoration.Style(id: .invertMark, config: config)
        default:
            return darkPage ? Decoration.Style(id: .strongHighlight, config: config) : .highlight(tint: tint)
        }
    }

    /// issue #811 — X-Ray's underline. Readium's own is a border, and Readium CSS's night mode turns
    /// every border to the text's colour (`border-color: currentcolor !important`), so on a dark
    /// page it came out grey. An inline `!important` keeps the teal.
    static func xrayUnderlineTemplate() -> HTMLDecorationTemplate {
        HTMLDecorationTemplate(layout: .boxes, element: { decoration in
            let tint = (decoration.style.config as? Decoration.Style.HighlightConfig)?.tint ?? .systemTeal
            var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
            tint.getRed(&red, green: &green, blue: &blue, alpha: &alpha)
            let color = "rgb(\(Int(red * 255)), \(Int(green * 255)), \(Int(blue * 255)))"
            return "<div style=\"box-sizing: border-box; border: 0 solid \(color) !important; border-bottom-width: 2px !important;\"/>"
        })
    }

    static func markTemplate(style: String) -> HTMLDecorationTemplate {
        HTMLDecorationTemplate(layout: .boxes, element: { decoration in
            let tint = (decoration.style.config as? Decoration.Style.HighlightConfig)?.tint ?? .yellow
            var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
            tint.getRed(&red, green: &green, blue: &blue, alpha: &alpha)
            let color = "rgb(\(Int(red * 255)), \(Int(green * 255)), \(Int(blue * 255)))"
            let css: String
            switch style {
            case "strikethrough":
                css = "background: linear-gradient(transparent calc(50% - 1px), \(color) calc(50% - 1px), \(color) calc(50% + 1px), transparent calc(50% + 1px));"
            case "squiggly":
                css = "background: linear-gradient(135deg, transparent 40%, \(color) 40%, \(color) 60%, transparent 60%) 0 100% / 6px 4px repeat-x, linear-gradient(45deg, transparent 40%, \(color) 40%, \(color) 60%, transparent 60%) 3px 100% / 6px 4px repeat-x;"
            default:
                css = "background-color: \(color); mix-blend-mode: difference;"
            }
            return "<div style=\"\(css)\"/>"
        })
    }
}

// MARK: issue #611 — read aloud with the phone's voice

extension EpubReaderViewController {
    /// Sets up read aloud for a book that reflows: `:shared`'s controller (the bar, the options),
    /// Readium's synthesizer, and the sentence marked and followed on the page.
    @MainActor
    fileprivate func prepareReadAloud(_ publication: Publication) {
        guard ReadAloudSpeaker.canRead(publication) else { return }
        let speaker = ReadAloudSpeaker(
            publication: publication,
            title: publication.metadata.title ?? "",
            author: publication.metadata.authors.first?.name
        )
        speaker.locateHere = { [weak self] in
            guard let navigator = self?.navigator else { return nil }
            if let first = await navigator.firstVisibleElementLocator() { return first }
            return self?.currentLocator ?? navigator.currentLocation
        }
        let page = ReadAloudSwiftPage(
            show: { [weak self] json, underline in
                DispatchQueue.main.async { self?.showSpokenSentence(json, underline: underline.boolValue) }
            },
            follow: { [weak self] json in
                DispatchQueue.main.async { self?.followSpokenSentence(json) }
            }
        )
        ReadAloudBridgeKt.readAloudOpen(
            serverId: serverId,
            bookId: bookId,
            title: publication.metadata.title ?? "",
            language: speaker.bookLanguage,
            chapterHrefs: flatToc.map { $0.link.href },
            chapterTitles: flatToc.map { $0.link.title ?? $0.link.href },
            engine: speaker.engine,
            page: page,
            inReader: true,
            onState: { [weak speaker] active, playing, chapter in
                speaker?.noteState(active: active.boolValue, playing: playing.boolValue, chapter: chapter)
            }
        )
        speaker.describe()
        readAloudSpeaker = speaker
    }

    /// Marks the sentence being read aloud, in read-along's teal; nil clears it.
    fileprivate func showSpokenSentence(_ json: String?, underline: Bool) {
        guard let navigator else { return }
        readAloudGeneration += 1
        guard let json, let locator = try? Locator(jsonString: json) else {
            navigator.apply(decorations: [], in: "readaloud")
            return
        }
        let dark = darkPage
        let tint = Self.readAlongTint(dark: dark, underline: underline)
        let style = Self.highlightStyle(tint: tint, darkPage: dark, style: underline ? "underline" : "highlight")
        navigator.apply(
            decorations: [Decoration(id: "readaloud#\(readAloudGeneration)", locator: locator, style: style)],
            in: "readaloud"
        )
    }

    /// Turns to the sentence being read aloud.
    fileprivate func followSpokenSentence(_ json: String) {
        guard let navigator, let locator = try? Locator(jsonString: json) else { return }
        // issue #805 — a page turn curls.
        Task { @MainActor in await self.curlTurner.follow { _ = await navigator.go(to: locator, options: .init()) } }
    }
}

// MARK: issue #870 — Read Along (AI) with the book's paired audiobook

extension EpubReaderViewController {
    /// Sets up Read Along (AI) for a book that reflows: `:shared`'s controller (the matching, the
    /// bar, the saved timings), with whisper.cpp, the audiobook's sound, the book's sentences and
    /// where the page is.
    @MainActor
    fileprivate func prepareReadAlongAi(_ publication: Publication) {
        guard publication.metadata.layout != .fixed else { return }
        let sound = ReadAlongAiSound()
        readAlongAiSound = sound
        let language = publication.metadata.language
        let page = ReadAloudSwiftPage(
            show: { [weak self] json, underline in
                DispatchQueue.main.async { self?.showListenedSentence(json, underline: underline.boolValue) }
            },
            follow: { [weak self] json in
                DispatchQueue.main.async { self?.followSpokenSentence(json) }
            }
        )
        let swift = ReadAlongAiSwift(
            pcm: { url, authHeader, from, to, done in
                sound.read(url: url, authHeader: authHeader, from: from.doubleValue, to: to.doubleValue) { _ = done($0) }
            },
            sentences: { done in
                Task.detached(priority: .utility) {
                    done(await ReadAlongAiSentences.find(in: publication, language: language))
                }
            },
            audio: { [weak self] authHeader in
                let player = ReadAlongAudioPlayer(authHeader: authHeader)
                player.listener = .readAlongAi
                self?.readAlongAiPlayer?.release()
                self?.readAlongAiPlayer = player
                return player.audio
            },
            page: page,
            here: { [weak self] done in
                Task { @MainActor in
                    guard let navigator = self?.navigator else {
                        done(nil)
                        return
                    }
                    var here = await navigator.firstVisibleElementLocator()
                    // Readium Swift's first visible element has no progression: its first
                    // sentence, found like the book's sentences, has one that compares with
                    // theirs. Failing that, the page's own place.
                    if let visible = here, visible.locations.progression == nil {
                        here = await ReadAlongAiSentences.first(in: publication, from: visible, language: language)
                            ?? navigator.currentLocation ?? self?.currentLocator ?? visible
                    }
                    done(try? here?.jsonString())
                }
            }
        )
        ReadAlongAiBridgeKt.readAlongAiOpen(
            serverId: serverId,
            bookId: bookId,
            language: language?.code.bcp47,
            readingOrder: publication.readingOrder.map { $0.href },
            identifier: publication.metadata.identifier,
            swift: swift
        )
    }

    /// Marks the sentence being heard, in read-along's teal; nil clears it.
    fileprivate func showListenedSentence(_ json: String?, underline: Bool) {
        guard let navigator else { return }
        readAlongAiGeneration += 1
        guard let json, let locator = try? Locator(jsonString: json) else {
            navigator.apply(decorations: [], in: "readalongai")
            return
        }
        let dark = darkPage
        let tint = Self.readAlongTint(dark: dark, underline: underline)
        let style = Self.highlightStyle(tint: tint, darkPage: dark, style: underline ? "underline" : "highlight")
        navigator.apply(
            decorations: [Decoration(id: "readalongai#\(readAlongAiGeneration)", locator: locator, style: style)],
            in: "readalongai"
        )
    }
}
