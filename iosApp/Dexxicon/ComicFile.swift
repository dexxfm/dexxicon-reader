import CryptoKit
import Foundation
import ReadiumZIPFoundation

/// A comic's pages, read one at a time from wherever the comic is.
protocol ComicPages: AnyObject, Sendable {
    var count: Int { get }
    /// The page at `index` (0-based), as the image file it is.
    func data(at index: Int) async throws -> Data
    func close()
}

/// Opens a comic for `ComicPagerViewController`: a CBZ (ZIP) or a CBR (RAR), downloaded or on its
/// server.
///
/// issue #923 — a CBR used to be downloaded whole, unpacked and written out again as a CBZ before its
/// first page showed. Now both kinds are read where they are, page by page: a CBZ on a server that
/// gives out parts of files from there (issue #707, `RemoteZipSource`), anything else while it
/// downloads (`ArrivingFile`).
///
/// What the server calls the file isn't trusted (issues #170 and #171: a book asked for as a .cbz was
/// a RAR): its first bytes say what it is.
enum ComicFile {
    enum OpenError: Error {
        case unreadable
    }

    private static let cacheDir: URL = {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("comic-files", isDirectory: true)
        // Left behind by a comic that was open when the app was stopped.
        let leftovers = (try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil)) ?? []
        for file in leftovers where file.pathExtension == "part" { try? FileManager.default.removeItem(at: file) }
        // The CBZ copies earlier versions made of every comic.
        try? FileManager.default.removeItem(
            at: FileManager.default.temporaryDirectory.appendingPathComponent("comic-cbz", isDirectory: true)
        )
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }()

    static func open(url: URL, authHeader: String?) async throws -> ComicPages {
        if url.isFileURL { return try await open(file: url) }
        // Fetched before: the file itself, whole.
        let kept = cacheDir.appendingPathComponent(sha1(url.absoluteString))
        if FileManager.default.fileExists(atPath: kept.path) { return try await open(file: kept) }

        if let source = await RemoteZipSource(url: url, authHeader: authHeader),
           let archive = try? await Archive(url: nil, dataSource: source, defaultReadChunkSize: 256 * 1024),
           let pages = try? await ZipPages(archive), pages.count > 0 {
            return pages
        }

        guard let arriving = try? await ArrivingFile(source: url, authHeader: authHeader, finished: kept) else {
            // The server didn't say how long the file is, or the sign-in has run out.
            try await fetchWhole(url, authHeader: authHeader, to: kept)
            return try await open(file: kept)
        }
        do {
            try await arriving.need(0..<8)
            if try isRar(arriving.url) {
                if let pages = try? await RarPages(arriving) { return pages }
                // Not one whose pages can be found ahead: read once it's all here.
                try await arriving.need(0..<arriving.length)
                return try RarPages(file: arriving.url, arriving: arriving)
            }
            try await arriving.need(0..<arriving.length)
            return try await ZipPages(Archive(url: arriving.url, accessMode: .read), arriving: arriving)
        } catch {
            arriving.close()
            throw error
        }
    }

    private static func fetchWhole(_ url: URL, authHeader: String?, to kept: URL) async throws {
        var request = URLRequest(url: url)
        if let authHeader { request.setValue(authHeader, forHTTPHeaderField: "Authorization") }
        var (file, response) = try await URLSession.shared.download(for: request)
        if (response as? HTTPURLResponse)?.statusCode != 200,
           let renewed = await RemoteZipSource.renewedSignIn(request, response) {
            request.setValue(renewed, forHTTPHeaderField: "Authorization")
            (file, response) = try await URLSession.shared.download(for: request)
        }
        guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw URLError(.badServerResponse) }
        try? FileManager.default.removeItem(at: kept)
        try FileManager.default.moveItem(at: file, to: kept)
    }

    private static func open(file: URL) async throws -> ComicPages {
        if try isRar(file) { return try RarPages(file: file, arriving: nil) }
        return try await ZipPages(Archive(url: file, accessMode: .read))
    }

    private static func isRar(_ file: URL) throws -> Bool {
        let handle = try FileHandle(forReadingFrom: file)
        defer { try? handle.close() }
        // "Rar!\x1A\x07": RAR4 has 0x00 next, RAR5 has 0x01.
        return try handle.read(upToCount: 6) == Data([0x52, 0x61, 0x72, 0x21, 0x1A, 0x07])
    }

    /// Whether the file at `path` in an archive is one of the comic's pages.
    static func isPage(_ path: String) -> Bool {
        imageExtensions.contains((path as NSString).pathExtension.lowercased())
    }

    /// Reading order: by name, page 10 after page 9.
    static func comesBefore(_ a: String, _ b: String) -> Bool {
        a.localizedStandardCompare(b) == .orderedAscending
    }

    private static let imageExtensions: Set<String> = ["jpg", "jpeg", "png", "gif", "webp", "bmp"]

    private static func sha1(_ string: String) -> String {
        Insecure.SHA1.hash(data: Data(string.utf8))
            .map { String(format: "%02x", $0) }
            .joined()
    }
}

/// A CBZ's pages.
final class ZipPages: ComicPages, @unchecked Sendable {
    private let archive: Archive
    private let entries: [Entry]
    /// The download it's read from, when there is one.
    private let arriving: ArrivingFile?

    init(_ archive: Archive, arriving: ArrivingFile? = nil) async throws {
        self.archive = archive
        self.arriving = arriving
        entries = try await archive.entries()
            .filter { ComicFile.isPage($0.path) }
            .sorted { ComicFile.comesBefore($0.path, $1.path) }
    }

    var count: Int { entries.count }

    func data(at index: Int) async throws -> Data {
        var data = Data()
        _ = try await archive.extract(entries[index]) { data.append($0) }
        return data
    }

    func close() { arriving?.close() }
}
