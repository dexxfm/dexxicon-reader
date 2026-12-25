import UIKit
import SharedKit

/// The comic reader's outer owner on iOS: opens the book, resolves where to start via
/// `ComicProgressBridge`, and embeds `:shared`'s `ComicReader` — chrome *and* pages. Since
/// issue #464 the pages are drawn by that shared Compose code (one zoomable surface per spread,
/// guided view included, the same code Android runs), so all this class does past opening the
/// book is answer its page requests with each page's encoded image.
///
/// Reads page images straight from the comic (`ComicFile`: a CBZ or a CBR, here or still on its
/// server), or, for a comic served page by page (issue #349), from the server's own pages. Comics used to go
/// through Readium's `EPUBNavigatorViewController`, which never painted anything for them on a
/// real device (issue #179).
final class ComicPagerViewController: UIViewController {
    private let url: URL
    private let authHeader: String?
    private let title_: String
    private let serverId: String
    private let bookId: String
    private let digestUrl: String?

    /// The comic's pages, in natural (ascending filename) reading order. Reading direction is the
    /// shared reader's own live setting ("Right-to-left"), applied when it lays pages out.
    private var pages: ComicPages?

    /// issue #349 — a comic served page by page (a Kavita chapter made of several files): its
    /// image URL with `{pageNumber}` (0-based) and its page count, from `:shared`. Nil for a
    /// normal archive.
    private var streamTemplate: String?
    private var streamCount = 0
    /// issue #353 — the number the server gives the first page: 0, or 1 for Stump.
    private var streamFirstPage = 0

    /// How many pages this comic has, whichever way it's read.
    private var pageCount: Int { streamTemplate != nil ? streamCount : pages?.count ?? 0 }

    private var left = false

    private let loadingIndicator = UIActivityIndicatorView(style: .large)

    /// `isManga` is no longer read here: the shared reader takes right-to-left from the reader
    /// preferences, as it did before (the old pager's own default was overwritten by the first
    /// preferences push).
    init(url: URL, authHeader: String?, isManga: Bool, title: String, serverId: String, bookId: String, digestUrl: String?) {
        self.url = url
        self.authHeader = authHeader
        self.title_ = title
        self.serverId = serverId
        self.bookId = bookId
        self.digestUrl = digestUrl
        super.init(nibName: nil, bundle: nil)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) {
        fatalError("init(coder:) is not supported")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black

        loadingIndicator.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(loadingIndicator)
        NSLayoutConstraint.activate([
            loadingIndicator.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            loadingIndicator.centerYAnchor.constraint(equalTo: view.centerYAnchor),
        ])
        loadingIndicator.startAnimating()

        Task { await loadPages() }
    }

