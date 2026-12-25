import Cunrar
import Foundation
import SharedKit
import Unrar

/// issue #923 — a CBR's pages, unpacked one at a time straight from the file.
///
/// [Unrar](https://github.com/mtgto/Unrar.swift) wraps RARLAB's own library (issue #107), which only
/// reads files. For one still downloading, what it's about to read is put in place first: the head of
/// each block, to list the pages, then each page's own data (`RarBlocks` says where those are).
///
/// In a solid archive a page can only be unpacked after all those before it, so one pass goes through
/// the archive, and the pages it has been past are kept in a folder until the comic closes.
final class RarPages: ComicPages, @unchecked Sendable {
    private struct Page {
        let name: String
        /// Where it comes among the archive's files.
        let place: Int
        /// Its block in the file, for one that's still downloading.
        let block: Range<UInt64>?
    }

    private let file: URL
    private let pages: [Page]
    private let arriving: ArrivingFile?
    private let solid: SolidPass?
    /// Pages are unpacked one at a time.
    private let queue = DispatchQueue(label: "comic-unpack", qos: .userInitiated)

    /// A file that is all here (`arriving`: the download it came from, closed with the comic).
    convenience init(file: URL, arriving: ArrivingFile?) throws {
        try self.init(file: file, arriving: arriving, blocks: nil)
    }

    /// One still downloading: finds the pages by going from block to block.
    convenience init(_ arriving: ArrivingFile) async throws {
        try self.init(file: arriving.url, arriving: arriving, blocks: await Self.fileBlocks(arriving))
    }

    private init(file: URL, arriving: ArrivingFile?, blocks: [Range<UInt64>]?) throws {
        self.file = file
        let archive = try Unrar.Archive(fileURL: file)
        let entries = try archive.entries()
        if let blocks, blocks.count != entries.count { throw ComicFile.OpenError.unreadable }
        guard !archive.isHeaderEncrypted, !entries.contains(where: \.encrypted) else { throw ComicFile.OpenError.unreadable }
        pages = entries.enumerated()
            .filter { !$0.element.directory && ComicFile.isPage($0.element.fileName) }
            .map { Page(name: $0.element.fileName, place: $0.offset, block: blocks?[$0.offset]) }
            .sorted { ComicFile.comesBefore($0.name, $1.name) }
        self.arriving = arriving
        solid = try SolidPass(file: file, pages: Set(pages.map(\.place)))
    }

    var count: Int { pages.count }

    func data(at index: Int) async throws -> Data {
        let page = pages[index]
        if let arriving, let block = page.block {
            // A solid archive is unpacked from its start.
            try await arriving.need(solid == nil ? block : 0..<block.upperBound)
        }
        return try await withCheckedThrowingContinuation { continuation in
            queue.async { [self] in
                continuation.resume(with: Result { try solid?.data(at: page.place) ?? unpack(page.place) })
            }
        }
    }

    private func unpack(_ place: Int) throws -> Data {
        let pass = try RarPass(file: file)
        for _ in 0..<place { try pass.skip() }
        return try pass.unpack()
    }

    func close() {
        arriving?.close()
        queue.async { [solid] in solid?.close() }
    }

    /// Where each file's block is, with the head of every block put in place on the way.
    private static func fileBlocks(_ arriving: ArrivingFile) async throws -> [Range<UInt64>] {
        let file = try FileHandle(forReadingFrom: arriving.url)
        defer { try? file.close() }
        let headBytes = UInt64(RarBlocks.shared.HEAD_BYTES)

        func head(at offset: UInt64) async throws -> Data {
            let end = min(offset + headBytes, arriving.length)
            try await arriving.need(offset..<end)
            try file.seek(toOffset: offset)
            return try file.read(upToCount: Int(end - offset)) ?? Data()
        }

        let signature = MainViewControllerKt.rarSignatureSize(head: try await head(at: 0))
        guard signature > 0 else { throw ComicFile.OpenError.unreadable }
        var offset = UInt64(signature)
        var blocks: [Range<UInt64>] = []
        while offset < arriving.length {
            guard let block = MainViewControllerKt.rarBlock(head: try await head(at: offset), signatureSize: signature) else {
                throw ComicFile.OpenError.unreadable
            }
            let end = offset + UInt64(block.size)
            guard end <= arriving.length else { throw ComicFile.OpenError.unreadable }
            if block.kind == .file {
                blocks.append(offset..<end)
            } else if block.kind == .end {
                break
            } else if UInt64(block.size) <= smallExtra {
                // The archive's comment or its own list of files, which the library reads as it opens.
                try await arriving.need(offset..<end)
            }
            offset = end
        }
        return blocks
    }

