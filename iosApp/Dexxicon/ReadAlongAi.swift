import AudioToolbox
import Foundation
import ReadiumShared
import SharedKit
import XRayLlamaCore

/// issue #870, part 2 — Read Along (AI)'s listening model on the iPhone: whisper.cpp, built on the
/// same ggml as X-Ray's llama.cpp, through the C API Android shares (core/llama, `dx_whisper.h`).
/// Kotlin decides everything else (`AiReadAlongController`): when to load, what to hear, what the
/// words mean. Every call but `cancel()` comes from one background thread.
final class ReadAlongWhisperCpp: NSObject, ReadAlongWhisper {
    static func install() {
        ReadAlongAiBridgeKt.readAlongAiSetWhisper(whisper: ReadAlongWhisperCpp())
    }

    private let lock = NSLock()
    private var session: OpaquePointer?

    func load(path: String) -> Bool {
        unload()
        guard let made = dx_whisper_load(path) else { return false }
        lock.withLock { session = made }
        return true
    }

    func transcribe(pcm: Data, languageCode language: String?) -> String? {
        guard let s = lock.withLock({ session }) else { return nil }
        var length = 0
        let count = Int32(pcm.count / MemoryLayout<Float>.size)
        let text: UnsafeMutablePointer<CChar>? = pcm.withUnsafeBytes { raw in
            let samples = raw.bindMemory(to: Float.self).baseAddress
            if let language {
                return language.withCString { dx_whisper_transcribe(s, samples, count, $0, Self.threads, &length) }
            }
            return dx_whisper_transcribe(s, samples, count, nil, Self.threads, &length)
        }
        guard let text else { return nil }
        defer { dx_whisper_free_text(text) }
        return text.withMemoryRebound(to: UInt8.self, capacity: length) {
            String(decoding: UnsafeBufferPointer(start: $0, count: length), as: UTF8.self)
        }
    }

    func cancel() {
        lock.withLock {
            if let session { dx_whisper_cancel(session) }
        }
    }

    func unload() {
        let old = lock.withLock { () -> OpaquePointer? in
            defer { session = nil }
            return session
        }
        if let old { dx_whisper_free(old) }
    }

    /// Four, the speed test's best (owner, 2026-12-20), leaving two cores for the player and the
    /// page, as on Android.
    private static let threads: Int32 = Int32(min(4, max(1, ProcessInfo.processInfo.activeProcessorCount - 2)))
}

/// issue #870, part 2 — the audiobook's sound as the listening model hears it: 16 kHz mono
/// floats, decoded by `ExtAudioFile` (AAC, MP3…). A file on the phone is read from disk; a
/// server's is read a block at a time with HTTP range requests (`AVAssetReader` can't read a
/// server's file), so a long M4B is never downloaded whole. One file stays open between pieces.
final class ReadAlongAiSound {
    private let queue = DispatchQueue(label: "net.dexxicon.readalong-ai.sound", qos: .utility)
    private var open: OpenAudio?

    static let sampleRate: Double = 16_000

    /// `url`'s sound from `from` to `to` seconds, answered on a background thread; nil when it can't be read.
    func read(url: String, authHeader: String?, from: Double, to: Double, done: @escaping (Data?) -> Void) {
        queue.async { [weak self] in
            done(self?.decode(url: url, authHeader: authHeader, from: from, to: to))
        }
    }

    func close() {
        queue.async { [weak self] in self?.open = nil }
    }

    private func decode(url: String, authHeader: String?, from: Double, to: Double) -> Data? {
        if open?.url != url {
            open = nil
            open = OpenAudio(url: url, authHeader: authHeader)
        }
        guard let file = open, to > from else { return nil }
        guard ExtAudioFileSeek(file.ext, Int64(max(0, from) * file.fileRate)) == noErr else {
            NSLog("[ReadAlongAi] Couldn't seek to \(from) s")
            open = nil
            return nil
        }
        let wanted = Int((to - from) * Self.sampleRate)
        var samples = [Float](repeating: 0, count: wanted)
        var got = 0
        while got < wanted {
            var frames = UInt32(min(16_384, wanted - got))
            let status = samples.withUnsafeMutableBufferPointer { buffer -> OSStatus in
                var list = AudioBufferList(
                    mNumberBuffers: 1,
                    mBuffers: AudioBuffer(
                        mNumberChannels: 1,
                        mDataByteSize: frames * 4,
                        mData: UnsafeMutableRawPointer(buffer.baseAddress! + got)
                    )
                )
                return ExtAudioFileRead(file.ext, &frames, &list)
            }
            if status != noErr {
                NSLog("[ReadAlongAi] Couldn't decode the audiobook: \(status)")
                if got == 0 {
                    open = nil
                    return nil
                }
                break
            }
            if frames == 0 { break }
            got += Int(frames)
        }
        return samples[0 ..< got].withUnsafeBufferPointer { Data(buffer: $0) }
    }
}

