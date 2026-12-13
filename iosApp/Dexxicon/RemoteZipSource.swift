import Foundation
import ReadiumZIPFoundation
import SharedKit

/// issue #707: a ZIP on a server, read in pieces, so a comic shows its first page without being
/// downloaded whole (Android reads them this way too). ReadiumZIPFoundation asks it for small
/// reads; each request to the server takes a stretch ahead, and the last few stretches are kept,
/// so a page is one or two requests.
///
/// Readium's own remote ZIP reading isn't used because it asks for bytes past the end of the
/// file, which servers refuse (see `RemoteFileCache`).
final class RemoteZipSource: DataSource {
    let isWritable = false
    private let reader: Reader

    /// Nil unless the server gives out parts of the file and the file is a ZIP: a CBR, a server
    /// that only sends whole files, or one whose login signs a single request (Digest).
    init?(url: URL, authHeader: String?) async {
        guard authHeader?.hasPrefix("Digest ") != true else { return nil }
        guard let reader = await Reader(url: url, authHeader: authHeader) else { return nil }
        self.reader = reader
    }

    func length() async throws -> UInt64 { reader.length }

    func openRead() async throws -> DataSourceTransaction { Transaction(reader: reader) }

    private actor Transaction: DataSourceTransaction {
        private let reader: Reader
        private var offset: UInt64 = 0

        init(reader: Reader) { self.reader = reader }

        func position() -> UInt64 { offset }

        func seek(to position: UInt64) { offset = position }

        func read(length: Int) async throws -> Data {
            let data = try await reader.read(at: offset, length: length)
            offset += UInt64(data.count)
            return data
        }
    }

    private actor Reader {
        nonisolated let length: UInt64
        private var request: URLRequest
        private var stretches: [(start: UInt64, data: Data)]

        private static let ahead: UInt64 = 1 << 20
        private static let kept = 8
        /// Room for a ZIP's closing record and a comic's list of pages.
        private static let tail = 128 * 1024

        init?(url: URL, authHeader: String?) async {
            var request = URLRequest(url: url)
            if let authHeader { request.setValue(authHeader, forHTTPHeaderField: "Authorization") }
            self.request = request

            // The end of the file first: it holds the list of pages, and the answer has the length.
            guard let (tail, total) = try? await Self.probe(request, range: "bytes=-\(Self.tail)"),
                  tail.range(of: Data([0x50, 0x4B, 0x05, 0x06]), options: .backwards) != nil,
                  UInt64(tail.count) <= total else { return nil }
            length = total
            stretches = [(total - UInt64(tail.count), tail)]
        }

        func read(at offset: UInt64, length wanted: Int) async throws -> Data {
            let end = min(offset + UInt64(max(0, wanted)), length)
            var data = Data()
            var at = offset
            while at < end {
                let stretch = try await stretch(holding: at, until: end)
                let from = stretch.data.startIndex + Int(at - stretch.start)
                let count = min(Int(end - at), stretch.data.endIndex - from)
                guard count > 0 else { throw URLError(.badServerResponse) }
                data.append(stretch.data[from..<(from + count)])
                at += UInt64(count)
            }
            return data
        }

        private func stretch(holding at: UInt64, until end: UInt64) async throws -> (start: UInt64, data: Data) {
            func holds(_ stretch: (start: UInt64, data: Data)) -> Bool {
                stretch.start <= at && at < stretch.start + UInt64(stretch.data.count)
            }
            if let index = stretches.firstIndex(where: holds) { return stretches[index] }
            let last = min(max(end, at + Self.ahead), length) - 1
            let data = try await fetch(range: "bytes=\(at)-\(last)")
            let fetched = (start: at, data: data)
            // The list of pages stays; the oldest of the others makes room.
            if stretches.count >= Self.kept { stretches.remove(at: 1) }
            stretches.append(fetched)
            return fetched
        }

        /// The first request: read as it arrives, so a server that answers with the whole file
        /// instead of the part asked for is hung up on at once.
        private static func probe(_ request: URLRequest, range: String) async throws -> (Data, UInt64) {
            let (bytes, response) = try await URLSession.shared.bytes(for: part(of: request, range))
            guard let total = total(response) else {
                bytes.task.cancel()
                throw URLError(.badServerResponse)
            }
            var data = Data()
            data.reserveCapacity(tail)
            for try await byte in bytes { data.append(byte) }
            return (data, total)
        }

        /// The sign-in can run out while the comic is open: then it's renewed, and the part asked
        /// for once more.
        private func fetch(range: String) async throws -> Data {
            let sent = request
            let (data, response) = try await URLSession.shared.data(for: Self.part(of: sent, range))
            if Self.total(response) != nil { return data }
            guard let renewed = await Self.renewedSignIn(sent, response) else { throw URLError(.badServerResponse) }
            request.setValue(renewed, forHTTPHeaderField: "Authorization")
            let (again, secondResponse) = try await URLSession.shared.data(for: Self.part(of: request, range))
            guard Self.total(secondResponse) != nil else { throw URLError(.badServerResponse) }
            return again
        }

        /// A new `Authorization` value when the server turned the one sent down; else nil.
        private static func renewedSignIn(_ request: URLRequest, _ response: URLResponse) async -> String? {
            guard let url = request.url, let status = (response as? HTTPURLResponse)?.statusCode else { return nil }
            return await withCheckedContinuation { continuation in
                MainViewControllerKt.renewedAuthHeader(
                    url: url.absoluteString,
                    status: Int32(status),
                    rejected: request.value(forHTTPHeaderField: "Authorization")
                ) { continuation.resume(returning: $0) }
            }
        }

        private static func part(of request: URLRequest, _ range: String) -> URLRequest {
            var request = request
            request.setValue(range, forHTTPHeaderField: "Range")
            request.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
            return request
        }

        /// How long the whole file is, from an answer that holds the part asked for; else nil.
        private static func total(_ response: URLResponse) -> UInt64? {
            guard let http = response as? HTTPURLResponse, http.statusCode == 206 else { return nil }
            return http.value(forHTTPHeaderField: "Content-Range")?.split(separator: "/").last.flatMap { UInt64($0) }
        }
    }
}
