import Foundation
import SharedKit

/// issue #923 — a comic on a server that can be read while it downloads (Android has the same, see
/// `ArrivingFile.kt`). The file at `url` is made as long as the comic from the start and fills up from
/// its beginning. `need` brings a stretch further on before that, when the server gives out parts of
/// files, and otherwise waits for the download to get there.
///
/// `close` stops the download. An unfinished file is deleted; a whole one is moved to `finished`.
final class ArrivingFile: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    let url: URL
    private(set) var length: UInt64 = 0

    private let finished: URL
    private let lock = NSLock()
    private var request: URLRequest
    private var session: URLSession?
    private var output: FileHandle?

    // Guarded by `lock`.
    private var arrived: UInt64 = 0
    private var stopped: Error?
    private var closed = false
    private var givesParts: Bool
    private var fetched: [Range<UInt64>] = []
    private var started: CheckedContinuation<Void, Error>?
    private var waiting: [(until: UInt64, continuation: CheckedContinuation<Void, Error>)] = []

    /// The download gets to anything this near by itself, sooner than it could be asked for.
    private static let soon: UInt64 = 64 * 1024

    /// Starts the download of `source`; returns once the server has said how long the comic is.
    init(source: URL, authHeader: String?, finished: URL) async throws {
        var request = URLRequest(url: source)
        if let authHeader { request.setValue(authHeader, forHTTPHeaderField: "Authorization") }
        request.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
        self.request = request
        self.finished = finished
        // A Digest sign-in is good for one request only.
        givesParts = authHeader?.hasPrefix("Digest ") != true
        url = finished.deletingLastPathComponent().appendingPathComponent("\(UUID().uuidString).part")
        super.init()

        guard FileManager.default.createFile(atPath: url.path, contents: nil) else { throw URLError(.cannotCreateFile) }
        output = try FileHandle(forWritingTo: url)
        let queue = OperationQueue()
        queue.maxConcurrentOperationCount = 1
        let session = URLSession(configuration: .default, delegate: self, delegateQueue: queue)
        self.session = session
        do {
            try await withCheckedThrowingContinuation { continuation in
                lock.withLock { started = continuation }
                session.dataTask(with: request).resume()
            }
        } catch {
            close()
            throw error
        }
    }

    /// Returns once `range` of the file is in place.
    func need(_ range: Range<UInt64>) async throws {
        let range = range.clamped(to: 0..<length)
        let alone = try lock.withLock { () throws -> Bool in
            if closed { throw CancellationError() }
            if range.upperBound <= arrived || fetched.contains(where: { $0.contains(range) }) { return false }
            return givesParts && (stopped != nil || range.lowerBound > arrived + Self.soon)
        }
        if alone {
            do {
                if try await fetch(range) { return }
            } catch {
                // The download may still bring it; if that has stopped too, there's nothing to wait for.
                if lock.withLock({ closed || stopped != nil }) { throw error }
            }
            lock.withLock { givesParts = false }
        }
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            let result: Result<Void, Error>? = lock.withLock {
                if closed { return .failure(CancellationError()) }
                if range.upperBound <= arrived || fetched.contains(where: { $0.contains(range) }) { return .success(()) }
                if let stopped { return .failure(stopped) }
                waiting.append((range.upperBound, continuation))
                return nil
            }
            if let result { continuation.resume(with: result) }
        }
    }

    /// Whether everything has arrived.
    var isWhole: Bool { lock.withLock { arrived == length && stopped == nil } }

    func close() {
        let (waiters, whole) = lock.withLock { () -> ([CheckedContinuation<Void, Error>], Bool) in
            guard !closed else { return ([], false) }
            closed = true
            defer { waiting = [] }
            return (waiting.map(\.continuation), length > 0 && arrived == length && stopped == nil)
        }
        session?.invalidateAndCancel()
        waiters.forEach { $0.resume(throwing: CancellationError()) }
        if whole {
            try? FileManager.default.removeItem(at: finished)
            try? FileManager.default.moveItem(at: url, to: finished)
        }
        try? FileManager.default.removeItem(at: url)
    }

    // MARK: One stretch by itself

    /// Puts `range` in place; false when the server sent something other than that part.
    private func fetch(_ range: Range<UInt64>) async throws -> Bool {
        var sent = lock.withLock { request }
        sent.setValue("bytes=\(range.lowerBound)-\(range.upperBound - 1)", forHTTPHeaderField: "Range")
        var (data, response) = try await URLSession.shared.data(for: sent)
        // The sign-in can run out while the comic is open: then it's renewed, and asked for once more.
        if (response as? HTTPURLResponse)?.statusCode != 206,
           let renewed = await RemoteZipSource.renewedSignIn(sent, response) {
            lock.withLock { request.setValue(renewed, forHTTPHeaderField: "Authorization") }
            sent.setValue(renewed, forHTTPHeaderField: "Authorization")
            (data, response) = try await URLSession.shared.data(for: sent)
        }
        guard (response as? HTTPURLResponse)?.statusCode == 206, data.count == range.count else { return false }
        // A handle of its own: the download writes through the other.
        let file = try FileHandle(forWritingTo: url)
        defer { try? file.close() }
        try file.seek(toOffset: range.lowerBound)
        try file.write(contentsOf: data)
        lock.withLock { fetched.append(range) }
        return true
    }

    // MARK: The download

    func urlSession(
        _ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse,
        completionHandler: @escaping (URLSession.ResponseDisposition) -> Void
    ) {
        do {
            guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
                throw URLError(.badServerResponse)
            }
            // Without its length the archive can't be read before it's all here.
            guard response.expectedContentLength > 0 else { throw URLError(.cannotParseResponse) }
            length = UInt64(response.expectedContentLength)
            try output?.truncate(atOffset: length)
            try output?.seek(toOffset: 0)
        } catch {
            completionHandler(.cancel)
            begin(.failure(error))
            return
        }
        completionHandler(.allow)
        begin(.success(()))
    }

    private func begin(_ result: Result<Void, Error>) {
        let continuation = lock.withLock { () -> CheckedContinuation<Void, Error>? in
            defer { started = nil }
            return started
        }
        continuation?.resume(with: result)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        do {
            try output?.write(contentsOf: data)
        } catch {
            dataTask.cancel()
            stop(error)
            return
        }
        let ready = lock.withLock { () -> [CheckedContinuation<Void, Error>] in
            arrived += UInt64(data.count)
            defer { waiting.removeAll { $0.until <= arrived } }
            return waiting.filter { $0.until <= arrived }.map(\.continuation)
        }
        ready.forEach { $0.resume() }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        try? output?.close()
        begin(.failure(error ?? URLError(.badServerResponse)))
        if let error {
            stop(error)
        } else if lock.withLock({ arrived < length }) {
            stop(URLError(.networkConnectionLost))
        }
    }

    private func stop(_ error: Error) {
        let waiters = lock.withLock { () -> [CheckedContinuation<Void, Error>] in
            if stopped == nil { stopped = error }
            defer { waiting = [] }
            return waiting.map(\.continuation)
        }
        waiters.forEach { $0.resume(throwing: error) }
    }
}

private extension Range where Bound == UInt64 {
    func contains(_ other: Range<UInt64>) -> Bool {
        lowerBound <= other.lowerBound && other.upperBound <= upperBound
    }
}
