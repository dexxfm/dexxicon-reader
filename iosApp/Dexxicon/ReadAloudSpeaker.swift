import AVFoundation
import MediaPlayer
import UIKit
import ReadiumShared
import ReadiumStreamer
import ReadiumNavigator
import SharedKit

/// issue #611 — the phone's voice reading an EPUB aloud: Readium's `PublicationSpeechSynthesizer`
/// over the open book, behind `:shared`'s `ReadAloudController` (the bar, the options, the voice
/// picks, the sleep timer), which it reaches through `ReadAloudBridgeKt` as read-along's player
/// does. While it reads it has the lock screen, Control Center, headphone buttons and CarPlay
/// (`AudiobookPlaybackController` lends them and has them back).
///
/// The reader owns one for its book (closing the book stops it); CarPlay owns one for a book it
/// picked, with no page.
final class ReadAloudSpeaker: NSObject {
    let publication: Publication
    private let title: String
    private let author: String?
    private var synthesizer: PublicationSpeechSynthesizer?
    /// The speed chosen in the options, 1 = the voice's normal speed.
    private var speed: Float = 1
    /// A language chosen in the voice picker for this listen; nil reads in the book's.
    private var language: String?
    /// The voice that reads each language, by base code: the one picked, else the best there is.
    private var voices: [String: String] = [:]
    /// The sentence is being started again in another voice: its pause isn't one.
    private var changingVoice = false
    private var lastSentence: Locator?
    private var started = false
    /// Stopped on purpose (closing, a restart): the synthesizer's stop isn't the end of the book.
    private var stopping = false
    private var released = false
    private var holdsRemote = false
    private var chapter: String?
    private var playing = false
    private var cover: UIImage?

    /// Where "from the page on screen" is; nil starts from the beginning (or the car's saved place).
    var locateHere: (() async -> Locator?)?

