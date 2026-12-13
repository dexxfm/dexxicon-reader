import XCTest

/// issue #740: the measurements of tools/perf/iphone_check.py, which knows them by these names.
/// XCTest runs each block once more than asked, and leaves the first time out.
class PerfTestCase: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    /// Measures `block` alone, `runs` times. What has to happen before it is `setup`.
    func measure(_ metrics: [XCTMetric], runs: Int, setup: () throws -> Void, _ block: () throws -> Void) {
        let options = XCTMeasureOptions()
        options.iterationCount = runs
        options.invocationOptions = [.manuallyStart, .manuallyStop]
        measure(metrics: metrics, options: options) {
            do { try setup() } catch { XCTFail("\(error)") }
            startMeasuring()
            do { try block() } catch { XCTFail("\(error)") }
            stopMeasuring()
        }
    }
}

/// From starting the app to its first frame, signed in.
final class StartTests: PerfTestCase {
    func testColdStart() throws {
        try PerfApp.start()
        measure([XCTApplicationLaunchMetric()], runs: 10, setup: {
            PerfApp.pause(2)
            PerfApp.app.terminate()
            PerfApp.pause(1)
        }, { PerfApp.app.launch() })
    }
}

/// How long a book takes from the tap on Read to its first page (an audiobook: until it plays), the
/// first one after the app starts. The app marks it itself, as a signpost (OpenBookSignposts.swift).
final class OpenBookTests: PerfTestCase {
    func testEPUBOffline() { open("EPUB", offline: true) }
    func testEPUBOnline() { open("EPUB", offline: false) }
    func testPDFOffline() { open("PDF", offline: true) }
    func testPDFOnline() { open("PDF", offline: false) }
    func testComicOffline() { open("Comic", offline: true) }
    func testComicOnline() { open("Comic", offline: false) }
    func testAudiobookOffline() { open("Audiobook", offline: true) }
    func testAudiobookOnline() { open("Audiobook", offline: false) }

    private func open(_ kind: String, offline: Bool) {
        let opening = XCTOSSignpostMetric(subsystem: "com.dexxfm.dexxicon-reader", category: "OpenBook", name: "OpenBook")
        measure([opening], runs: 6, setup: {
            if !offline { try PerfApp.forgetFetchedBooks() }
            try PerfApp.start()
            try PerfApp.openBookPage("Perf \(kind) \(offline ? "offline" : "online")")
            if offline { try PerfApp.keepOffline() }
        }, { try PerfApp.read() })
    }
}

/// The processor time that turning pages and scrolling take, and the most memory used meanwhile. The
/// books are read from a download, so the connection plays no part. A simulator doesn't measure
/// smoothness itself.
final class ReadingTests: PerfTestCase {
    func testEPUB() { read("EPUB") }
    func testPDF() { read("PDF") }
    func testComic() { read("Comic") }

    func testLibrary() {
        measureWork(setup: {
            try PerfApp.start()
            try PerfApp.openLibrary()
        }, { PerfApp.scrollLibrary() })
    }

    private func read(_ kind: String) {
        measureWork(setup: {
            try PerfApp.start()
            try PerfApp.openBookPage("Perf \(kind) offline")
            try PerfApp.keepOffline()
            try PerfApp.read()
            try PerfApp.hideControls()
        }, { PerfApp.turnPages(6) })
    }

    private func measureWork(setup: () throws -> Void, _ block: () throws -> Void) {
        measure([XCTCPUMetric(application: PerfApp.app), XCTMemoryMetric(application: PerfApp.app)], runs: 4, setup: setup, block)
    }
}
