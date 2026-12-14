import SwiftUI
import Translation
import UIKit
import SharedKit

/// issue #619 — Apple's on-device translation for the look-up sheet (iOS 18 and later). Apple only
/// gives an app a translation session through a SwiftUI view, so each translation puts an empty one
/// on the screen for as long as it runs. The phone asks before downloading a language, and its
/// Settings list and remove them.
enum AppleTranslation {
    /// Hands `:shared` the calls behind its `Translator`. Nothing below iOS 18: Apple's own
    /// Translate stays in the selection menu there.
    static func install() {
        guard #available(iOS 18.0, *) else { return }
        AppleTranslatorKt.setAppleTranslation(apple: AppleTranslationCalls(
            languages: { done in
                Task { @MainActor in
                    let languages = await LanguageAvailability().supportedLanguages
                    _ = done(languages.map(\.minimalIdentifier))
                }
            },
            check: { from, to, done in
                Task { @MainActor in
                    let availability = LanguageAvailability()
                    switch await availability.status(
                        from: Locale.Language(identifier: from), to: Locale.Language(identifier: to)
                    ) {
                    case .installed: _ = done(true, [])
                    case .supported: _ = done(true, await missing(from, to, availability))
                    default: _ = done(false, [])
                    }
                }
            },
            translate: { text, from, to, done in
                Task { @MainActor in
                    TranslationRequest(text: text, from: from, to: to) { _ = done($0) }.start()
                }
            }
        ))
    }

    /// Which of the two the phone still has to download. Apple only answers for pairs: a language
    /// that already goes with English is there.
    @available(iOS 18.0, *)
    @MainActor
    private static func missing(_ from: String, _ to: String, _ availability: LanguageAvailability) async -> [String] {
        var missing: [String] = []
        for language in [from, to] where language != "en" {
            let status = await availability.status(
                from: Locale.Language(identifier: language), to: Locale.Language(identifier: "en")
            )
            if status != .installed { missing.append(language) }
        }
        return missing.isEmpty ? [from, to] : missing
    }
}

/// One translation, and the view it needs.
@available(iOS 18.0, *)
@MainActor
private final class TranslationRequest {
    private let text: String
    private let configuration: TranslationSession.Configuration
    private let done: (String?) -> Void
    private var host: UIViewController?

    init(text: String, from: String, to: String, done: @escaping (String?) -> Void) {
        self.text = text
        configuration = TranslationSession.Configuration(
            source: Locale.Language(identifier: from), target: Locale.Language(identifier: to)
        )
        self.done = done
    }

    func start() {
        guard let top = Self.topViewController() else {
            done(nil)
            return
        }
        let host = UIHostingController(rootView: Runner(text: text, configuration: configuration) { result in
            self.finish(result)
        })
        host.view.frame = CGRect(x: 0, y: 0, width: 1, height: 1)
        host.view.backgroundColor = .clear
        host.view.isUserInteractionEnabled = false
        host.view.accessibilityElementsHidden = true
        self.host = host
        top.addChild(host)
        top.view.addSubview(host.view)
        host.didMove(toParent: top)
    }

    private func finish(_ result: String?) {
        guard let host else { return }
        self.host = nil
        host.willMove(toParent: nil)
        host.view.removeFromSuperview()
        host.removeFromParent()
        done(result)
    }

    private static func topViewController() -> UIViewController? {
        let window = UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .flatMap(\.windows)
            .first(where: \.isKeyWindow)
        var top = window?.rootViewController
        while let presented = top?.presentedViewController, !presented.isBeingDismissed { top = presented }
        return top
    }

    private struct Runner: View {
        let text: String
        let configuration: TranslationSession.Configuration
        let finish: @MainActor (String?) -> Void

        var body: some View {
            Color.clear.translationTask(configuration) { session in
                do {
                    // Asks to download what isn't on the phone yet.
                    try await session.prepareTranslation()
                    let result = try await session.translate(text).targetText
                    await finish(result)
                } catch {
                    NSLog("[LookUp] Apple's translation failed: \(error)")
                    await finish(nil)
                }
            }
        }
    }
}
