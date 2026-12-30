import AVFoundation
import MediaPlayer
import SharedKit
import UIKit

/// The audiobook engine itself (issue #114) — a process-lifetime singleton, deliberately
/// decoupled from `AudiobookPlayerViewController`'s own lifecycle. This is the real
/// architectural point of `MPNowPlayingInfoCenter`/background audio: like Android's
/// `PlaybackService` (a genuinely separate `MediaLibraryService`, not tied to any screen),
/// playback has to keep running — lock-screen controls, AirPlay, sleep timer, position
/// saving — after the reader screen is dismissed, or lock-screen controls would be pointless.
/// The view controller is a thin, replaceable UI over whatever this controller is doing; it
/// attaches an observer while visible and detaches it on the way out, never stopping playback
/// itself.
///
/// No Readium involvement at all (see issue #114's own research) — Android's real player
/// bypasses Readium for audio entirely (a plain stream URL + ExoPlayer, chapters from server
/// metadata, not a parsed Readium manifest), so this mirrors that architecture with `AVPlayer`
/// instead, not Readium Swift's `AudioNavigator` (which expects a real multi-resource
/// Readium/ZAB `Publication` this app's servers don't actually produce).
/// issue #611 — the phone's voice reading a book aloud, while it has the lock screen's controls.
protocol ReadAloudRemote: AnyObject {
    func remotePlay()
    func remotePause()
    func remoteTogglePlay()
    func remoteNext()
    func remotePrevious()
    /// An audiobook is starting: reading aloud stops.
    func yieldToAudiobook()
}

final class AudiobookPlaybackController: NSObject {
    static let shared = AudiobookPlaybackController()

    /// issue #611 — reading aloud has the lock screen, Control Center, headphones and CarPlay: their
    /// play/pause go to it, and their track buttons move by a sentence. Nil when the audiobook has them.
    private weak var readAloud: ReadAloudRemote?

    struct Book {
        let serverId: String
        let bookId: String
        let title: String
        let author: String?
        let narrator: String?
        let coverUrl: String?
        let durationMs: Int64
        let chapters: [ChapterInfo]
        let digestUrl: String
        /// issue #352 — the files of a multi-file book, in order; empty for a single file.
        var tracks: [Track] = []
    }

    struct Track {
        let url: String
        let startMs: Int64
    }

    struct ChapterInfo {
        let title: String
        let startMs: Int64
    }

    struct State {
        var book: Book?
        var isPlaying = false
        var isBuffering = false
        var positionMs: Int64 = 0
        var durationMs: Int64 = 0
        var speed: Float = 1.0
        var sleepTimerEndsAt: Date?
        var sleepAtChapterEnd = false
        /// issue #337 — AVFoundation's own failure, shown on the player screen rather than
        /// leaving it looking like it plays while nothing is heard.
        var playbackError: String?

        var currentChapterIndex: Int {
            guard let book else { return 0 }
            return book.chapters.lastIndex(where: { $0.startMs <= positionMs }) ?? 0
        }

        var currentChapterTitle: String? {
            book?.chapters.indices.contains(currentChapterIndex) == true
                ? book?.chapters[currentChapterIndex].title
                : nil
        }
    }

    /// issue #870 — posted when the audiobook starts playing (from the app, the lock screen,
    /// headphones or CarPlay), so a reader's read-along stops and they don't play over each
    /// other: what Android's audio focus does.
    static let didStartPlaying = Notification.Name("DexxiconAudiobookDidStartPlaying")

    private(set) var state = State() {
        didSet {
            if state.isPlaying && !oldValue.isPlaying {
                NotificationCenter.default.post(name: Self.didStartPlaying, object: self)
            }
            onUpdate?(state)
            pushNowPlaying()
            pushPlayerState()
        }
    }

    /// Set by whichever `AudiobookPlayerViewController` is currently visible; cleared (not
    /// nilled-out-and-forgotten-elsewhere) when it goes away. Playback itself never depends
    /// on this being set.
    var onUpdate: ((State) -> Void)?

