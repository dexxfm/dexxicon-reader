import MessageUI
import OSLog
import SharedKit
import UIKit

/// issue #874 — Settings › Feedback › Report a problem on iPhone and iPad. Kotlin writes the email
/// and the zip (`IosProblemReport.kt`); this reads the app's log for it and opens the email. Mail
/// set up: Apple's mail sheet, addressed, with the zip attached. No Mail account: the share sheet,
/// with the zip and a text that starts with the address and subject. Nothing is sent until the
/// user sends it.
enum ProblemReportSheet {
    static func install() {
        IosProblemReportKt.setProblemReporter(calls: ProblemReportCalls(
            log: { ProblemReportLog.read() },
            present: { zipPath, recipient, subject, body, done in
                Task { @MainActor in
                    show(zip: zipPath.isEmpty ? nil : URL(fileURLWithPath: zipPath),
                         recipient: recipient, subject: subject, body: body) { _ = done() }
                }
            }
        ))
    }

    @MainActor
    /// [shown] runs once the sheet is on screen, or straight away when there's nowhere to show it;
    /// it clears "Preparing the report…".
    private static func show(zip: URL?, recipient: String, subject: String, body: String, shown: @escaping () -> Void) {
        guard let top = topViewController() else { return shown() }
        if MFMailComposeViewController.canSendMail() {
            let mail = MFMailComposeViewController()
            mail.mailComposeDelegate = MailDone.shared
            mail.setToRecipients([recipient])
            mail.setSubject(subject)
            mail.setMessageBody(body, isHTML: false)
            if let zip, let data = try? Data(contentsOf: zip) {
                mail.addAttachmentData(data, mimeType: "application/zip", fileName: zip.lastPathComponent)
            }
            top.present(mail, animated: true, completion: shown)
        } else {
            let text = ReportText(text: "To: \(recipient)\nSubject: \(subject)\n\n\(body)", subject: subject)
            let items: [Any] = zip.map { [text, $0] } ?? [text]
            let share = UIActivityViewController(activityItems: items, applicationActivities: nil)
            if let popover = share.popoverPresentationController {
                popover.sourceView = top.view
                popover.sourceRect = CGRect(x: top.view.bounds.midX, y: top.view.bounds.midY, width: 0, height: 0)
                popover.permittedArrowDirections = []
            }
            top.present(share, animated: true, completion: shown)
        }
    }

    @MainActor
    private static func topViewController() -> UIViewController? {
        // A window scene, not CarPlay's.
        let scene = UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .first { $0.activationState == .foregroundActive }
        var top = (scene?.windows.first { $0.isKeyWindow } ?? scene?.windows.first)?.rootViewController
        while let presented = top?.presentedViewController { top = presented }
        return top
    }
}

/// Closes the mail sheet whatever the user did.
private final class MailDone: NSObject, MFMailComposeViewControllerDelegate {
    static let shared = MailDone()

    func mailComposeController(
        _ controller: MFMailComposeViewController,
        didFinishWith result: MFMailComposeResult,
        error: Error?
    ) {
        controller.dismiss(animated: true)
    }
}

/// The share sheet's text, with the subject for apps that take one (Mail, Outlook).
private final class ReportText: NSObject, UIActivityItemSource {
    private let text: String
    private let subject: String

    init(text: String, subject: String) {
        self.text = text
        self.subject = subject
    }

    func activityViewControllerPlaceholderItem(_ activityViewController: UIActivityViewController) -> Any { text }

    func activityViewController(
        _ activityViewController: UIActivityViewController,
        itemForActivityType activityType: UIActivity.ActivityType?
    ) -> Any? { text }

    func activityViewController(
        _ activityViewController: UIActivityViewController,
        subjectForActivityType activityType: UIActivity.ActivityType?
    ) -> String { subject }
}

/// This run's log, as Android's `logcat --pid`: every line this process wrote to the unified log
/// (the app's `NSLog` and Kotlin's `Logger`, and the system's lines for this app), oldest first,
/// the last `maxLines` of them.
enum ProblemReportLog {
    static let maxLines = 20_000

    static func read() -> String {
        do {
            let store = try OSLogStore(scope: .currentProcessIdentifier)
            let formatter = DateFormatter()
            formatter.locale = Locale(identifier: "en_US_POSIX")
            formatter.dateFormat = "yyyy-MM-dd HH:mm:ss.SSS"
            var lines: [String] = []
            var dropped = 0
            for case let entry as OSLogEntryLog in try store.getEntries() {
                let source = entry.subsystem.isEmpty ? entry.sender : "\(entry.subsystem):\(entry.category)"
                lines.append("\(formatter.string(from: entry.date)) \(level(entry.level)) [\(source)] \(entry.composedMessage)")
                if lines.count > maxLines * 2 {
                    dropped += lines.count - maxLines
                    lines.removeFirst(lines.count - maxLines)
                }
            }
            if lines.count > maxLines {
                dropped += lines.count - maxLines
                lines.removeFirst(lines.count - maxLines)
            }
            if dropped > 0 { lines.insert("(\(dropped) earlier lines left out)", at: 0) }
            return lines.joined(separator: "\n")
        } catch {
            return "The app's log couldn't be read: \(error)"
        }
    }

    private static func level(_ level: OSLogEntryLog.Level) -> String {
        switch level {
        case .debug: return "D"
        case .info: return "I"
        case .notice: return "N"
        case .error: return "E"
        case .fault: return "F"
        default: return "-"
        }
    }
}
