import CarPlay
import SharedKit

/// CarPlay's scene delegate (issue #119, browse tree added issue #240). Root template is a
/// library browse list — Continue listening / Downloaded / All audiobooks, mirroring Android
/// Auto's own browse tree (issue #118) — selecting a book starts playback and pushes
/// `CPNowPlayingTemplate.shared`, which auto-populates itself from the exact same
/// `MPNowPlayingInfoCenter`/`MPRemoteCommandCenter` state `AudiobookPlaybackController.swift`
/// already publishes for the lock screen/Control Center (issue #114) — no separate data layer
/// needed for that part, and no custom Now Playing buttons here either: this app's lock-screen
/// surface deliberately exposes only play/pause and skip-forward-30/skip-back-15 (chapter nav
/// stays in-app-only — see `AudiobookPlaybackController.configureRemoteCommands()`'s own
/// comment), and `CPNowPlayingTemplate` inherits that same restraint for free.
///
/// The browse tree itself (issue #240) is a real, new Swift UI built on `CarPlayLibraryBridge`
/// (`:shared`) — see that class's own doc comment for the query logic and the deliberate,
/// scoped-down differences from Android Auto's tree.
@objc(CarPlaySceneDelegate)
final class CarPlaySceneDelegate: UIResponder, CPTemplateApplicationSceneDelegate {
    private var interfaceController: CPInterfaceController?
    private var followsProfile = false
    /// The open profile's, so asked for each time (issue #937).
    private var libraryBridge: CarPlayLibraryBridge { MainViewControllerKt.carPlayLibraryBridge() }
    /// Keeps each row's `UIImage` cache alive for the lifetime of the list — `CPListItem`
    /// itself has no image cache of its own, and covers are re-fetched on every reload
    /// otherwise (e.g. reconnecting the CarPlay scene).
    private var coverCache: [String: UIImage] = [:]
    /// issue #611 — the book the car is having read aloud by the phone's voice.
    private var readAloudSpeaker: ReadAloudSpeaker?

    func templateApplicationScene(
        _ templateApplicationScene: CPTemplateApplicationScene,
        didConnect interfaceController: CPInterfaceController
    ) {
        self.interfaceController = interfaceController
        configureNowPlayingButtons()
        loadLibrary()
        // issue #937 — the car lists the books of whichever profile is open.
        if !followsProfile {
            followsProfile = true
            MainViewControllerKt.onProfileOpened { [weak self] in
                guard let self, self.interfaceController != nil else { return }
                self.loadLibrary()
            }
        }
    }

    func templateApplicationScene(
        _ templateApplicationScene: CPTemplateApplicationScene,
        didDisconnectInterfaceController interfaceController: CPInterfaceController
    ) {
        self.interfaceController = nil
    }

    // MARK: browse tree

    private func loadLibrary() {
        // A visible root immediately, even before the three lists resolve — CarPlay has no
        // built-in loading state for CPListTemplate the way CPNowPlayingTemplate has for
        // playback, so an empty-sections template is the closest equivalent.
        interfaceController?.setRootTemplate(
            CPListTemplate(title: "Dexxicon Reader", sections: []),
            animated: false,
            completion: nil
        )

        let group = DispatchGroup()
        var continueListening: [CarPlayAudiobookCard] = []
        var downloaded: [CarPlayAudiobookCard] = []
        var all: [CarPlayAudiobookCard] = []
        var readAloud: [CarPlayAudiobookCard] = []

        group.enter()
        libraryBridge.continueListening { cards in
            continueListening = cards
            group.leave()
        }
        group.enter()
        libraryBridge.downloaded { cards in
            downloaded = cards
            group.leave()
        }
        group.enter()
        libraryBridge.allAudiobooks { cards in
            all = cards
            group.leave()
        }
        group.enter()
        libraryBridge.readAloudBooks { cards in
            readAloud = cards
            group.leave()
        }

        group.notify(queue: .main) { [weak self] in
            self?.presentLibrary(continueListening: continueListening, downloaded: downloaded, all: all, readAloud: readAloud)
        }
    }