    private var player: AVPlayer?
    /// issue #352 — which of a multi-file book's files is loaded, the header its requests start
    /// with, and whether a move to another file is still under way (ticks mean nothing then).
    private var trackIndex = 0
    private var authHeader: String?
    private var isChangingTrack = false
    /// Counts moves between files (and new books), so an overtaken one can tell.
    private var loadGeneration = 0
    private var itemEndObserver: NSObjectProtocol?
    /// Where the loaded file begins within the whole book.
    private var fileStartMs: Int64 {
        guard let tracks = state.book?.tracks, tracks.indices.contains(trackIndex) else { return 0 }
        return tracks[trackIndex].startMs
    }
    private var loader: AudiobookStreamLoader?
    private var timeObserverToken: Any?
    private var itemStatusObservation: NSKeyValueObservation?
    private var stopObservation: NSKeyValueObservation?
    private var itemFailureObserver: NSObjectProtocol?
    private var sleepWorkItem: DispatchWorkItem?
    private var lastPushedPositionMs: Int64 = -1
    /// issue #392 — false until the loaded book has reached its resume position. Until then the
    /// player reports the start of the file, which must never be saved over the real position.
    private var hasResumed = false
    /// Seeks not yet finished: the player can still report the time it is leaving.
    private var seeksInFlight = 0
    /// issue #394 — whether this book has played from before its end: only then does reaching
    /// the end finish it.
    private var playedBeforeEnd = false
    /// issue #414 — whether the loaded book has played, or been skipped through.
    private var hasMoved = false
    /// issue #738 — whether someone has moved through the loaded book, and how many books have been
    /// loaded: an answer about one that came too late can tell.
    private var hasSought = false
    private var loadedBooks = 0
    // issue #119: CarPlay throttles how often it picks up MPNowPlayingInfoCenter updates —
    // pushing on every 1s tick (as this used to) silently exceeds that limit and leaves
    // CarPlay's Now Playing screen frozen, even though the phone's own UI/Control Center
    // keeps updating fine (confirmed live: phone showed real playback progressing, CarPlay
    // stayed stuck). The system already extrapolates elapsed time on its own from
    // rate + a timestamp, so a per-second push was never actually needed for that — only
    // pushing when the derived chapter title changes (or via the explicit calls in
    // playPause/seek/setSpeed/start) keeps updates infrequent enough for CarPlay to keep up.
    private var lastPushedChapterIndex: Int = -1
    private var coverImage: UIImage?

    /// The `:shared` Kotlin object this whole feature is built around (issue #114) — asked for
    /// each time (issue #937): it's the open profile's, and another profile has its own.
    private var progressSync: AudiobookProgressSync { MainViewControllerKt.audiobookProgressSync() }

    /// issue #425 — Settings › Book Defaults › Audiobooks, as Android's `AudiobookPlayer`
    /// applies them. These hold until the stored ones arrive.
    private var options = AudiobookOptions(speed: 1, skipForwardSeconds: 30, skipBackSeconds: 15, rewindOnResumeMs: 5_000, chapterSlider: false)
    private var optionsBridge: AudiobookOptionsBridge { MainViewControllerKt.audiobookOptions() }

    /// How far playback moves, in either direction, before the position is saved again while
    /// playing — same cadence class as Android's `ServicePositionWriter`. Stopping and seeking
    /// save at once (see `tick` and `seek`).
    private let progressPushIntervalMs: Int64 = 15_000

    /// Within this of the end counts as the end — Kotlin's `AUDIOBOOK_END_TOLERANCE_MS`.
    private let endToleranceSeconds = 5.0

    private override init() {
        super.init()
        NotificationCenter.default.addObserver(
            self, selector: #selector(handleRouteChange),
            name: AVAudioSession.routeChangeNotification, object: nil
        )
        configureRemoteCommands()
        optionsBridge.observe { [weak self] options in self?.apply(options) }
        // issue #937 — another profile has options of its own.
        MainViewControllerKt.onProfileOpened { [weak self] in
            self?.optionsBridge.observe { options in self?.apply(options) }
        }
    }

    private func apply(_ options: AudiobookOptions) {
        self.options = options
        let center = MPRemoteCommandCenter.shared()
        center.skipForwardCommand.preferredIntervals = [NSNumber(value: options.skipForwardSeconds)]
        center.skipBackwardCommand.preferredIntervals = [NSNumber(value: options.skipBackSeconds)]
        pushPlayerState()
        // issue #821 — the lock screen and CarPlay follow the "Player slider" setting.
        if state.book != nil { updateNowPlayingInfo() }
    }

    /// True when [book] is already loaded — the caller can just re-attach its UI rather than
    /// restart playback, same as Android's `AudiobookPlayer.isLoaded`.
    func isLoaded(serverId: String, bookId: String) -> Bool {
        state.book?.serverId == serverId && state.book?.bookId == bookId
    }

