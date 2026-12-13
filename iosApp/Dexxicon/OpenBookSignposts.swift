import Foundation
import os
import SharedKit

/// issue #707: how long a book takes to open, as signposts: "OpenBook" from the tap to the first
/// page, and its steps (see `OpenBookTrace` in :core:common). Instruments and XCTest read them by
/// name. Launched with `-DexxiconOpenTimes YES`, the app also logs each one's length.
final class OpenBookSignposts: @unchecked Sendable {
    static let shared = OpenBookSignposts()

    private let signposter = OSSignposter(subsystem: "com.dexxfm.dexxicon-reader", category: "OpenBook")
    private let lock = NSLock()
    private var open: [String: (state: OSSignpostIntervalState, since: ContinuousClock.Instant)] = [:]
    private let logsTimes = UserDefaults.standard.bool(forKey: "DexxiconOpenTimes")

    func install() {
        OpenBookTraceBridgeKt.setOpenBookTraceSink { name, cookie, begins in
            self.mark(name, cookie: cookie.intValue, begins: begins.boolValue)
        }
    }

    private func mark(_ name: String, cookie: Int, begins: Bool) {
        let key = "\(name)#\(cookie)"
        lock.lock()
        defer { lock.unlock() }
        if begins {
            open[key] = (signposter.beginInterval(Self.label(name)), .now)
        } else if let interval = open.removeValue(forKey: key) {
            signposter.endInterval(Self.label(name), interval.state)
            if logsTimes {
                NSLog("DEXXICON_OPEN %@ %d ms", name, Int(interval.since.duration(to: .now) / .milliseconds(1)))
            }
        }
    }

    /// A signpost's name has to be a literal.
    private static func label(_ name: String) -> StaticString {
        switch name {
        case "OpenBook": "OpenBook"
        case "OpenBook.detail": "OpenBook.detail"
        case "OpenBook.file": "OpenBook.file"
        case "OpenBook.position": "OpenBook.position"
        case "OpenBook.page": "OpenBook.page"
        default: "OpenBook.other"
        }
    }
}