    /// issue #240 (requested live): one tab per list, instead of three stacked sections in a
    /// single scrolling list — easier to parse at a glance while driving, and each tab keeps
    /// its own scroll position when switching back to it, unlike sections in one long list.
    private func presentLibrary(
        continueListening: [CarPlayAudiobookCard],
        downloaded: [CarPlayAudiobookCard],
        all: [CarPlayAudiobookCard],
        readAloud: [CarPlayAudiobookCard]
    ) {
        var tabs: [CPListTemplate] = []
        if !continueListening.isEmpty {
            tabs.append(tab(title: "Continue listening", cards: continueListening))
        }
        if !downloaded.isEmpty {
            tabs.append(tab(title: "Downloaded", cards: downloaded))
        }
        if !all.isEmpty {
            tabs.append(tab(title: "All audiobooks", cards: all))
        }
        // issue #611 — EPUBs read aloud by the phone's voice, as Android Auto's "Read aloud" folder.
        if !readAloud.isEmpty {
            tabs.append(tab(title: "Read aloud", cards: readAloud, readAloud: true))
        }
        if tabs.isEmpty {
            // No content anywhere — a tab bar needs at least one tab, so fall back to a plain
            // empty list rather than an invalid zero-tab CPTabBarTemplate.
            interfaceController?.setRootTemplate(
                CPListTemplate(title: "Dexxicon Reader", sections: []),
                animated: true,
                completion: nil
            )
            return
        }
        interfaceController?.setRootTemplate(
            CPTabBarTemplate(templates: tabs),
            animated: true,
            completion: nil
        )
    }

    private func tab(title: String, cards: [CarPlayAudiobookCard], readAloud: Bool = false) -> CPListTemplate {
        let template = CPListTemplate(
            title: title,
            sections: [CPListSection(items: cards.map { listItem(for: $0, readAloud: readAloud) }, header: nil, sectionIndexTitle: nil)]
        )
        template.tabTitle = title
        return template
    }

    private func listItem(for card: CarPlayAudiobookCard, readAloud: Bool) -> CPListItem {
        let item = CPListItem(text: card.title, detailText: card.author)
        if let progress = card.progress?.doubleValue {
            item.playbackProgress = CGFloat(progress)
        }
        item.handler = { [weak self] _, completion in
            if readAloud {
                self?.readAloud(serverId: card.serverId, bookId: card.bookId, completion: completion)
            } else {
                self?.play(serverId: card.serverId, bookId: card.bookId, completion: completion)
            }
        }
        if let cached = coverCache[card.coverUrl ?? ""] {
            item.setImage(cached)
        } else if let urlString = card.coverUrl, let url = URL(string: urlString) {
            loadCover(url: url, authHeader: card.coverAuthHeader) { [weak self, weak item] image in
                guard let self, let item, let image else { return }
                self.coverCache[urlString] = image
                item.setImage(image)
            }
        }
        return item
    }

    /// issue #240: real bug found live — every cover silently failed to load, for every book,
    /// with no error surfaced anywhere. This was a plain unauthenticated request; these servers
    /// require an `Authorization` header for cover art the same as any other acquisition URL
    /// (see `AudiobookPlaybackController.loadCoverIfNeeded`'s identical pattern) — `card
    /// .coverAuthHeader` is resolved server-side in `CarPlayLibraryBridge`, the same way.
    private func loadCover(url: URL, authHeader: String?, completion: @escaping (UIImage?) -> Void) {
        var request = URLRequest(url: url)
        if let authHeader { request.setValue(authHeader, forHTTPHeaderField: "Authorization") }
        URLSession.shared.dataTask(with: request) { data, _, _ in
            // issue #240: CPListItem.maximumImageSize is the documented target — CarPlay
            // renders whatever's provided at whatever size it already is, undersized or
            // oversized, so downscaling here (cheap, cover art is never that large to begin
            // with) avoids handing CarPlay a full-resolution image for a thumbnail-sized cell.
            let image = data.flatMap { UIImage(data: $0) }
                .map { CarPlaySceneDelegate.resized($0, to: CPListItem.maximumImageSize) }
            DispatchQueue.main.async { completion(image) }
        }.resume()
    }

    private static func resized(_ image: UIImage, to targetSize: CGSize) -> UIImage {
        let scale = min(targetSize.width / image.size.width, targetSize.height / image.size.height, 1)
        guard scale < 1 else { return image }
        let newSize = CGSize(width: image.size.width * scale, height: image.size.height * scale)
        let renderer = UIGraphicsImageRenderer(size: newSize)
        return renderer.image { _ in image.draw(in: CGRect(origin: .zero, size: newSize)) }
    }

    // MARK: Now Playing buttons

    /// issue #240 (requested live, explicitly *not* a sleep timer — "doesn't make sense in a
    /// car"): a playback-speed button on the Now Playing screen. `CPNowPlayingPlaybackRateButton`
    /// is a system-provided button that displays whatever rate the app is currently publishing
    /// (the same `MPNowPlayingInfoPropertyPlaybackRate` `AudiobookPlaybackController` already
    /// sets) and calls this handler on tap — cycling through the list is entirely up to the app.
    /// Same speed steps as the in-app player's own speed sheet
    /// (`core/datastore/PlayerPreferencesStore.kt`'s `PLAYBACK_SPEEDS`) — kept as a plain Swift
    /// constant rather than exposed through the KMP bridge, since this is the only place on iOS
    /// that needs the *list*, not just the current value.
    private static let playbackSpeeds: [Float] = [0.8, 1.0, 1.2, 1.5, 1.75, 2.0, 3.0]