    func start(book: Book, authHeader: String?) {
        yieldReadAloud()
        guard let remoteURL = URL(string: book.tracks.first?.url ?? book.digestUrl) else { return }
        self.authHeader = authHeader
        trackIndex = 0
        isChangingTrack = false
        loadGeneration += 1

        // issue #237: these were silent `try?` calls — if audio session activation actually
        // fails, playback still audibly works (AVPlayer doesn't require it the way the
        // lock-screen/CarPlay Now Playing surface does), so a real failure here would otherwise
        // be invisible.
        do {
            try AVAudioSession.sharedInstance().setCategory(.playback, mode: .spokenAudio)
        } catch {
            NSLog("DEXXICON_AUDIO_SESSION setCategory failed: %@", "\(error)")
        }
        do {
            try AVAudioSession.sharedInstance().setActive(true)
        } catch {
            NSLog("DEXXICON_AUDIO_SESSION setActive failed: %@", "\(error)")
        }

        // issue #250: a downloaded book's digestUrl is a real `file://` URL (see
        // ReaderLaunch.kt's openReader() doc comment for why) — AVFoundation reads a local
        // file directly with no resource loader at all, so AudiobookStreamLoader (which
        // always assumes a *remote* URL and makes real HTTP range requests for every byte
        // range AVFoundation asks for) must be skipped entirely for one, not just handed a
        // local path it was never built to understand. Before this, every download played
        // was still attempted as a live stream: with no network reachable, the loader's
        // requests failed/hung silently, the player showed a normal "playing" state (`state`
        // below is always set optimistically, before any of this can actually fail) that was
        // never really progressing — confirmed live, reproduced with a downloaded book and
        // an unreachable server: stuck at 0:00/0:00 indefinitely.
        let item = makeItem(remoteURL)

        NSLog("DEXXICON_AUDIO start %@ local=%d", remoteURL.isFileURL ? remoteURL.path : remoteURL.absoluteString,
              remoteURL.isFileURL ? (FileManager.default.fileExists(atPath: remoteURL.path) ? 1 : 0) : -1)
        // issue #392: the book being left may have moved since its last save.
        savePosition()
        hasResumed = false
        playedBeforeEnd = false
        hasMoved = false
        hasSought = false
        loadedBooks += 1
        let opened = loadedBooks

        observe(item)
        let newPlayer = player ?? AVPlayer()
        player = newPlayer
        observeStops(of: newPlayer)
        newPlayer.replaceCurrentItem(with: item)

        state = State(book: book, durationMs: book.durationMs, speed: options.speed)
        lastPushedPositionMs = -1
        lastPushedChapterIndex = -1
        loadCoverIfNeeded(book.coverUrl, authHeader: authHeader)
        attachTimeObserver()
        updateNowPlayingInfo()

        // issue #114: resume position — the furthest of the local position and whatever the
        // server has, resolved in Kotlin (AudiobookProgressSync.resolveResumeMs). Playback
        // waits for this (same as Android's PlayerViewModel.load(), which resolves the resume
        // position before ever calling player.play()) rather than starting at 0 and correcting
        // a moment later — a brief loading state beats an audible jump.
        // issue #425 — the book starts at the chosen speed, so read the settings first.
        optionsBridge.load { [weak self] loaded in
            guard let self, self.state.book?.bookId == book.bookId else { return }
            self.apply(loaded)
            self.state.speed = loaded.speed
            self.progressSync.resolveResumeMs(
                serverId: book.serverId,
                bookId: book.bookId,
                durationMs: book.durationMs,
                // issue #738 — a book on this device doesn't wait for the server.
                downloaded: remoteURL.isFileURL,
                // Same interop quirk as `isManga` in ContentView.swift: a primitive Kotlin `Long`
                // crossing as a closure parameter Swift implements (Kotlin invokes this later)
                // arrives boxed as `KotlinLong`, not a native `Int64` — real ios-ci error, not
                // guessed. `.int64Value` unwraps it once, up front, rather than at every use below.
                onResolved: { [weak self] resumeMsBoxed in
                    let resumeMs = resumeMsBoxed.int64Value
                    guard let self, self.state.book?.bookId == book.bookId else { return }
                    if resumeMs > 0 {
                        self.seekPlayer(toMs: resumeMs) { [weak self] finished in
                            guard let self, self.state.book?.bookId == book.bookId else { return }
                            // A tick during the seek may have put the old time back.
                            if finished { self.state.positionMs = resumeMs }
                            self.hasResumed = true
                            // A move to another file, if one is still under way, starts it itself.
                            // Setting `.rate` keeps the chosen speed; `.play()` would go back to 1x.
                            if !self.isChangingTrack { self.player?.rate = self.state.speed }
                        }
                        self.state.positionMs = resumeMs
                    } else {
                        self.hasResumed = true
                        self.player?.rate = self.state.speed
                    }
                    self.state.isPlaying = true
                    self.updateNowPlayingInfo()
                },
                onServerAhead: { [weak self] serverMsBoxed in
                    guard let self, self.isLoaded(serverId: book.serverId, bookId: book.bookId),
                          self.loadedBooks == opened else { return }
                    // Someone who has moved through the book meanwhile has chosen a place.
                    if self.hasSought {
                        self.savePosition(evenIfSaved: true)
                    } else {
                        self.seek(toMs: serverMsBoxed.int64Value)
                    }
                }
            )
        }
        if remoteURL.isFileURL {
            MainViewControllerKt.loadLateAudiobookInfo(serverId: book.serverId, bookId: book.bookId) { [weak self] info in
                guard let self, self.loadedBooks == opened else { return }
                self.fillIn(info)
            }
        }
    }

    /// issue #738 — the server's details for a book that started from its downloaded copy: its
    /// chapters and narrator. What's playing isn't touched.
    private func fillIn(_ info: AudiobookLaunchInfo) {
        guard let book = state.book else { return }
        state.book = Book(
            serverId: book.serverId,
            bookId: book.bookId,
            title: info.title,
            author: info.author,
            narrator: info.narrator,
            coverUrl: info.coverUrl ?? book.coverUrl,
            durationMs: book.durationMs > 0 ? book.durationMs : info.durationMs,
            chapters: info.chapters.map { ChapterInfo(title: $0.title, startMs: $0.startMs) },
            digestUrl: book.digestUrl,
            tracks: book.tracks
        )
        if state.durationMs <= 0 { state.durationMs = info.durationMs }
        updateNowPlayingInfo()
    }

