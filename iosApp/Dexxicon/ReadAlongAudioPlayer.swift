import AVFoundation
import Foundation
import SharedKit

/// issue #495 — read-along's audio on iOS: one `AVPlayer` working through the narration's audio
/// files in order, streamed with the reader's `Authorization` header through the same
/// `AudiobookStreamLoader` audiobooks use (BookOrbit's audio route takes the same token as the
/// book). Reports where it is to `:shared`'s `ReadAlongController` five times a second while it
/// plays, the Swift half of Android's `ReadAlongPlayer`.
///
/// It lives with the reader, not in `AudiobookPlaybackController`: narration plays while the
/// book is open, and starting it pauses an audiobook that was playing.
final class ReadAlongAudioPlayer {
    private let authHeader: String?
    private var player: AVPlayer?
    private var urls: [String] = []
    private var index = 0
    private var loader: AudiobookStreamLoader?
    private var timeObserver: Any?
    private var endObserver: NSObjectProtocol?
    private var controlObservation: NSKeyValueObservation?
    private var itemObservation: NSKeyValueObservation?
    /// Where the item being loaded starts: applied once it can seek, and until then, no reports
    /// (its time would read 0 and move the sentence there).
    private var pendingSeek: Double?
    private var speed: Float = 1
    private var wantsToPlay = false

    init(authHeader: String?) {
        self.authHeader = authHeader
    }

    /// The closures `ReadAlongController` drives this player through.
    lazy var audio = ReadAlongAudio(
        load: { [weak self] urls, index, seconds in
            self?.onMain { $0.load(urls: urls, index: index.intValue, seconds: seconds.doubleValue) }
        },
        play: { [weak self] in self?.onMain { $0.play() } },
        pause: { [weak self] in self?.onMain { $0.pause() } },
        seek: { [weak self] index, seconds in
            self?.onMain { $0.seek(index: index.intValue, seconds: seconds.doubleValue) }
        },
        setSpeed: { [weak self] speed in self?.onMain { $0.setSpeed(speed.floatValue) } },
        release: { [weak self] in self?.onMain { $0.release() } }
    )

    private func onMain(_ body: @escaping (ReadAlongAudioPlayer) -> Void) {
        if Thread.isMainThread {
            body(self)
        } else {
            DispatchQueue.main.async { [weak self] in
                guard let self else { return }
                body(self)
            }
        }
    }

    private func load(urls: [String], index: Int, seconds: Double) {
        self.urls = urls
        ensurePlayer()
        setItem(index, at: seconds)
    }

    private func ensurePlayer() {
        guard player == nil else { return }
        let player = AVPlayer()
        self.player = player
        timeObserver = player.addPeriodicTimeObserver(
            forInterval: CMTime(value: 1, timescale: 5),
            queue: .main
        ) { [weak self] _ in self?.report() }
        controlObservation = player.observe(\.timeControlStatus, options: [.new]) { [weak self] _, _ in
            DispatchQueue.main.async { self?.report() }
        }
    }

    private func setItem(_ newIndex: Int, at seconds: Double) {
        guard let player, urls.indices.contains(newIndex), let remote = URL(string: urls[newIndex]) else { return }
        index = newIndex
        let asset: AVURLAsset
        if remote.isFileURL {
            asset = AVURLAsset(url: remote)
            loader = nil
        } else {
            let streamLoader = AudiobookStreamLoader(authHeader: authHeader)
            asset = AVURLAsset(url: AudiobookStreamLoader.loaderURL(for: remote))
            streamLoader.attach(to: asset)
            loader = streamLoader
        }
        let item = AVPlayerItem(asset: asset)
        item.audioTimePitchAlgorithm = .timeDomain
        pendingSeek = seconds > 0 ? seconds : nil

        if let endObserver { NotificationCenter.default.removeObserver(endObserver) }
        endObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemDidPlayToEndTime,
            object: item,
            queue: .main
        ) { [weak self] _ in self?.itemEnded() }
        itemObservation = item.observe(\.status, options: [.new]) { [weak self] item, _ in
            DispatchQueue.main.async { self?.itemStatusChanged(item) }
        }

        player.replaceCurrentItem(with: item)
        if wantsToPlay { player.playImmediately(atRate: speed) }
    }

    private func itemStatusChanged(_ item: AVPlayerItem) {
        guard item === player?.currentItem else { return }
        switch item.status {
        case .readyToPlay:
            if let target = pendingSeek {
                item.seek(to: CMTime(seconds: target, preferredTimescale: 600), toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] _ in
                    DispatchQueue.main.async {
                        self?.pendingSeek = nil
                        self?.report()
                    }
                }
            } else {
                report()
            }
        case .failed:
            NSLog("[ReadAlong] Narration item failed: \(String(describing: item.error))")
            ReadAlongBridgeKt.readAlongFailed(message: "Couldn't play the narration")
        default:
            break
        }
    }

    private func itemEnded() {
        if index + 1 < urls.count {
            setItem(index + 1, at: 0)
        } else {
            wantsToPlay = false
            ReadAlongBridgeKt.readAlongEnded()
        }
    }

    private func play() {
        wantsToPlay = true
        // Narration and an audiobook don't play over each other.
        let audiobook = AudiobookPlaybackController.shared
        if audiobook.state.isPlaying { audiobook.playPause() }
        let session = AVAudioSession.sharedInstance()
        do {
            try session.setCategory(.playback, mode: .spokenAudio)
            try session.setActive(true)
        } catch {
            NSLog("[ReadAlong] Audio session: \(error)")
        }
        player?.playImmediately(atRate: speed)
    }

    private func pause() {
        wantsToPlay = false
        player?.pause()
    }

    private func seek(index newIndex: Int, seconds: Double) {
        guard let player else { return }
        if newIndex != index || player.currentItem == nil {
            setItem(newIndex, at: seconds)
            return
        }
        if player.currentItem?.status != .readyToPlay {
            pendingSeek = seconds
            return
        }
        player.seek(to: CMTime(seconds: seconds, preferredTimescale: 600), toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] _ in
            DispatchQueue.main.async { self?.report() }
        }
    }

    private func setSpeed(_ newSpeed: Float) {
        speed = newSpeed
        if wantsToPlay, let player, player.rate != 0 { player.rate = newSpeed }
    }

    private func report() {
        guard let player, pendingSeek == nil else { return }
        let seconds = CMTimeGetSeconds(player.currentTime())
        guard seconds.isFinite else { return }
        ReadAlongBridgeKt.readAlongProgress(
            audioIndex: Int32(index),
            seconds: seconds,
            playing: player.timeControlStatus == .playing,
            buffering: player.timeControlStatus == .waitingToPlayAtSpecifiedRate
        )
    }

    func release() {
        wantsToPlay = false
        if let timeObserver, let player { player.removeTimeObserver(timeObserver) }
        timeObserver = nil
        if let endObserver { NotificationCenter.default.removeObserver(endObserver) }
        endObserver = nil
        controlObservation = nil
        itemObservation = nil
        player?.pause()
        player?.replaceCurrentItem(with: nil)
        player = nil
        loader = nil
    }
}