    private func configureNowPlayingButtons() {
        let speedButton = CPNowPlayingPlaybackRateButton { [weak self] _ in
            self?.cycleSpeed()
        }
        CPNowPlayingTemplate.shared.updateNowPlayingButtons([speedButton])
    }

    private func cycleSpeed() {
        let speeds = CarPlaySceneDelegate.playbackSpeeds
        let current = AudiobookPlaybackController.shared.state.speed
        let currentIndex = speeds.firstIndex { abs($0 - current) < 0.01 } ?? speeds.firstIndex(of: 1.0)!
        let next = speeds[(currentIndex + 1) % speeds.count]
        AudiobookPlaybackController.shared.setSpeed(next)
    }

    // MARK: playback

    private func play(serverId: String, bookId: String, completion: @escaping () -> Void) {
        libraryBridge.resolve(serverId: serverId, bookId: bookId) { [weak self] playable in
            defer { completion() }
            guard let self, let playable else { return }
            let book = AudiobookPlaybackController.Book(
                serverId: playable.serverId,
                bookId: playable.bookId,
                title: playable.title,
                author: playable.author,
                narrator: playable.narrator,
                coverUrl: playable.coverUrl,
                durationMs: playable.durationMs,
                chapters: playable.chapters.map {
                    AudiobookPlaybackController.ChapterInfo(title: $0.title, startMs: $0.startMs)
                },
                digestUrl: playable.digestUrl,
                tracks: playable.tracks.map {
                    AudiobookPlaybackController.Track(url: $0.url, startMs: $0.startMs)
                }
            )
            AudiobookPlaybackController.shared.start(book: book, authHeader: playable.authHeader)
            self.showNowPlaying()
        }
    }

    /// issue #611 — reads an EPUB aloud with the phone's voice from where it was last read to; the
    /// lock screen's controls (and so Now Playing here) are its while it reads.
    private func readAloud(serverId: String, bookId: String, completion: @escaping () -> Void) {
        libraryBridge.resolveReadAloud(serverId: serverId, bookId: bookId) { [weak self] book in
            guard let self, let book, let url = URL(string: book.url) else {
                completion()
                return
            }
            Task { @MainActor in
                defer { completion() }
                guard let publication = await ReadAloudSpeaker.openPublication(url: url, authHeader: book.authHeader),
                      ReadAloudSpeaker.canRead(publication) else { return }
                self.readAloudSpeaker?.stopNow()
                let speaker = ReadAloudSpeaker(publication: publication, title: book.title, author: book.author)
                let chapters = ReadAloudSpeaker.chapters(of: publication)
                ReadAloudBridgeKt.readAloudOpen(
                    serverId: book.serverId,
                    bookId: book.bookId,
                    title: book.title,
                    language: speaker.bookLanguage,
                    chapterHrefs: chapters.hrefs,
                    chapterTitles: chapters.titles,
                    engine: speaker.engine,
                    page: nil,
                    inReader: false,
                    onState: { [weak speaker] active, playing, chapter in
                        speaker?.noteState(active: active.boolValue, playing: playing.boolValue, chapter: chapter)
                    }
                )
                speaker.describe()
                self.readAloudSpeaker = speaker
                if let saved = book.locatorJson {
                    ReadAloudBridgeKt.readAloudStartAt(locatorJson: saved)
                } else {
                    ReadAloudBridgeKt.readAloudStartHere()
                }
                self.showNowPlaying()
            }
        }
    }

    /// issue #240: real crash confirmed via crash log — `CPNowPlayingTemplate.shared` is a
    /// singleton, so playing a second book after already having pushed it once threw
    /// `"Pushing the same template instance more than once is not supported."` `pushTemplate`
    /// is only safe the first time; once it's already somewhere in the stack (the user picked
    /// a book, went back to the browse tabs, then picked another), `popToTemplate` brings the
    /// same instance back to the front instead of pushing a duplicate.
    private func showNowPlaying() {
        guard let interfaceController else { return }
        let alreadyPushed = interfaceController.templates.contains { $0 === CPNowPlayingTemplate.shared }
        if alreadyPushed {
            interfaceController.pop(to: CPNowPlayingTemplate.shared, animated: true, completion: nil)
        } else {
            interfaceController.pushTemplate(CPNowPlayingTemplate.shared, animated: true, completion: nil)
        }
    }
}