    private func makeItem(_ url: URL) -> AVPlayerItem {
        if url.isFileURL {
            loader = nil
            return AVPlayerItem(asset: AVURLAsset(url: url))
        }
        let newLoader = AudiobookStreamLoader(authHeader: authHeader)
        loader = newLoader
        let asset = AVURLAsset(url: AudiobookStreamLoader.loaderURL(for: url))
        newLoader.attach(to: asset)
        return AVPlayerItem(asset: asset)
    }

    /// issue #352 — seeks to a position in the whole book, moving to the file that holds it.
    /// [completion] always runs, on the main queue; false means the seek was overtaken.
    private func seekPlayer(toMs ms: Int64, then completion: ((Bool) -> Void)? = nil) {
        guard let player, let book = state.book else {
            completion?(false)
            return
        }
        var time = cmTime(ms)
        if book.tracks.count > 1 {
            let target = book.tracks.lastIndex(where: { $0.startMs <= ms }) ?? 0
            time = cmTime(max(0, ms - book.tracks[target].startMs))
            // During a move between files the loaded item is still the old one: move again.
            if target != trackIndex || isChangingTrack {
                load(track: target, at: time, then: completion)
                return
            }
        }
        player.seek(to: time) { finished in
            DispatchQueue.main.async { completion?(finished) }
        }
    }

    /// Replaces the playing file with [index] of the book, starting at [time] within it, and
    /// carries on playing if the book is meant to be playing by then.
    private func load(track index: Int, at time: CMTime, then completion: ((Bool) -> Void)?) {
        guard let player, let book = state.book, book.tracks.indices.contains(index),
              let url = URL(string: book.tracks[index].url) else {
            completion?(false)
            return
        }
        isChangingTrack = true
        trackIndex = index
        loadGeneration += 1
        let generation = loadGeneration
        player.pause()
        // The token may have been renewed since the book started: begin with the current one.
        MainViewControllerKt.audioAuthHeader(url: url.absoluteString, rejected: nil) { [weak self] header in
            guard let self, self.loadGeneration == generation else {
                completion?(false)
                return
            }
            if let header { self.authHeader = header }
            let item = self.makeItem(url)
            self.observe(item)
            player.replaceCurrentItem(with: item)
            player.seek(to: time) { finished in
                DispatchQueue.main.async {
                    guard self.loadGeneration == generation else {
                        completion?(false)
                        return
                    }
                    self.isChangingTrack = false
                    completion?(finished)
                    if self.state.isPlaying { player.rate = self.state.speed }
                }
            }
        }
    }

    /// issue #337 — a load/decode failure used to be invisible: `state` is set to playing
    /// optimistically, so a broken item looked like silent playback.
    private func observe(_ item: AVPlayerItem) {
        itemStatusObservation = item.observe(\.status, options: [.new]) { [weak self] item, _ in
            guard item.status == .failed else { return }
            DispatchQueue.main.async { self?.fail(item, item.error) }
        }
        if let itemEndObserver { NotificationCenter.default.removeObserver(itemEndObserver) }
        itemEndObserver = NotificationCenter.default.addObserver(
            forName: AVPlayerItem.didPlayToEndTimeNotification, object: item, queue: .main
        ) { [weak self] _ in
            self?.itemFinished(item)
        }
        if let itemFailureObserver { NotificationCenter.default.removeObserver(itemFailureObserver) }
        itemFailureObserver = NotificationCenter.default.addObserver(
            forName: AVPlayerItem.failedToPlayToEndTimeNotification, object: item, queue: .main
        ) { [weak self] note in
            self?.fail(item, note.userInfo?[AVPlayerItemFailedToPlayToEndTimeErrorKey] as? Error)
        }
    }

    /// A file ran out: a multi-file book carries on with the next (issue #352); the last file
    /// running out is the end of the book.
    private func itemFinished(_ item: AVPlayerItem) {
        // During a move between files the loaded item is the one being left.
        guard player?.currentItem === item, !isChangingTrack, let book = state.book else { return }
        if book.tracks.indices.contains(trackIndex + 1) {
            load(track: trackIndex + 1, at: .zero, then: nil)
        } else {
            reachedEnd(item)
        }
    }

    /// issue #392 — saves when playback stops by itself. The time observer can report the end
    /// of a book before the player says it has stopped, and then never reports again.
    private func observeStops(of player: AVPlayer) {
        stopObservation = player.observe(\.timeControlStatus) { [weak self] player, _ in
            let status = player.timeControlStatus
            DispatchQueue.main.async {
                if status == .playing { self?.notePlaying() }
                if status == .paused { self?.savePosition() }
            }
        }
    }

