import XCTest

/// issue #740: drives the installed app against the stand-in server (tools/perf/book_server.py), as
/// PerfApp.kt does on Android. The account is invented: that server signs anyone in.
struct PerfApp {
    static let app = XCUIApplication(bundleIdentifier: "net.dexxicon.reader")

    private static var library: XCUIElement { one("Library") }
    private static var books: XCUIElement { app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'View: Books'")).firstMatch }
    private static let readOrPlay = NSPredicate(format: "label MATCHES 'Read|Play|Continue.*|Resume.*'")

    /// Only ever this computer's own address: no real server is measured, or signed in to.
    private static func serverURL() throws -> String {
        let url = ProcessInfo.processInfo.environment["PERF_URL"] ?? "http://127.0.0.1:8711"
        guard url.range(of: #"^http://127\.0\.0\.1:\d+$"#, options: .regularExpression) != nil else {
            throw Problem("Not the stand-in server: \(url)")
        }
        return url
    }

    /// Starts the app again, past the first-run screens and with the stand-in server added.
    static func start() throws {
        app.terminate()
        app.launch()
        let begin = one("Get started")
        for _ in 0..<40 where !library.exists && !begin.exists { pause(0.25) }
        if begin.exists { try signIn() }
        try need(library)
    }

    private static func signIn() throws {
        let url = try serverURL()
        try tap("Get started")
        try tap("BookOrbit or Grimmory", contains: true)
        for (label, text) in [("Server URL", url), ("Username", "perf"), ("Password", "perf")] {
            let field = app.textViews.matching(NSPredicate(format: "label BEGINSWITH %@", label)).firstMatch
            try need(field)
            field.tap()
            field.typeText(text)
        }
        app.typeText("\n")  // The keyboard covers the buttons.
        pause(1)
        try tap("Test connection")
        try need(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] 'connected'")).firstMatch)
        app.swipeUp()
        let finish = ["Add and continue", "Next", "No thanks", "Start"]
        for _ in 0..<20 {
            if library.waitForExistence(timeout: 1.5) && !one("Next").exists { return }
            if let name = finish.first(where: { one($0).exists && one($0).isHittable }) { one(name).tap() }
        }
        throw Problem("The first-run screens didn't end:\n\(app.debugDescription)")
    }

    /// Drops the books the app fetched to read from the server, as if none had been opened before.
    static func forgetFetchedBooks() throws {
        guard let data = ProcessInfo.processInfo.environment["PERF_DATA"] else { throw Problem("PERF_DATA isn't set") }
        app.terminate()
        for folder in ["book-cache", "comic-files"] {
            try? FileManager.default.removeItem(atPath: "\(data)/tmp/\(folder)")
        }
    }

    /// Opens `title`'s page from the Library.
    static func openBookPage(_ title: String) throws {
        for _ in 0..<6 {
            if library.exists { library.tap() }
            let book = app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", title + ",")).firstMatch
            if books.waitForExistence(timeout: 3), book.waitForExistence(timeout: 5) {
                pause(1)  // The grid redraws as covers arrive, and a tap during that can miss.
                book.tap()
            }
            if app.descendants(matching: .any).matching(readOrPlay).firstMatch.waitForExistence(timeout: 5) { return }
        }
        throw Problem("The page of \(title) didn't open:\n\(app.debugDescription)")
    }

    /// Makes sure the book whose page is open is kept on the device.
    static func keepOffline() throws {
        let keep = one("Make available offline")
        guard keep.waitForExistence(timeout: 2) else { return }
        keep.tap()
        let kept = app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH 'Downloaded'")).firstMatch
        guard kept.waitForExistence(timeout: 120) else { throw Problem("The download didn't finish") }
    }

    /// Reads (or plays) the book whose page is open, and waits until it is up.
    static func read() throws {
        app.descendants(matching: .any).matching(readOrPlay).firstMatch.tap()
        let open = app.descendants(matching: .any).matching(NSPredicate(format: "label MATCHES 'Page slider|Pause'")).firstMatch
        guard open.waitForExistence(timeout: 60) else { throw Problem("The book didn't open:\n\(app.debugDescription)") }
        pause(3)  // The controls show a little before the first page does.
    }

    /// Hides the open book's controls, as they are while someone reads.
    static func hideControls() throws {
        for _ in 0..<4 where one("Page slider").exists {
            point(0.5, 0.5).tap()  // One made while the page is still being drawn can go unheard.
            for _ in 0..<12 where one("Page slider").exists { pause(0.25) }
        }
        if one("Page slider").exists { throw Problem("The reader's controls didn't hide:\n\(app.debugDescription)") }
        pause(1)
    }

    /// Swipes `pages` pages on, then back to where it was, so every run reads the same pages.
    static func turnPages(_ pages: Int) {
        for (from, to) in [(0.8, 0.2), (0.2, 0.8)] {
            for _ in 0..<pages {
                point(from, 0.5).press(forDuration: 0.01, thenDragTo: point(to, 0.5), withVelocity: .fast, thenHoldForDuration: 0)
                pause(0.5)
            }
        }
    }

    static func openLibrary() throws {
        try need(library)
        library.tap()
        try need(books)
        pause(2)  // The covers on the first screen.
    }

    /// Scrolls the Library down and back up, as a thumb would.
    static func scrollLibrary() {
        for (from, to) in [(0.75, 0.25), (0.25, 0.75)] {
            for _ in 0..<5 {
                point(0.5, from).press(forDuration: 0.01, thenDragTo: point(0.5, to), withVelocity: .fast, thenHoldForDuration: 0)
                pause(0.5)
            }
        }
    }

    // MARK: - Finding things

    private static func one(_ label: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", label)).firstMatch
    }

    private static func point(_ x: Double, _ y: Double) -> XCUICoordinate {
        app.coordinate(withNormalizedOffset: CGVector(dx: x, dy: y))
    }

    private static func need(_ element: XCUIElement) throws {
        guard element.waitForExistence(timeout: 10) else { throw Problem("Not on screen: \(element)\n\(app.debugDescription)") }
    }

    private static func tap(_ label: String, contains: Bool = false) throws {
        let element = contains
            ? app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", label)).firstMatch : one(label)
        try need(element)
        element.tap()
    }

    static func pause(_ seconds: Double) { Thread.sleep(forTimeInterval: seconds) }

    struct Problem: Error, CustomStringConvertible {
        let description: String
        init(_ description: String) { self.description = description }
    }
}