    init(publication: Publication, title: String, author: String?) {
        self.publication = publication
        self.title = title
        self.author = author
        super.init()
        // A better voice may have been downloaded in Settings while the book is open.
        var changes = [UIApplication.didBecomeActiveNotification]
        if #available(iOS 17.0, *) { changes.append(AVSpeechSynthesizer.availableVoicesDidChangeNotification) }
        for change in changes {
            NotificationCenter.default.addObserver(self, selector: #selector(voicesMayHaveChanged), name: change, object: nil)
        }
        Task { [weak self] in
            if case let .success(image) = await publication.cover(), let image {
                await MainActor.run { self?.cover = image }
            }
        }
    }

    /// Whether the phone can read `publication` aloud: a book that reflows, with text.
    static func canRead(_ publication: Publication) -> Bool {
        publication.metadata.layout != .fixed && PublicationSpeechSynthesizer.canSpeak(publication: publication)
    }

    /// What `:shared`'s controller drives.
    lazy var engine = ReadAloudEngine(
        start: { [weak self] json in
            Task { @MainActor in await self?.start(from: json) }
        },
        play: { [weak self] in DispatchQueue.main.async { self?.resume() } },
        pause: { [weak self] in DispatchQueue.main.async { self?.synthesizer?.pause() } },
        next: { [weak self] in DispatchQueue.main.async { self?.synthesizer?.next() } },
        previous: { [weak self] in DispatchQueue.main.async { self?.synthesizer?.previous() } },
        setSpeed: { [weak self] speed in DispatchQueue.main.async { self?.speed = speed.floatValue } },
        setVoices: { [weak self] language, picks in
            DispatchQueue.main.async { self?.setVoices(language: language, picks: picks) }
        },
        release: { [weak self] in DispatchQueue.main.async { self?.release() } },
        // iOS has no way into its voice settings from an app: the picker says where they are.
        getMoreVoices: nil,
        phoneLanguage: AVSpeechSynthesisVoice.currentLanguageCode(),
        refreshVoices: { [weak self] in DispatchQueue.main.async { self?.listVoices() } },
        // Every voice iOS lists is on the phone.
        downloadVoice: nil
    )

    /// The book's language, as BCP 47.
    var bookLanguage: String? { publication.metadata.language?.code.bcp47 }

    /// Hands `:shared` the phone's voices and the book's positions (for the time left).
    func describe() {
        listVoices()
        Task { [publication] in
            if case let .success(positions) = await publication.positions() {
                await MainActor.run { ReadAloudBridgeKt.readAloudPositions(hrefs: positions.map { $0.href.string }) }
            }
        }
    }

    private func listVoices() {
        guard !released else { return }
        ReadAloudBridgeKt.readAloudVoices(voices: Self.voices())
    }

    @objc private func voicesMayHaveChanged() {
        DispatchQueue.main.async { [weak self] in self?.listVoices() }
    }

    /// `:shared`'s controller says what the lock screen shows.
    func noteState(active: Bool, playing: Bool, chapter: String?) {
        self.playing = playing
        self.chapter = chapter
        if active {
            if !holdsRemote {
                holdsRemote = true
                AudiobookPlaybackController.shared.lendRemote(to: self)
            }
            updateNowPlaying()
        } else if holdsRemote {
            holdsRemote = false
            AudiobookPlaybackController.shared.takeBackRemote(from: self)
        }
    }

    // MARK: speaking

    /// On the main thread throughout: Readium's voice insists on it (issue #730).
    @MainActor
    private func start(from json: String?) async {
        guard !released else { return }
        var locator: Locator?
        if let json { locator = try? Locator(jsonString: json) }
        if locator == nil { locator = await locateHere?() }
        guard let synthesizer = makeSynthesizer() else {
            ReadAloudBridgeKt.readAloudFailed(message: "This book has no text to read aloud")
            return
        }
        started = true
        stopping = false
        lastSentence = nil
        synthesizer.start(from: locator)
    }

    private func resume() {
        guard let synthesizer else { return }
        if case .stopped = synthesizer.state {
            synthesizer.start(from: lastSentence)
        } else {
            synthesizer.resume()
        }
    }

    private func makeSynthesizer() -> PublicationSpeechSynthesizer? {
        if let synthesizer { return synthesizer }
        synthesizer = PublicationSpeechSynthesizer(
            publication: publication,
            config: configuration(),
            engineFactory: { [weak self] in AVTTSEngine(delegate: self) },
            tokenizerFactory: Self.tokenizerFactory,
            delegate: self
        )
        return synthesizer
    }

    private func configuration() -> PublicationSpeechSynthesizer.Configuration {
        // No voice here: `voice(for:)` chooses it. Readium drops the language, and any voice for it,
        // when the page's own language isn't written exactly as the book's ("en-US" and "en").
        PublicationSpeechSynthesizer.Configuration(
            defaultLanguage: language.map { Language(code: .bcp47($0)) }
        )
    }

    private func setVoices(language: String?, picks: [String: String]) {
        guard language != self.language || picks != voices else { return }
        self.language = language
        voices = picks
        guard let synthesizer else { return }
        synthesizer.config = configuration()
        // Heard at once: the sentence starts again in the new voice.
        if case .playing = synthesizer.state {
            changingVoice = true
            synthesizer.pause()
            synthesizer.resume()
        }
    }

    /// The voice for a sentence Readium would read with `resolved`, its own choice by language.
    private func voice(for resolved: AVSpeechSynthesisVoice?) -> AVSpeechSynthesisVoice? {
        let spoken = ReadAloudVoices.shared.baseLanguage(language: language ?? resolved?.language ?? bookLanguage)
        if let id = spoken.flatMap({ voices[$0] }), let voice = AVSpeechSynthesisVoice(identifier: id) { return voice }
        return language.flatMap { AVSpeechSynthesisVoice(language: $0) } ?? resolved
    }

    /// Stops at once (the reader or the car is closing).
    func stopNow() { release() }

    private func release() {
        guard !released else { return }
        released = true
        stopping = true
        synthesizer?.stop()
        synthesizer = nil
        if holdsRemote {
            holdsRemote = false
            AudiobookPlaybackController.shared.takeBackRemote(from: self)
        }
    }

    /// Sentences, as Readium splits them, and also where it ran two together: Readium drops the space
    /// between a book's sentence spans (Storyteller's and other narrated books: "stone.Every"), so its
    /// splitter saw a whole paragraph as one sentence and the whole paragraph was shaded.
    static let tokenizerFactory: PublicationSpeechSynthesizer.TokenizerFactory = { defaultLanguage in
        makeTextContentTokenizer(
            defaultLanguage: defaultLanguage,
            contextSnippetLength: 50,
            textTokenizerFactory: { language in
                let sentences = makeDefaultTextTokenizer(unit: .sentence, language: language)
                return { text in try sentences(text).flatMap { splitRunTogether(text, $0) } }
            }
        )
    }

    /// Splits `range` of `text` after a sentence's end (and any closing quote) run straight into a capital.
    static func splitRunTogether(_ text: String, _ range: Range<String.Index>) -> [Range<String.Index>] {
        var pieces: [Range<String.Index>] = []
        var start = range.lowerBound
        var index = range.lowerBound
        while index < range.upperBound {
            var next = text.index(after: index)
            if ".!?\u{2026}".contains(text[index]) {
                while next < range.upperBound, "\"'\u{201D}\u{2019})]".contains(text[next]) {
                    next = text.index(after: next)
                }
                if next < range.upperBound, text[next].isUppercase {
                    pieces.append(start ..< next)
                    start = next
                }
            }
            index = next
        }
        if start < range.upperBound { pieces.append(start ..< range.upperBound) }
        return pieces
    }

    /// The phone's voices, for the picker: iOS's are all on the phone; better ones first.
    static func voices() -> [ReadAloudVoice] {
        var defaults: [String: String] = [:]
        return AVSpeechSynthesisVoice.speechVoices()
            .filter { voice in
                // As Readium's own engine does: no novelty, personal or "classic" voices.
                if #available(iOS 17.0, *),
                   voice.voiceTraits.contains(.isNoveltyVoice) || voice.voiceTraits.contains(.isPersonalVoice) {
                    return false
                }
                return !voice.identifier.contains(".eloquence.")
                    && !voice.identifier.starts(with: "com.apple.speech.synthesis.voice.")
            }
            .map { voice in
                let quality: (label: String?, rank: Int32)
                switch voice.quality {
                case .premium: quality = ("Premium", 4)
                case .enhanced: quality = ("Enhanced", 3)
                // What comes with the phone: the smallest ("super-compact") sound the worst.
                default:
                    quality = voice.identifier.contains(".super-compact.") ? ("Basic", 0)
                        : voice.identifier.contains(".compact.") ? ("Basic", 1) : (nil, 2)
                }
                let phoneDefault = defaults[voice.language] ?? AVSpeechSynthesisVoice(language: voice.language)?.identifier ?? ""
                defaults[voice.language] = phoneDefault
                let gender: String?
                switch voice.gender {
                case .female: gender = "Female"
                case .male: gender = "Male"
                default: gender = nil
                }
                return ReadAloudVoice(
                    id: voice.identifier,
                    language: voice.language,
                    languageName: Locale.current.localizedString(forIdentifier: voice.language) ?? voice.language,
                    name: voice.name,
                    gender: gender,
                    quality: quality.label,
                    rank: quality.rank,
                    needsInternet: false,
                    installed: true,
                    phoneDefault: voice.identifier == phoneDefault
                )
            }
    }

    // MARK: lock screen

    private func updateNowPlaying() {
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: chapter ?? title,
            MPMediaItemPropertyAlbumTitle: title,
            MPMediaItemPropertyArtist: author ?? "",
            MPNowPlayingInfoPropertyPlaybackRate: playing ? 1.0 : 0.0,
        ]
        if let cover {
            info[MPMediaItemPropertyArtwork] = MPMediaItemArtwork(boundsSize: cover.size) { _ in cover }
        }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
        MPNowPlayingInfoCenter.default().playbackState = playing ? .playing : .paused
    }