    /// issue #394 — the end of the book. A book that was only opened there (its length unknown
    /// until now) starts over; one listened to is finished: save that, close the player screen
    /// and end playback.
    private func reachedEnd(_ item: AVPlayerItem) {
        guard let book = state.book else { return }
        guard playedBeforeEnd else {
            seek(toMs: 0)
            if !isChangingTrack { player?.rate = state.speed }
            return
        }
        let seconds = item.duration.seconds
        if state.durationMs > 0 {
            state.positionMs = state.durationMs
        } else if seconds.isFinite {
            state.positionMs = fileStartMs + Int64(seconds * 1000)
        }
        savePosition()
        MainViewControllerKt.audiobookFinished(serverId: book.serverId, bookId: book.bookId)
        stop()
    }

    private func fail(_ item: AVPlayerItem, _ error: Error?) {
        guard player?.currentItem === item else { return }
        NSLog("DEXXICON_AUDIO failed: %@", "\(String(describing: error))")
        player?.pause()
        state.isPlaying = false
        state.playbackError = "Couldn't play this audiobook" +
            ((error as NSError?)?.localizedDescription).map { ": \($0)" }.orEmpty
        updateNowPlayingInfo()
    }

    // MARK: transport

    func playPause() {
        guard let player else { return }
        if !state.isPlaying { yieldReadAloud() }
        if state.isPlaying {
            player.pause()
            state.isPlaying = false
        } else {
            // Smart rewind: re-orient the listener a few seconds before where they paused,
            // same UX as Android's AudiobookPlayer.playPause.
            if options.rewindOnResumeMs > 0 {
                let target = max(0, state.positionMs - options.rewindOnResumeMs)
                seekPlayer(toMs: target) { [weak self] _ in
                    guard let self, self.state.isPlaying, !self.isChangingTrack else { return }
                    // Setting `.rate` directly (not `.play()`, which always resumes at 1.0x)
                    // resumes at whatever speed was last chosen.
                    player.rate = self.state.speed
                }
            } else if !isChangingTrack {
                // A move to another file, if one is under way, starts it itself.
                player.rate = state.speed
            }
            state.isPlaying = true
        }
        updateNowPlayingInfo()
    }

    /// issue #617 — the loaded book opened again from its paired book: the place carried over.
    func goToCarriedStart(serverId: String, bookId: String) {
        progressSync.takeCarriedStartMs(serverId: serverId, bookId: bookId, durationMs: state.durationMs) { [weak self] carriedBoxed in
            let carried = carriedBoxed.int64Value
            guard let self, carried >= 0 else { return }
            self.seek(toMs: carried)
            if !self.state.isPlaying { self.playPause() }
        }
    }

    func seek(toMs ms: Int64) {
        guard player != nil else { return }
        // Skipping past the end stops at the end: the position is saved as it stands here.
        let end = state.durationMs > 0 ? state.durationMs : Int64.max
        let clamped = min(max(0, ms), end)
        seeksInFlight += 1
        seekPlayer(toMs: clamped) { [weak self] _ in self?.seeksInFlight -= 1 }
        state.positionMs = clamped
        hasMoved = true
        hasSought = true
        savePosition()
        updateNowPlayingInfo()
    }

    func skipForward() { seek(toMs: state.positionMs + Int64(options.skipForwardSeconds) * 1000) }
    func skipBack() { seek(toMs: max(0, state.positionMs - Int64(options.skipBackSeconds) * 1000)) }

    func nextChapter() {
        guard let book = state.book, !book.chapters.isEmpty else { return }
        let target = min(state.currentChapterIndex + 1, book.chapters.count - 1)
        seek(toMs: book.chapters[target].startMs)
    }

    func previousChapter() {
        guard let book = state.book, !book.chapters.isEmpty else { return }
        let idx = state.currentChapterIndex
        // Within the first few seconds of a chapter, "previous" goes to the one before it;
        // otherwise it restarts the current one — same rule as Android's previousChapter().
        let restartCurrent = state.positionMs - book.chapters[idx].startMs > 3_000
        let target = restartCurrent ? idx : max(0, idx - 1)
        seek(toMs: book.chapters[target].startMs)
    }

    /// Phase 4 Stage I (issue #146) — the mini-player's "X" tap, mirroring Android's
    /// `AudiobookPlayer.stop()`: unlike every other method here, this is a genuine teardown —
    /// playback stops, the lock-screen Now Playing card clears, and [state] resets to empty
    /// (which `pushNowPlaying()`'s `didSet` observer turns into a `nil` push, hiding
    /// `:shared`'s mini-player). Nothing else in this controller tears playback down by design
    /// (see its own doc comment) — this is the one deliberate exception.
    func stop() {
        savePosition()
        loadedBooks += 1
        hasResumed = false
        isChangingTrack = false
        loadGeneration += 1
        if let token = timeObserverToken {
            player?.removeTimeObserver(token)
            timeObserverToken = nil
        }
        player?.pause()
        player?.replaceCurrentItem(with: nil)
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
        state = State()
    }

    func setSpeed(_ speed: Float) {
        state.speed = speed
        // `.rate` only actually applies while playing — setting it while paused would resume
        // playback as a side effect (any nonzero rate does). The chosen speed still takes
        // effect the moment playback resumes, via `playPause()`'s own `player.rate = speed`.
        if state.isPlaying { player?.rate = speed }
        updateNowPlayingInfo()
        optionsBridge.saveSpeed(speed: speed)
    }

