import Foundation
import SharedKit
#if canImport(FoundationModels)
import FoundationModels
#endif

/// issue #811, part 2 — X-Ray with Apple's own AI (Foundation Models, iOS 26 with Apple
/// Intelligence). Kotlin writes the prompts and reads the answers (`AppleXRayModel.kt`); this only
/// runs the model. Reading a piece of the book uses guided generation, so the answer always has the
/// right shape, and hands it back as JSON. Books aren't always gentle, so the model's guardrails are
/// the ones Apple gives for working on text the user supplies. FoundationModels is weak-linked
/// (project.yml): the app still runs on iOS 16, where nothing is handed over.
enum XRayAppleAI {
    static func install() {
        #if canImport(FoundationModels)
        guard #available(iOS 26.0, *) else { return }
        AppleXRayModelKt.setXRayAppleModel(apple: XRayAppleCalls(
            availability: { KotlinInt(value: XRayAppleAI.code(SystemLanguageModel.default.availability)) },
            contextTokens: 4096,
            generate: { id, task, instructions, prompt, maxTokens, done in
                Task { @MainActor in
                    XRayAppleRunner.shared.start(
                        id: id.int32Value,
                        read: task.int32Value == 0,
                        instructions: instructions,
                        prompt: prompt,
                        maxTokens: maxTokens.intValue
                    ) { text, error in
                        _ = done(text, KotlinInt(value: error))
                    }
                }
            },
            cancel: { id in
                Task { @MainActor in XRayAppleRunner.shared.cancel(id: id.int32Value) }
            }
        ))
        #endif
    }

    #if canImport(FoundationModels)
    /// issue #848 — Apple Intelligence's availability as `AppleAiStatus`'s codes in Kotlin. Only
    /// `deviceNotEligible` means this iPhone can't have it; every other reason, X-Ray waits.
    @available(iOS 26.0, *)
    static func code(_ availability: SystemLanguageModel.Availability) -> Int32 {
        switch availability {
        case .available:
            return 0
        case .unavailable(let reason):
            switch reason {
            case .deviceNotEligible: return 1
            case .appleIntelligenceNotEnabled: return 2
            case .modelNotReady: return 3
            @unknown default: return 4
            }
        @unknown default:
            return 4
        }
    }
    #endif
}

#if canImport(FoundationModels)
/// The names in a piece of the book, as the model gives them.
@available(iOS 26.0, *)
@Generable
struct XRayAppleRead {
    @Guide(description: "The people, places and terms named in the passage", .maximumCount(16))
    var names: [XRayAppleName]
}

@available(iOS 26.0, *)
@Generable
struct XRayAppleName {
    @Guide(description: "The name exactly as the passage writes it")
    var name: String
    @Guide(description: "What it is", .anyOf(["person", "place", "term"]))
    var kind: String
    @Guide(description: "One short sentence on what this passage shows about it, or empty")
    var note: String
}

/// The calls running now, so a closing book can stop them.
@available(iOS 26.0, *)
@MainActor
final class XRayAppleRunner {
    static let shared = XRayAppleRunner()

    private var running: [Int32: Task<Void, Never>] = [:]

    func start(
        id: Int32,
        read: Bool,
        instructions: String,
        prompt: String,
        maxTokens: Int,
        done: @escaping (String?, Int32) -> Void
    ) {
        running[id] = Task { @MainActor in
            defer { self.running[id] = nil }
            do {
                let model = SystemLanguageModel(guardrails: .permissiveContentTransformations)
                let session = LanguageModelSession(model: model, instructions: instructions)
                let options = GenerationOptions(temperature: read ? 0.1 : 0.3, maximumResponseTokens: maxTokens)
                let text: String
                if read {
                    let answer = try await session.respond(to: prompt, generating: XRayAppleRead.self, options: options)
                    text = Self.json(answer.content)
                } else {
                    text = try await session.respond(to: prompt, options: options).content
                }
                if Task.isCancelled { return }
                done(text, 0)
            } catch is CancellationError {
                return
            } catch let error as LanguageModelSession.GenerationError {
                if Task.isCancelled { return }
                NSLog("[XRay] Apple's model: \(error)")
                done(nil, Self.code(error))
            } catch {
                if Task.isCancelled { return }
                NSLog("[XRay] Apple's model failed: \(error)")
                done(nil, 5)
            }
        }
    }

    func cancel(id: Int32) {
        running.removeValue(forKey: id)?.cancel()
    }

    /// The codes of `XRayAppleError` in Kotlin.
    private static func code(_ error: LanguageModelSession.GenerationError) -> Int32 {
        switch error {
        case .rateLimited, .concurrentRequests: return 1
        case .exceededContextWindowSize: return 2
        case .assetsUnavailable: return 3
        case .guardrailViolation, .refusal: return 4
        default: return 5
        }
    }

    private static func json(_ read: XRayAppleRead) -> String {
        let names = read.names.map { ["name": $0.name, "kind": $0.kind, "note": $0.note] }
        guard let data = try? JSONSerialization.data(withJSONObject: ["names": names]),
              let text = String(data: data, encoding: .utf8) else { return "{\"names\":[]}" }
        return text
    }
}
#endif