    // MARK: opening a book with no reader (CarPlay)

    /// Downloads (or reads the kept copy of) the EPUB at `url` and opens it.
    static func openPublication(url: URL, authHeader: String?) async -> Publication? {
        guard let localURL = try? await RemoteFileCache.download(url: url, authHeader: authHeader, extension: "epub"),
              let fileURL = FileURL(url: localURL) else { return nil }
        let httpClient = DefaultHTTPClient(additionalHeaders: authHeader.map { ["Authorization": $0] })
        let assetRetriever = AssetRetriever(httpClient: httpClient)
        let opener = PublicationOpener(
            parser: DefaultPublicationParser(
                httpClient: httpClient,
                assetRetriever: assetRetriever,
                pdfFactory: DefaultPDFDocumentFactory()
            )
        )
        guard case let .success(asset) = await assetRetriever.retrieve(url: fileURL, mediaType: .epub),
              case let .success(publication) = await opener.open(
                  asset: asset,
                  allowUserInteraction: false,
                  onCreatePublication: { manifest, container, _ in
                      EpubChapterRepair.apply(manifest: manifest, container: &container)
                  }
              )
        else { return nil }
        return publication
    }

    /// The contents' entries, flattened: each one's file and title.
    static func chapters(of publication: Publication) -> (hrefs: [String], titles: [String]) {
        var hrefs: [String] = []
        var titles: [String] = []
        func walk(_ links: [Link]) {
            for link in links {
                if let title = link.title, !title.isEmpty {
                    hrefs.append(link.href)
                    titles.append(title)
                }
                walk(link.children)
            }
        }
        walk(publication.manifest.tableOfContents)
        return (hrefs, titles)
    }
}