/// One open audio file, decoding to 16 kHz mono floats.
private final class OpenAudio {
    let url: String
    let ext: ExtAudioFileRef
    let fileRate: Double
    private var audioFile: AudioFileID?
    private let source: RangeSource?

    init?(url: String, authHeader: String?) {
        guard let address = URL(string: url) else { return nil }
        self.url = url
        var ext: ExtAudioFileRef?
        if address.isFileURL {
            source = nil
            guard ExtAudioFileOpenURL(address as CFURL, &ext) == noErr, let ext else {
                NSLog("[ReadAlongAi] Couldn't open \(address.lastPathComponent)")
                return nil
            }
            self.ext = ext
        } else {
            guard let source = RangeSource(url: address, authHeader: authHeader) else { return nil }
            self.source = source
            var file: AudioFileID?
            let opened = AudioFileOpenWithCallbacks(
                Unmanaged.passUnretained(source).toOpaque(),
                { data, position, count, buffer, actual in
                    let source = Unmanaged<RangeSource>.fromOpaque(data).takeUnretainedValue()
                    let read = source.read(at: position, count: Int(count), into: buffer)
                    actual.pointee = UInt32(max(0, read))
                    return read < 0 ? kAudioFileUnspecifiedError : noErr
                },
                nil,
                { data in Unmanaged<RangeSource>.fromOpaque(data).takeUnretainedValue().size },
                nil,
                source.typeHint,
                &file
            )
            guard opened == noErr, let file else {
                NSLog("[ReadAlongAi] Couldn't open the audiobook: \(opened)")
                return nil
            }
            audioFile = file
            guard ExtAudioFileWrapAudioFileID(file, false, &ext) == noErr, let ext else {
                AudioFileClose(file)
                return nil
            }
            self.ext = ext
        }
        var format = AudioStreamBasicDescription()
        var size = UInt32(MemoryLayout<AudioStreamBasicDescription>.size)
        ExtAudioFileGetProperty(ext!, kExtAudioFileProperty_FileDataFormat, &size, &format)
        fileRate = format.mSampleRate > 0 ? format.mSampleRate : 44_100
        var client = AudioStreamBasicDescription(
            mSampleRate: ReadAlongAiSound.sampleRate,
            mFormatID: kAudioFormatLinearPCM,
            mFormatFlags: kAudioFormatFlagIsFloat | kAudioFormatFlagIsPacked,
            mBytesPerPacket: 4,
            mFramesPerPacket: 1,
            mBytesPerFrame: 4,
            mChannelsPerFrame: 1,
            mBitsPerChannel: 32,
            mReserved: 0
        )
        guard ExtAudioFileSetProperty(
            ext!, kExtAudioFileProperty_ClientDataFormat, UInt32(MemoryLayout<AudioStreamBasicDescription>.size), &client
        ) == noErr else {
            NSLog("[ReadAlongAi] Can't decode this audiobook's format")
            return nil // deinit closes it
        }
    }

    deinit {
        ExtAudioFileDispose(ext)
        if let audioFile { AudioFileClose(audioFile) }
    }
}

/// A server's audio file, read in 512 KB blocks with HTTP range requests, the last 48 kept (as Android's).
private final class RangeSource {
    let url: URL
    let authHeader: String?
    private(set) var size: Int64 = 0
    private(set) var typeHint: AudioFileTypeID = 0
    private var blocks: [Int64: Data] = [:]
    private var recent: [Int64] = []
    /// The whole file, when the server ignores ranges.
    private var whole: Data?
    private let session: URLSession = {
        let configuration = URLSessionConfiguration.default
        configuration.timeoutIntervalForRequest = 30
        return URLSession(configuration: configuration)
    }()

    private static let blockSize: Int64 = 512 * 1024
    private static let keep = 48

    init?(url: URL, authHeader: String?) {
        self.url = url
        self.authHeader = authHeader
        guard let first = get(0 ... 0) else {
            NSLog("[ReadAlongAi] Couldn't reach the audiobook")
            return nil
        }
        let (data, response) = first
        if response.statusCode == 206, let range = response.value(forHTTPHeaderField: "Content-Range"),
           let total = range.split(separator: "/").last.flatMap({ Int64($0) }) {
            size = total
        } else {
            whole = data
            size = Int64(data.count)
        }
        typeHint = Self.typeHint(path: url.pathExtension, mime: response.mimeType)
    }

    /// Reads `count` bytes at `position` into `buffer`; how many were read, or -1 when none could be.
    func read(at position: Int64, count: Int, into buffer: UnsafeMutableRawPointer) -> Int {
        let end = min(position + Int64(count), size)
        var done = 0
        var at = position
        while at < end {
            let source: Data
            let offset: Int
            if let whole {
                source = whole
                offset = Int(at)
            } else {
                let index = at / Self.blockSize
                guard let data = block(index) else { return done > 0 ? done : -1 }
                source = data
                offset = Int(at - index * Self.blockSize)
            }
            let n = min(source.count - offset, Int(end - at))
            if n <= 0 { break }
            source.withUnsafeBytes { raw in
                (buffer + done).copyMemory(from: raw.baseAddress! + offset, byteCount: n)
            }
            done += n
            at += Int64(n)
        }
        return done
    }

