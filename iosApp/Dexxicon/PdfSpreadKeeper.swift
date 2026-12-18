import PDFKit
import ReadiumNavigator
import SharedKit

/// issue #809 — Readium shows a PDF two pages at a time while the screen is wider than tall
/// (its spread setting, Auto by default), and rebuilds its PDF view at its own position (the
/// left page) when the device turns, so two pages becoming one showed the earlier page. This
/// notes the pages on screen after every turn and, once Readium has rebuilt its view for the new
/// size, moves to the page the shared `SpreadLayoutAnchor` picks: the furthest page of the spread
/// going to one page, the spread holding the page going to two, and back where it started when
/// the device turns back without a page turned.
///
/// Paged PDFs only: in a scrolling PDF several pages show at once, and Readium's own position
/// (the top page) stays.
@MainActor
final class PdfSpreadKeeper {
    private let anchor = SpreadLayoutAnchor<KotlinInt>()
    private weak var pdfView: PDFView?
    private var shown: [Int] = []
    /// The size is changing: the pages on screen before it, waiting for Readium's new view.
    private var changing = false
    private var rebuilt = false
    /// A move made for the new layout, whose arrival isn't a page turn.
    private var arriving = false

    /// A change of size is under way: the page for the new layout isn't settled yet.
    var isChanging: Bool { changing || arriving }

    /// Readium made (or remade) its PDF view.
    func setUp(_ view: PDFView) {
        pdfView = view
        if changing { rebuilt = true }
    }

    /// The view is about to change size (the device turns, a window resizes).
    func sizeWillChange() {
        guard let view = pdfView, !Self.scrolls(view) else { return }
        let pages = Self.visiblePages(view)
        if !pages.isEmpty { shown = pages }
        changing = true
        rebuilt = false
    }

    /// The size change is over. Readium rebuilds its view only for an automatic spread; if it
    /// didn't, there's nothing to correct.
    func sizeDidChange() {
        Task { [weak self] in
            try? await Task.sleep(nanoseconds: 1_000_000_000)
            guard let self, self.changing, !self.rebuilt else { return }
            self.changing = false
        }
    }

    /// The page changed. Returns the page number to go to for a change of layout, if any.
    func locationChanged() -> Int? {
        guard let view = pdfView else { return nil }
        let pages = Self.visiblePages(view)
        guard !pages.isEmpty else { return nil }
        if changing {
            guard rebuilt else { return nil }
            changing = false
            rebuilt = false
            let twoUp = view.displayMode == .twoUp
            guard !shown.isEmpty, !Self.scrolls(view) else {
                note(pages, byLayout: true)
                return nil
            }
            let keep = Int(anchor.toKeep(pages: shown.map { KotlinInt(int: Int32($0)) }, twoPage: twoUp).int32Value)
            let there = twoUp ? pages.contains(keep) : pages == [keep]
            if there {
                note(pages, byLayout: true)
                return nil
            }
            arriving = true
            return keep
        }
        if arriving {
            arriving = false
            note(pages, byLayout: true)
            return nil
        }
        note(pages, byLayout: pages == shown)
        return nil
    }

    private func note(_ pages: [Int], byLayout: Bool) {
        shown = pages
        anchor.arrived(pages: pages.map { KotlinInt(int: Int32($0)) }, byLayout: byLayout)
    }

    /// Readium pages one page at a time with PDFKit's page view controller, whose display mode reads
    /// as a continuous one: only a continuous mode without it scrolls.
    private static func scrolls(_ view: PDFView) -> Bool {
        !view.isUsingPageViewController &&
            (view.displayMode == .singlePageContinuous || view.displayMode == .twoUpContinuous)
    }

    private static func visiblePages(_ view: PDFView) -> [Int] {
        // One page at a time: the page view controller may hold its neighbours ready.
        if view.isUsingPageViewController || view.displayMode == .singlePage {
            return view.currentPage?.pageRef.map { [$0.pageNumber] } ?? []
        }
        return Array(Set(view.visiblePages.compactMap { $0.pageRef?.pageNumber })).sorted()
    }
}