    /// issue #923 — a comic still downloading stops when its reader is left.
    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        guard isBeingDismissed || navigationController?.isBeingDismissed == true || parent == nil else { return }
        left = true
        pages?.close()
    }

    deinit { pages?.close() }

    @MainActor
    private func loadPages() async {
        // issue #349 — no single file to open: every page comes from the server as it's shown.
        if let template = MainViewControllerKt.comicPageStreamTemplate(serverId: serverId, bookId: bookId) {
            let count = Int(MainViewControllerKt.comicPageStreamCount(serverId: serverId, bookId: bookId))
            guard count > 0 else {
                showError("This comic has no readable pages.")
                return
            }
            streamTemplate = template
            streamCount = count
            streamFirstPage = Int(MainViewControllerKt.comicPageStreamFirstPage(serverId: serverId, bookId: bookId))
            let initialPage = await initialPageFromBridge()
            embedReader(initialPage: (initialPage ?? 1).clamped(to: 1...count))
            return
        }

        // issue #707 — the server's place is asked for while the comic opens, not after.
        async let place = initialPageFromBridge()
        guard let pages = try? await ComicFile.open(url: url, authHeader: authHeader) else {
            NSLog("[ComicPager] couldn't open \(url)")
            showError("Couldn't open this comic.")
            return
        }
        // The reader may have been left while the comic was on its way.
        guard !left else {
            pages.close()
            return
        }
        self.pages = pages
        guard pages.count > 0 else {
            showError("This comic has no readable pages.")
            return
        }

        let initialPage = await place
        embedReader(initialPage: (initialPage ?? 1).clamped(to: 1...pages.count))
    }

    /// issue #183: ComicProgressBridge already resolved the local-vs-server position — see
    /// PdfProgressBridge's own reasoning, the same shape one level simpler (a plain page,
    /// not a locator JSON, since there's no real Readium Locator here at all).
    private func initialPageFromBridge() async -> Int? {
        await withCheckedContinuation { (continuation: CheckedContinuation<Int?, Never>) in
            MainViewControllerKt.comicProgressBridge().initialPage(
                serverId: serverId, bookId: bookId, digestUrl: digestUrl
            ) { page in
                continuation.resume(returning: (page?.int32Value).map(Int.init))
            }
        }
    }

    /// Embeds `:shared`'s `ComicReader` as this view controller's sole child, replacing the
    /// loading indicator. It asks for pages (1-based) as it needs them.
    private func embedReader(initialPage: Int) {
        OpenBookTraceBridgeKt.openBookFileReady()
        loadingIndicator.stopAnimating()
        loadingIndicator.removeFromSuperview()

        let reader = MainViewControllerKt.ComicReaderViewController(
            title: title_,
            pageCount: Int32(pageCount),
            initialPage: Int32(initialPage),
            loadPage: { [weak self] page, completion in
                let index = Int(page.int32Value) - 1
                Task {
                    let data = await self?.pageData(at: index)
                    _ = completion(data)
                }
            },
            serverId: serverId,
            bookId: bookId,
            onBack: { [weak self] in self?.dismiss(animated: true) },
            onFullscreenChange: { [weak self] fullscreen in
                guard let self else { return }
                FullScreenReaderPresentation.setFullscreen(fullscreen.boolValue, for: self)
            }
        )
        addChild(reader)
        reader.view.frame = view.bounds
        reader.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(reader.view)
        reader.didMove(toParent: self)
    }

    /// One page's encoded image (0-based [index]), or nil if it can't be read.
    private func pageData(at index: Int) async -> Data? {
        if let template = streamTemplate {
            return await streamedPageData(template: template, index: index)
        }
        guard let pages, (0..<pages.count).contains(index) else { return nil }
        do {
            return try await pages.data(at: index)
        } catch {
            NSLog("[ComicPager] failed to read page \(index): \(error)")
            return nil
        }
    }

    /// issue #349 — one page of a page-streamed comic, straight from the server (the URL
    /// carries its own key, so no auth header is needed; the bearer is sent anyway when known).
    private func streamedPageData(template: String, index: Int) async -> Data? {
        guard (0..<streamCount).contains(index),
              let url = URL(string: template.replacingOccurrences(of: "{pageNumber}", with: String(index + streamFirstPage)))
        else { return nil }
        var request = URLRequest(url: url)
        if let authHeader { request.setValue(authHeader, forHTTPHeaderField: "Authorization") }
        do {
            let (data, response) = try await URLSession.shared.data(for: request)
            guard (response as? HTTPURLResponse)?.statusCode == 200 else {
                NSLog("[ComicPager] page \(index) answered \((response as? HTTPURLResponse)?.statusCode ?? -1)")
                return nil
            }
            return data
        } catch {
            NSLog("[ComicPager] page \(index) failed: \(error)")
            return nil
        }
    }

    private func showError(_ message: String) {
        OpenBookTraceBridgeKt.openBookFailed()
        loadingIndicator.stopAnimating()
        loadingIndicator.removeFromSuperview()

        let label = UILabel()
        label.text = message
        label.textColor = .white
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
}

extension ComicPagerViewController {
    /// Presents the reader full-screen, dismissed by the standard edge-swipe gesture (issue
    /// #176) — same shape as `EpubReaderViewController.presentable`. `hidesNavigationBar: true`
    /// (issue #183) — the shared chrome draws its own `BackPill`.
    static func presentable(
        url: URL, authHeader: String?, isManga: Bool, title: String,
        serverId: String, bookId: String, digestUrl: String?
    ) -> UIViewController {
        let pager = ComicPagerViewController(
            url: url, authHeader: authHeader, isManga: isManga, title: title,
            serverId: serverId, bookId: bookId, digestUrl: digestUrl
        )
        return FullScreenReaderPresentation.wrap(pager, hidesNavigationBar: true)
    }
}

private extension Comparable {
    func clamped(to range: ClosedRange<Self>) -> Self {
        // Fully qualified — an unqualified `min`/`max` inside an extension on a Comparable
        // type resolves to that type's own `.min`/`.max` static members (e.g. `Int.min`)
        // ahead of the global `min(_:_:)`/`max(_:_:)` functions this actually wants.
        Swift.min(Swift.max(self, range.lowerBound), range.upperBound)
    }
}
