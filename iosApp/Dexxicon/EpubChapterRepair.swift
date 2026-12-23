import Foundation
import ReadiumShared
import SharedKit

/// issue #889: a chapter that isn't well-formed XML shows the web view's red error box instead of
/// its text, so every XHTML file of a book goes through the shared repair (`ChapterRepair`, which
/// leaves a good one alone), the same as Android's `PublicationStreamer`. Files the book declares
/// as `text/html` are read as HTML, which forgives anything.
enum EpubChapterRepair {
    static func apply(manifest: Manifest, container: inout Container) {
        let chapters = Set(
            (manifest.readingOrder + manifest.resources)
                .filter { $0.mediaType?.matches(.xhtml) == true }
                .map { $0.url().anyURL.normalized.string }
        )
        guard !chapters.isEmpty else { return }
        container = TransformingContainer(container: container) { href, resource in
            guard chapters.contains(href.anyURL.removingFragment().normalized.string) else { return resource }
            return resource.map { ChapterRepairBridgeKt.repairedEpubChapter(chapter: $0) ?? $0 }
        }
    }
}
