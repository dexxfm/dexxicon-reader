import Foundation
import ReadiumNavigator
import ReadiumShared
import SharedKit

/// issue #809 — keeps the right page on screen when an EPUB goes between one and two pages
/// (turning the device, resizing an iPad window). Readium keeps its own position, which is the
/// first page of a spread, so two pages becoming one showed the earlier page. This notes what's
/// on screen after every turn and picks the page to show with the shared `SpreadLayoutAnchor`,
/// as Android's `EpubSpreadKeeper` does:
///
/// - flowing text: the words at the top of each page (CSS column) on screen, from the shared
///   `epubColumnAnchorsScript`, which Readium finds again once the chapter has reflowed;
/// - fixed layout: the reading-order pages Readium's viewport shows.
@MainActor
final class EpubSpreadKeeper {
    private let words = SpreadLayoutAnchor<EpubTextAnchor>()
    private let pages = SpreadLayoutAnchor<KotlinInt>()
    private var spread: Bool?
    private var shownWords: (href: String, anchors: [EpubTextAnchor])?
    private var shownPages: [Int]?
    /// Where a change of layout goes, until it has been there (a newer change can cut it short):
    /// a place in the text, or a fixed-layout page's reading-order index.
    private var pending: Locator?
    private var pendingPage: Int?
    /// A change of layout is under way: what's on screen isn't noted meanwhile.
    private var changing = false
    private var measureTask: Task<Void, Never>?
    private var changeTask: Task<Void, Never>?

    /// The page settled: note what's on screen once it has had a moment to lay out.
    func locationChanged(navigator: EPUBNavigatorViewController, publication: Publication) {
        measureTask?.cancel()
        measureTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 350_000_000)
            guard let self, !Task.isCancelled, !self.changing else { return }
            await self.measure(navigator: navigator, publication: publication, byLayout: false)
        }
    }

    /// The layout is about to show two pages (`toSpread`) or one: once Readium has laid it out,
    /// go to the page that should show.
    func layoutWillChange(toSpread: Bool, navigator: EPUBNavigatorViewController, publication: Publication) {
        let from = spread
        spread = toSpread
        guard let from, from != toSpread else { return }
        keep(toSpread: toSpread, navigator: navigator, publication: publication)
        changing = true
        measureTask?.cancel()
        changeTask?.cancel()
        changeTask = Task { [weak self] in
            // Readium reflows (or rebuilds its spreads) and restores its own position first.
            try? await Task.sleep(nanoseconds: 700_000_000)
            guard let self, !Task.isCancelled else { return }
            if let page = self.pendingPage, publication.readingOrder.indices.contains(page) {
                self.pending = await publication.locate(publication.readingOrder[page])
            }
            guard !Task.isCancelled else { return }
            if let pending = self.pending {
                _ = await navigator.go(to: pending, options: .init())
            }
            try? await Task.sleep(nanoseconds: 400_000_000)
            guard !Task.isCancelled else { return }
            await self.measure(navigator: navigator, publication: publication, byLayout: true)
            self.changing = false
        }
    }

    private func keep(toSpread: Bool, navigator: EPUBNavigatorViewController, publication: Publication) {
        if publication.metadata.layout == .fixed {
            guard let shown = shownPages, !shown.isEmpty else { return }
            pendingPage = Int(pages.toKeep(pages: shown.map { KotlinInt(int: Int32($0)) }, twoPage: toSpread).int32Value)
            pending = nil
            return
        }
        // A different chapter since: Readium's own position is all there is.
        guard let current = navigator.currentLocation, let shown = shownWords,
              shown.href == current.href.string, !shown.anchors.isEmpty
        else { return }
        let keep = words.toKeep(pages: shown.anchors, twoPage: toSpread)
        var locator = current
        locator.locations.otherLocations.removeValue(forKey: "cssSelector")
        locator.text = Locator.Text(before: keep.before, highlight: keep.highlight)
        pending = locator
    }

    private func measure(navigator: EPUBNavigatorViewController, publication: Publication, byLayout: Bool) async {
        guard let twoPages = spread else { return }
        if byLayout {
            pending = nil
            pendingPage = nil
        }
        if publication.metadata.layout == .fixed {
            let indexes = (navigator.viewport?.resources ?? [])
                .compactMap { publication.readingOrder.firstIndexWithHREF($0.href) }
                .sorted()
            guard !indexes.isEmpty else { return }
            let shown = twoPages ? indexes : [indexes[0]]
            let samePage = shown == shownPages
            shownPages = shown
            pages.arrived(pages: shown.map { KotlinInt(int: Int32($0)) }, byLayout: byLayout || samePage)
            return
        }
        guard let href = navigator.currentLocation?.href.string,
              case let .success(value) = await navigator.evaluateJavaScript(EpubColumnAnchorsKt.epubColumnAnchorsScript())
        else { return }
        let shown = EpubColumnAnchorsKt.parseEpubColumnAnchors(raw: value as? String)
        guard !shown.isEmpty else { return }
        let samePage = shownWords.map { $0.href == href && $0.anchors.first == shown.first } ?? false
        shownWords = (href, shown)
        words.arrived(pages: shown, byLayout: byLayout || samePage)
    }
}