    private static let smallExtra: UInt64 = 256 * 1024
}

/// Goes through an archive's files from the first to the last.
private final class RarPass {
    private let handle: UnsafeMutableRawPointer
    let isSolid: Bool

    init(file: URL) throws {
        var flags = RAROpenArchiveDataEx()
        flags.OpenMode = UInt32(RAR_OM_EXTRACT)
        let opened = file.path.withCString { path -> UnsafeMutableRawPointer? in
            flags.ArcName = UnsafeMutablePointer(mutating: path)
            return UnsafeMutableRawPointer(RAROpenArchiveEx(&flags))
        }
        guard let opened else { throw ComicFile.OpenError.unreadable }
        guard flags.OpenResult == ERAR_SUCCESS else {
            RARCloseArchive(opened)
            throw ComicFile.OpenError.unreadable
        }
        handle = opened
        isSolid = flags.Flags & UInt32(ROADF_SOLID) != 0
    }

    deinit { RARCloseArchive(handle) }

    func skip() throws { try next(RAR_SKIP) }

    /// The next file, unpacked to memory: nothing is written to disk.
    func unpack() throws -> Data {
        let data = NSMutableData()
        RARSetCallback(handle, { message, user, bytes, count in
            if message == UCM_PROCESSDATA.rawValue, let into = UnsafeRawPointer(bitPattern: user),
               let from = UnsafeRawPointer(bitPattern: bytes) {
                Unmanaged<NSMutableData>.fromOpaque(into).takeUnretainedValue().append(from, length: count)
            }
            return 0
        }, Int(bitPattern: Unmanaged.passUnretained(data).toOpaque()))
        defer { RARSetCallback(handle, nil, 0) }
        try withExtendedLifetime(data) { try next(RAR_TEST) }
        return data as Data
    }

    private func next(_ operation: Int32) throws {
        var header = RARHeaderDataEx()
        guard RARReadHeaderEx(handle, &header) == ERAR_SUCCESS,
              RARProcessFile(handle, operation, nil, nil) == ERAR_SUCCESS else { throw ComicFile.OpenError.unreadable }
    }
}

/// One pass through a solid archive, as far as the furthest page asked for. Only from one queue.
private final class SolidPass {
    private var pass: RarPass?
    private let pages: Set<Int>
    private let folder: URL
    private var next = 0

    /// Nil when the archive isn't solid.
    init?(file: URL, pages: Set<Int>) throws {
        let pass = try RarPass(file: file)
        guard pass.isSolid else { return nil }
        self.pass = pass
        self.pages = pages
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("comic-pages-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    }

    deinit { close() }

    func data(at place: Int) throws -> Data {
        guard let pass else { throw CancellationError() }
        while next <= place {
            // Counted first: a damaged page can't be gone back to, but the rest can be tried.
            let at = next
            next += 1
            let unpacked = try pass.unpack()
            if pages.contains(at) { try unpacked.write(to: kept(at)) }
        }
        return try Data(contentsOf: kept(place))
    }

    private func kept(_ place: Int) -> URL { folder.appendingPathComponent(String(place)) }

    func close() {
        guard pass != nil else { return }
        pass = nil
        try? FileManager.default.removeItem(at: folder)
    }
}
