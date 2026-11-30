import SharedKit
import StoreKit
import UIKit

/// issue #408 — Apple's own rating popup. Asked for when a book is closed and the app says one is
/// due; the system decides whether it appears, and never more than a few times a year.
enum StoreReview {
    static func askIfDue() {
        MainViewControllerKt.takeReviewRequest { due in
            guard due.boolValue else { return }
            Task { @MainActor in
                // A window scene, not CarPlay's.
                let scene = UIApplication.shared.connectedScenes
                    .compactMap { $0 as? UIWindowScene }
                    .first { $0.activationState == .foregroundActive }
                if let scene { AppStore.requestReview(in: scene) }
            }
        }
    }
}
