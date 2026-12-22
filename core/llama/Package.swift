// swift-tools-version:5.9
//
// issue #811, part 3 — llama.cpp for X-Ray on the iPhone, built from the same pinned source as
// Android's (v1.2.0, build b13368), with the small C API both phones share
// (src/main/cpp/include/xray_llama.h). The source isn't committed: tools/llama/fetch_llama_cpp.sh
// downloads the pinned release, checks its SHA-256 and unpacks it into llama.cpp/ here (the iPhone
// build scripts run it first).
//
// Why from source: the release's own xcframework has no simulator slice, so the simulator and the
// PR check's simulator build couldn't link it.
//
// The CPU (with Accelerate) and Metal are built in. Metal's kernels go in as their source and the
// phone's GPU compiles them the first time the model loads (ggml-metal's way when there's no
// prebuilt default.metallib); llama.cpp flattens their includes itself.
import PackageDescription

let root = "llama.cpp"
let ggml = "\(root)/ggml/src"
// issue #870 — whisper.cpp for Read Along (AI), built on the same ggml (tools/llama/fetch_whisper_cpp.sh).
let whisper = "whisper.cpp"

let package = Package(
    name: "XRayLlamaCore",
    platforms: [.iOS(.v16), .macOS(.v13)],
    products: [
        .library(name: "XRayLlamaCore", targets: ["XRayLlamaCore"]),
    ],
    targets: [
        .target(
            name: "XRayLlamaCore",
            path: ".",
            sources: [
                "src/main/cpp/xray_llama.cpp",
                "src/main/cpp/dx_whisper.cpp",
                "\(whisper)/src/whisper.cpp",
                "\(whisper)/src/aneforge/whisper-aneforge.cpp",
                // llama
                "\(root)/src",
                // ggml's base and backend registry
                "\(ggml)/ggml.c",
                "\(ggml)/ggml.cpp",
                "\(ggml)/ggml-alloc.c",
                "\(ggml)/ggml-backend.cpp",
                "\(ggml)/ggml-backend-meta.cpp",
                "\(ggml)/ggml-opt.cpp",
                "\(ggml)/ggml-threading.cpp",
                "\(ggml)/ggml-quants.c",
                "\(ggml)/gguf.cpp",
                "\(ggml)/ggml-backend-reg.cpp",
                "\(ggml)/ggml-backend-dl.cpp",
                // the CPU
                "\(ggml)/ggml-cpu/ggml-cpu.c",
                "\(ggml)/ggml-cpu/ggml-cpu.cpp",
                "\(ggml)/ggml-cpu/repack.cpp",
                "\(ggml)/ggml-cpu/hbm.cpp",
                "\(ggml)/ggml-cpu/quants.c",
                "\(ggml)/ggml-cpu/traits.cpp",
                "\(ggml)/ggml-cpu/amx/amx.cpp",
                "\(ggml)/ggml-cpu/amx/mmq.cpp",
                "\(ggml)/ggml-cpu/tiled/tiled.cpp",
                "\(ggml)/ggml-cpu/tiled/tiled-kernel.cpp",
                "\(ggml)/ggml-cpu/binary-ops.cpp",
                "\(ggml)/ggml-cpu/unary-ops.cpp",
                "\(ggml)/ggml-cpu/vec.cpp",
                "\(ggml)/ggml-cpu/ops.cpp",
                "\(ggml)/ggml-cpu/arch/arm/quants.c",
                "\(ggml)/ggml-cpu/arch/arm/repack.cpp",
                // Metal
                "\(ggml)/ggml-metal/ggml-metal.cpp",
                "\(ggml)/ggml-metal/ggml-metal-device.m",
                "\(ggml)/ggml-metal/ggml-metal-device.cpp",
                "\(ggml)/ggml-metal/ggml-metal-common.cpp",
                "\(ggml)/ggml-metal/ggml-metal-context.m",
                "\(ggml)/ggml-metal/ggml-metal-fusion.cpp",
                "\(ggml)/ggml-metal/ggml-metal-ops.cpp",
                "\(ggml)/ggml-metal/ggml-metal-tuning.cpp",
            ],
            resources: [
                // Laid out as ggml-metal looks for them: kernels/<name>.metal, the headers they
                // include one folder up.
                .copy("\(ggml)/ggml-metal/kernels"),
                .copy("\(ggml)/ggml-metal/ggml-metal-impl.h"),
                .copy("\(ggml)/ggml-common.h"),
            ],
            publicHeadersPath: "src/main/cpp/include",
            cSettings: [
                .headerSearchPath("\(root)/include"),
                .headerSearchPath("\(root)/ggml/include"),
                .headerSearchPath(ggml),
                .headerSearchPath("\(ggml)/ggml-cpu"),
                .headerSearchPath("\(root)/src"),
                .headerSearchPath("src/apple/version"),
                .define("GGML_USE_CPU"),
                .define("GGML_USE_METAL"),
                .define("GGML_USE_ACCELERATE"),
                .define("ACCELERATE_NEW_LAPACK"),
                .define("ACCELERATE_LAPACK_ILP64"),
                .define("GGML_METAL_NDEBUG"),
                .define("NDEBUG", .when(configuration: .release)),
                // ggml-metal's Objective-C retains and releases by hand; Swift packages turn ARC on.
                .unsafeFlags(["-fno-objc-arc"]),
                // Optimized in Debug builds too: at -O0 one reading took minutes (it's someone else's code,
                // seldom stepped through).
                .unsafeFlags(["-O3"], .when(configuration: .debug)),
            ],
            cxxSettings: [
                .headerSearchPath("\(whisper)/include"),
                .headerSearchPath("\(whisper)/src"),
                .define("WHISPER_VERSION", to: "\"1.9.6\""),
                .headerSearchPath("\(root)/include"),
                .headerSearchPath("\(root)/ggml/include"),
                .headerSearchPath(ggml),
                .headerSearchPath("\(ggml)/ggml-cpu"),
                .headerSearchPath("\(root)/src"),
                .headerSearchPath("src/apple/version"),
                .define("GGML_USE_CPU"),
                .define("GGML_USE_METAL"),
                .define("GGML_USE_ACCELERATE"),
                .define("ACCELERATE_NEW_LAPACK"),
                .define("ACCELERATE_LAPACK_ILP64"),
                .define("GGML_METAL_NDEBUG"),
                .define("NDEBUG", .when(configuration: .release)),
                .unsafeFlags(["-O3"], .when(configuration: .debug)),
            ],
            linkerSettings: [
                .linkedFramework("Accelerate"),
                .linkedFramework("Foundation"),
                .linkedFramework("Metal"),
                .linkedFramework("MetalKit"),
            ]
        ),
    ],
    cLanguageStandard: .gnu11,
    cxxLanguageStandard: .cxx17
)