    private func block(_ index: Int64) -> Data? {
        if let kept = blocks[index] {
            recent.removeAll { $0 == index }
            recent.append(index)
            return kept
        }
        let start = index * Self.blockSize
        let last = min(start + Self.blockSize, size) - 1
        guard last >= start, let data = get(start ... last)?.0 else { return nil }
        blocks[index] = data
        recent.append(index)
        if recent.count > Self.keep { blocks[recent.removeFirst()] = nil }
        return data
    }

    private func get(_ range: ClosedRange<Int64>) -> (Data, HTTPURLResponse)? {
        var request = URLRequest(url: url)
        request.setValue("bytes=\(range.lowerBound)-\(range.upperBound)", forHTTPHeaderField: "Range")
        if let authHeader { request.setValue(authHeader, forHTTPHeaderField: "Authorization") }
        let done = DispatchSemaphore(value: 0)
        var answer: (Data, HTTPURLResponse)?
        session.dataTask(with: request) { data, response, _ in
            if let data, let http = response as? HTTPURLResponse, (200 ..< 300).contains(http.statusCode) {
                answer = (data, http)
            }
            done.signal()
        }.resume()
        done.wait()
        return answer
    }

    /// The file's type, for Core Audio: from its name, else what the server says it is.
    private static func typeHint(path: String, mime: String?) -> AudioFileTypeID {
        switch path.lowercased() {
        case "m4b": return kAudioFileM4BType
        case "m4a", "mp4": return kAudioFileM4AType
        case "mp3": return kAudioFileMP3Type
        case "aac": return kAudioFileAAC_ADTSType
        case "flac": return kAudioFileFLACType
        case "wav": return kAudioFileWAVEType
        default: break
        }
        switch mime?.lowercased() ?? "" {
        case "audio/mpeg", "audio/mp3": return kAudioFileMP3Type
        case "audio/mp4", "audio/m4a", "audio/x-m4a", "audio/m4b", "audio/x-m4b", "audio/aac": return kAudioFileM4AType
        case "audio/flac", "audio/x-flac": return kAudioFileFLACType
        default: return 0
        }
    }
}

/// issue #870, part 2 — the book's sentences for Read Along (AI), as read aloud splits them
/// (`ReadAloudSpeaker.tokenizerFactory`, which also splits sentences Readium runs together), each
/// with a locator carrying a little of the text around it.
enum ReadAlongAiSentences {
    static func find(in publication: Publication, language: Language?) async -> [ReadAlongAiSentenceOut]? {
        guard let content = publication.content(from: nil) else { return nil }
        let tokenize = ReadAloudSpeaker.tokenizerFactory(language)
        let iterator = content.iterator()
        var out: [ReadAlongAiSentenceOut] = []
        do {
            while let element = try await iterator.next() {
                if Task.isCancelled { return nil }
                guard element is TextContentElement else { continue }
                for piece in try tokenize(element) {
                    guard let text = piece as? TextContentElement else { continue }
                    for segment in text.segments {
                        let sentence = segment.text.trimmingCharacters(in: .whitespacesAndNewlines)
                        guard sentence.contains(where: { $0.isLetter || $0.isNumber }) else { continue }
                        let locator = segment.locator.copy(text: {
                            $0.before = $0.before.map { String($0.suffix(contextCharacters)) }
                            $0.after = $0.after.map { String($0.prefix(contextCharacters)) }
                            if $0.highlight == nil { $0.highlight = sentence }
                        })
                        guard let json = try? locator.jsonString() else { continue }
                        out.append(ReadAlongAiSentenceOut(
                            text: sentence,
                            locatorJson: json,
                            href: locator.href.string,
                            progression: locator.locations.progression ?? 0
                        ))
                    }
                }
            }
        } catch {
            NSLog("[ReadAlongAi] Couldn't read all of the book's text: \(error)")
            return out.isEmpty ? nil : out
        }
        return out
    }

    /// The first sentence from [locator] on (the page's first visible element), found the same
    /// way as the book's sentences so its progression compares with theirs. The navigator's own
    /// progression counts pages, not text, and can land a page early or late.
    static func first(in publication: Publication, from locator: Locator, language: Language?) async -> Locator? {
        guard let content = publication.content(from: locator) else { return nil }
        let tokenize = ReadAloudSpeaker.tokenizerFactory(language)
        let iterator = content.iterator()
        var looked = 0
        while looked < 20, let element = try? await iterator.next() {
            looked += 1
            guard element is TextContentElement, let pieces = try? tokenize(element) else { continue }
            for piece in pieces {
                guard let text = piece as? TextContentElement else { continue }
                for segment in text.segments where segment.locator.locations.progression != nil {
                    let sentence = segment.text.trimmingCharacters(in: .whitespacesAndNewlines)
                    if sentence.contains(where: { $0.isLetter || $0.isNumber }) { return segment.locator }
                }
            }
        }
        return nil
    }

    private static let contextCharacters = 32
}