    // MARK: sleep timer

    func setSleepTimer(minutes: Int) {
        sleepWorkItem?.cancel()
        state.sleepAtChapterEnd = false
        let endsAt = Date().addingTimeInterval(TimeInterval(minutes * 60))
        state.sleepTimerEndsAt = endsAt
        let item = DispatchWorkItem { [weak self] in
            self?.player?.pause()
            self?.state.isPlaying = false
            self?.state.sleepTimerEndsAt = nil
        }
        sleepWorkItem = item
        DispatchQueue.main.asyncAfter(deadline: .now() + TimeInterval(minutes * 60), execute: item)
    }

    func setSleepTimerEndOfChapter() {
        sleepWorkItem?.cancel()
        state.sleepTimerEndsAt = nil
        state.sleepAtChapterEnd = true
    }

    func clearSleepTimer() {
        sleepWorkItem?.cancel()
        state.sleepTimerEndsAt = nil
        state.sleepAtChapterEnd = false
    }

    // MARK: position observing + progress push

    private func attachTimeObserver() {
        if let token = timeObserverToken { player?.removeTimeObserver(token) }
        guard let player else { return }
        timeObserverToken = player.addPeriodicTimeObserver(
            forInterval: CMTime(seconds: 1, preferredTimescale: 1_000),
            queue: .main
        ) { [weak self] time in
            self?.tick(currentTime: time)
        }
    }

    private func tick(currentTime: CMTime) {
        guard let book = state.book else { return }
        // `.seconds` is NaN for an invalid/indefinite time (e.g. right before the item's
        // timeline is known) — `Int64(Double)` traps on NaN, so this has to be checked before
        // converting, not just clamped to 0 afterward.
        guard currentTime.seconds.isFinite, !isChangingTrack else { return }
        // issue #392: mid-seek, `seek(toMs:)` already holds (and has saved) the right position.
        guard seeksInFlight == 0 else { return }
        if state.isPlaying, player?.timeControlStatus == .playing { OpenBookTraceBridgeKt.openBookFirstPage() }
        // A multi-file book's time is within the current file.
        let positionMs = fileStartMs + Int64(currentTime.seconds * 1000)
        state.positionMs = max(0, positionMs)
        state.isBuffering = player?.currentItem?.isPlaybackLikelyToKeepUp == false
        if player?.timeControlStatus == .playing, let length = player?.currentItem?.duration.seconds,
           length.isFinite,
           book.tracks.indices.contains(trackIndex + 1) || currentTime.seconds < length - endToleranceSeconds {
            playedBeforeEnd = true
        }

        if player?.timeControlStatus == .playing { notePlaying() }

        // End-of-chapter sleep timer: fire once the current chapter's end is within a second.
        if state.sleepAtChapterEnd {
            let idx = state.currentChapterIndex
            let nextStart = book.chapters.indices.contains(idx + 1) ? book.chapters[idx + 1].startMs : book.durationMs
            if nextStart > 0 && state.positionMs >= nextStart - 1_000 {
                player?.pause()
                state.isPlaying = false
                state.sleepAtChapterEnd = false
            }
        }

        // issue #392: the observer also fires whenever playback starts, stops or jumps, so a
        // stopped player here covers every kind of pause — the button, the lock screen, the
        // sleep timer, headphones coming out, a phone call, the end of the book.
        if player?.timeControlStatus == .paused
            || lastPushedPositionMs < 0
            || abs(state.positionMs - lastPushedPositionMs) >= progressPushIntervalMs {
            savePosition()
        }

        // issue #119: only push here when the chapter actually changed — see
        // lastPushedChapterIndex's own comment. playPause/seek/setSpeed/start already push on
        // their own transition points; this covers a chapter boundary crossed during plain,
        // uninterrupted listening (the one case nothing else would catch).
        if state.currentChapterIndex != lastPushedChapterIndex {
            lastPushedChapterIndex = state.currentChapterIndex
            updateNowPlayingInfo()
        }
    }

    /// The player is playing. Before the resume point is reached it's not the listener's position.
    private func notePlaying() {
        if hasResumed { hasMoved = true }
    }

    /// Saves where the loaded book is now, on this device and then on the server.
    private func savePosition(evenIfSaved: Bool = false) {
        guard
            hasResumed,
            // issue #414 — a book that was only loaded has no position of its own to save yet.
            hasMoved,
            let book = state.book,
            // A file that failed to load reports a position of its own, not the listener's.
            state.playbackError == nil,
            player?.currentItem?.status != .failed,
            evenIfSaved || state.positionMs != lastPushedPositionMs
        else { return }
        lastPushedPositionMs = state.positionMs
        progressSync.notePosition(
            serverId: book.serverId,
            bookId: book.bookId,
            title: book.title,
            author: book.author,
            coverUrl: book.coverUrl,
            digestUrl: book.digestUrl,
            positionMs: state.positionMs,
            durationMs: state.durationMs
        )
    }

    // MARK: route change (Bluetooth/CarPlay follow — issue #114)