extension ReadAloudSpeaker: PublicationSpeechSynthesizerDelegate {
    func publicationSpeechSynthesizer(
        _ synthesizer: PublicationSpeechSynthesizer,
        stateDidChange state: PublicationSpeechSynthesizer.State
    ) {
        DispatchQueue.main.async { [weak self] in self?.handle(state, from: synthesizer) }
    }

    func publicationSpeechSynthesizer(
        _ synthesizer: PublicationSpeechSynthesizer,
        utterance: PublicationSpeechSynthesizer.Utterance,
        didFailWithError error: PublicationSpeechSynthesizer.Error
    ) {
        NSLog("[ReadAloud] Couldn't speak: \(error)")
        DispatchQueue.main.async {
            ReadAloudBridgeKt.readAloudFailed(message: "Your phone's voice stopped")
        }
    }

    private func handle(_ state: PublicationSpeechSynthesizer.State, from synthesizer: PublicationSpeechSynthesizer) {
        guard synthesizer === self.synthesizer, !released else { return }
        switch state {
        case let .playing(utterance, _):
            changingVoice = false
            if utterance.locator != lastSentence {
                lastSentence = utterance.locator
                ReadAloudBridgeKt.readAloudUtterance(
                    locatorJson: (try? utterance.locator.jsonString()) ?? "{}",
                    href: utterance.locator.href.string,
                    progression: utterance.locator.locations.progression ?? -1
                )
            }
            ReadAloudBridgeKt.readAloudPlayback(playing: true)
        case .paused where changingVoice:
            break
        case .paused:
            ReadAloudBridgeKt.readAloudPlayback(playing: false)
        case .stopped:
            // Readium stops after the last sentence: the end of the book. A start it couldn't read
            // from stops too, so only a stop in the book's last file counts.
            if started && !stopping, let last = lastSentence,
               publication.readingOrder.firstIndexWithHREF(last.href) == publication.readingOrder.count - 1 {
                started = false
                ReadAloudBridgeKt.readAloudEnded()
            } else {
                ReadAloudBridgeKt.readAloudPlayback(playing: false)
            }
        }
    }
}

extension ReadAloudSpeaker: AVTTSEngineDelegate {
    /// The chosen voice, and the options' speed: Apple's rate runs from its minimum to its maximum,
    /// 0.5 being normal.
    func avTTSEngine(_ engine: AVTTSEngine, didCreateUtterance utterance: AVSpeechUtterance) {
        utterance.voice = voice(for: utterance.voice)
        let rate = AVSpeechUtteranceDefaultSpeechRate * speed
        utterance.rate = min(max(rate, AVSpeechUtteranceMinimumSpeechRate), AVSpeechUtteranceMaximumSpeechRate)
    }
}

extension ReadAloudSpeaker: ReadAloudRemote {
    func remotePlay() { ReadAloudBridgeKt.readAloudPlay() }
    func remotePause() { ReadAloudBridgeKt.readAloudPause() }
    func remoteTogglePlay() { ReadAloudBridgeKt.readAloudTogglePlay() }
    func remoteNext() { ReadAloudBridgeKt.readAloudNext() }
    func remotePrevious() { ReadAloudBridgeKt.readAloudPrevious() }
    /// An audiobook is starting: reading aloud stops.
    func yieldToAudiobook() {
        holdsRemote = false
        ReadAloudBridgeKt.readAloudStop()
    }
}
