import Foundation
import SharedKit
import XRayLlamaCore

/// issue #811, part 3 — X-Ray's downloaded AI model on the iPhone: llama.cpp with Metal, through
/// the C API Android shares (core/llama, `xray_llama.h`). Kotlin decides everything else
/// (`LlamaXRayModel.kt`): when to load, the prompts, the grammar, what an error means. Every call
/// but `cancel()` comes from one background thread.
final class XRayLlamaCpp: NSObject, XRayLlama {
    static func install() {
        XRayLocalAi.shared.setLlama(llama: XRayLlamaCpp())
    }

    private static let started: Void = xray_llama_init(nil, nil)

    private let lock = NSLock()
    private var session: OpaquePointer?

    /// Metal on every iPhone that can run iOS 16; the model falls back to the processor if it won't load there.
    /// The simulator reads on the processor: its Metal gives llama.cpp NaNs (as llama.cpp's own iOS
    /// example notes, which turns the GPU off there too).
    var gpu: XRayLlamaGpu {
        #if targetEnvironment(simulator)
        return .none
        #else
        return .always
        #endif
    }

    func load(path: String, contextTokens: Int32, gpu: Bool) -> Bool {
        _ = Self.started
        unload()
        guard let made = xray_llama_load(path, contextTokens, gpu, Self.threads) else { return false }
        lock.withLock { session = made }
        return true
    }

    func generate(prompt: String, grammar: String?, maxTokens: Int32, temperature: Float) -> String? {
        guard let s = lock.withLock({ session }) else { return nil }
        var length = 0
        let text: UnsafeMutablePointer<CChar>? = prompt.withCString { p in
            if let grammar {
                return grammar.withCString { g in
                    xray_llama_generate(s, p, strlen(p), g, maxTokens, temperature, &length)
                }
            }
            return xray_llama_generate(s, p, strlen(p), nil, maxTokens, temperature, &length)
        }
        guard let text else { return nil }
        defer { xray_llama_free_text(text) }
        return text.withMemoryRebound(to: UInt8.self, capacity: length) {
            String(decoding: UnsafeBufferPointer(start: $0, count: length), as: UTF8.self)
        }
    }

    func lastError() -> Int32 {
        Int32(xray_llama_last_error(lock.withLock { session }))
    }

    func cancel() {
        lock.withLock { xray_llama_cancel(session) }
    }

    func unload() {
        let old = lock.withLock { () -> OpaquePointer? in
            defer { session = nil }
            return session
        }
        if let old { xray_llama_free(old) }
    }

    /// The performance cores (two to four on an iPhone): the efficiency cores only slow llama.cpp down.
    private static let threads: Int32 = {
        var cores: Int32 = 0
        var size = MemoryLayout<Int32>.size
        if sysctlbyname("hw.perflevel0.physicalcpu", &cores, &size, nil, 0) != 0 || cores <= 0 { cores = 2 }
        return min(max(cores, 2), 4)
    }()
}