    @objc private func handleRouteChange(_ notification: Notification) {
        // iOS already adopts a newly connected Bluetooth/CarPlay output automatically for a
        // `.playback`-category session — there is no app-level "preferred output device" API
        // on iOS the way Android's AudioDeviceCallback/setPreferredAudioDevice pair provides,
        // so there's nothing to do for the "switch onto it" half of Android's behavior. The
        // real, well-established iOS-side half of "follow the output device" is the reverse:
        // pause rather than let audio suddenly continue through the built-in speaker when a
        // Bluetooth/CarPlay/headphone route disconnects.
        guard
            let info = notification.userInfo,
            let reasonValue = info[AVAudioSessionRouteChangeReasonKey] as? UInt,
            let reason = AVAudioSession.RouteChangeReason(rawValue: reasonValue),
            reason == .oldDeviceUnavailable
        else { return }
        player?.pause()
        state.isPlaying = false
    }

    // MARK: Now Playing / remote commands

    /// issue #611 — reading aloud takes the lock screen's controls: a playing audiobook pauses (its
    /// place kept), and the track buttons become a sentence back and on.
    func lendRemote(to reader: ReadAloudRemote) {
        if state.isPlaying { playPause() }
        readAloud = reader
        let center = MPRemoteCommandCenter.shared()
        center.skipForwardCommand.isEnabled = false
        center.skipBackwardCommand.isEnabled = false
        center.changePlaybackPositionCommand.isEnabled = false
        center.nextTrackCommand.isEnabled = true
        center.previousTrackCommand.isEnabled = true
    }

    /// Reading aloud stopped: the controls are the audiobook's again, paused where it was.
    func takeBackRemote(from reader: ReadAloudRemote) {
        guard readAloud === reader else { return }
        restoreRemote()
    }

    private func yieldReadAloud() {
        guard let reader = readAloud else { return }
        restoreRemote()
        reader.yieldToAudiobook()
    }

    private func restoreRemote() {
        readAloud = nil
        let center = MPRemoteCommandCenter.shared()
        center.skipForwardCommand.isEnabled = true
        center.skipBackwardCommand.isEnabled = true
        center.changePlaybackPositionCommand.isEnabled = true
        center.nextTrackCommand.isEnabled = false
        center.previousTrackCommand.isEnabled = false
        if state.book != nil {
            updateNowPlayingInfo()
        } else {
            MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
            MPNowPlayingInfoCenter.default().playbackState = .stopped
        }
    }


    private func configureRemoteCommands() {
        let center = MPRemoteCommandCenter.shared()
        center.playCommand.addTarget { [weak self] _ in
            if let readAloud = self?.readAloud { readAloud.remotePlay(); return .success }
            guard let self, !self.state.isPlaying else { return .commandFailed }
            self.playPause()
            return .success
        }
        center.pauseCommand.addTarget { [weak self] _ in
            if let readAloud = self?.readAloud { readAloud.remotePause(); return .success }
            guard let self, self.state.isPlaying else { return .commandFailed }
            self.playPause()
            return .success
        }
        center.togglePlayPauseCommand.addTarget { [weak self] _ in
            if let readAloud = self?.readAloud { readAloud.remoteTogglePlay(); return .success }
            self?.playPause()
            return .success
        }
        // An audiobook is one long track: only rewind/fast-forward are exposed on the lock
        // screen/Control Center, same reasoning as Android's PlaybackService explicitly
        // hiding COMMAND_SEEK_TO_PREVIOUS/NEXT in favor of these two slots. Chapter nav stays
        // in-app-only, matching Android too (never exposed to its media notification either).
        center.skipForwardCommand.preferredIntervals = [NSNumber(value: options.skipForwardSeconds)]
        center.skipForwardCommand.addTarget { [weak self] _ in
            self?.skipForward()
            return .success
        }
        center.skipBackwardCommand.preferredIntervals = [NSNumber(value: options.skipBackSeconds)]
        center.skipBackwardCommand.addTarget { [weak self] _ in
            self?.skipBack()
            return .success
        }
        center.changePlaybackPositionCommand.addTarget { [weak self] event in
            guard let self, let event = event as? MPChangePlaybackPositionCommandEvent else { return .commandFailed }
            // issue #821 — in Chapter mode the bar is the chapter's, and a seek stays inside it.
            let target = NowPlayingProgressKt.nowPlayingSeekMs(
                chapterSlider: self.options.chapterSlider,
                chapterStartsMs: self.chapterStarts,
                durationMs: self.state.durationMs,
                positionMs: self.state.positionMs,
                seekMs: Int64(event.positionTime * 1000)
            )
            self.seek(toMs: target)
            return .success
        }
        center.nextTrackCommand.isEnabled = false
        center.previousTrackCommand.isEnabled = false
        // issue #611 — only while reading aloud: a sentence on or back.
        center.nextTrackCommand.addTarget { [weak self] _ in
            guard let readAloud = self?.readAloud else { return .commandFailed }
            readAloud.remoteNext()
            return .success
        }
        center.previousTrackCommand.addTarget { [weak self] _ in
            guard let readAloud = self?.readAloud else { return .commandFailed }
            readAloud.remotePrevious()
            return .success
        }
    }

    private func updateNowPlayingInfo() {
        guard readAloud == nil, let book = state.book else { return }
        // issue #821 — the chapter's place and length with the slider set to the chapter.
        let progress = NowPlayingProgressKt.nowPlayingProgress(
            chapterSlider: options.chapterSlider,
            chapterStartsMs: chapterStarts,
            durationMs: state.durationMs,
            positionMs: state.positionMs
        )
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: state.currentChapterTitle ?? book.title,
            MPMediaItemPropertyArtist: book.author ?? "",
            MPMediaItemPropertyAlbumTitle: book.title,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: Double(progress.elapsedMs) / 1000.0,
            MPMediaItemPropertyPlaybackDuration: Double(progress.durationMs) / 1000.0,
            MPNowPlayingInfoPropertyPlaybackRate: state.isPlaying ? Double(state.speed) : 0.0,
        ]
        if let coverImage {
            info[MPMediaItemPropertyArtwork] = MPMediaItemArtwork(boundsSize: coverImage.size) { _ in coverImage }
        }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
        // issue #119: CarPlay's Now Playing play/pause glyph appears to read this separate,
        // newer (iOS 16+) property rather than (or in addition to) the legacy
        // MPNowPlayingInfoPropertyPlaybackRate key above — the lock screen/Control Center
        // rendered correctly without it (confirmed on real hardware), but CarPlay kept showing
        // a stale "not playing" glyph even while genuinely-progressing playback was confirmed
        // live via logs, with this property never having been set at all.
        MPNowPlayingInfoCenter.default().playbackState = state.isPlaying ? .playing : .paused
    }

    /// issue #821 — the loaded book's chapter starts, for the Kotlin progress helpers.
    private var chapterStarts: [KotlinLong] {
        (state.book?.chapters ?? []).map { KotlinLong(value: $0.startMs) }
    }

    // MARK: :shared mini-player bridge (issue #146)

    /// Pushed on every [state] change (see the `didSet` observer above) — the always-on half
    /// of the bridge, independent of whether an `AudiobookPlayerViewController` is even
    /// visible, matching Android's `DexxiconApplication.wireMiniPlayer()` collecting
    /// `AudiobookPlayer.state` the same way.
    private func pushNowPlaying() {
        guard let book = state.book else {
            MainViewControllerKt.updateNowPlaying(nowPlaying: nil)
            return
        }
        MainViewControllerKt.updateNowPlaying(nowPlaying: NowPlaying(
            serverId: book.serverId,
            bookId: book.bookId,
            title: book.title,
            coverUrl: book.coverUrl,
            currentChapterTitle: state.currentChapterTitle,
            isPlaying: state.isPlaying,
            positionMs: state.positionMs,
            durationMs: state.durationMs
        ))
    }

    /// Phase 1 of the shared-reader-chrome redesign (issue #183) — the full player screen's own
    /// bridge, pushed alongside (not instead of) [pushNowPlaying]'s narrower mini-player slice.
    private func pushPlayerState() {
        guard let book = state.book else {
            MainViewControllerKt.updatePlayerState(state: nil)
            return
        }
        MainViewControllerKt.updatePlayerState(state: PlayerUiSnapshot(
            serverId: book.serverId,
            bookId: book.bookId,
            title: book.title,
            author: book.author,
            narrator: book.narrator,
            coverUrl: book.coverUrl,
            isPlaying: state.isPlaying,
            isBuffering: state.isBuffering,
            positionMs: state.positionMs,
            durationMs: state.durationMs,
            speed: state.speed,
            sleepTimerEndsAtEpochMs: state.sleepTimerEndsAt.map { KotlinLong(value: Int64($0.timeIntervalSince1970 * 1000)) },
            sleepAtChapterEnd: state.sleepAtChapterEnd,
            currentChapterIndex: Int32(state.currentChapterIndex),
            chapters: book.chapters.map { PlayerChapter(title: $0.title, startMs: $0.startMs) },
            playbackError: state.playbackError,
            skipBackSeconds: options.skipBackSeconds,
            skipForwardSeconds: options.skipForwardSeconds
        ))
    }

    private func loadCoverIfNeeded(_ coverUrl: String?, authHeader: String?) {
        coverImage = nil
        guard let coverUrl, let url = URL(string: coverUrl) else { return }
        var request = URLRequest(url: url)
        if let authHeader { request.setValue(authHeader, forHTTPHeaderField: "Authorization") }
        URLSession.shared.dataTask(with: request) { [weak self] data, _, _ in
            guard let self, let data, let image = UIImage(data: data) else { return }
            DispatchQueue.main.async {
                self.coverImage = image
                if self.state.book != nil { self.updateNowPlayingInfo() }
            }
        }.resume()
    }

    private func cmTime(_ ms: Int64) -> CMTime {
        CMTime(seconds: Double(ms) / 1000.0, preferredTimescale: 1_000)
    }
}

private extension Optional where Wrapped == String {
    var orEmpty: String { self ?? "" }
}
