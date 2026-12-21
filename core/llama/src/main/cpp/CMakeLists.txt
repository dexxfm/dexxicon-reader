# issue #811, part 3 — llama.cpp for X-Ray on Android, from its pinned source (v1.2.0, build
# b13368, commit 7b923e60), checked against its SHA-256, plus the JNI wrapper the app calls.
#
# Choices, as llama.cpp's own Android example (examples/llama.android) makes them unless noted:
# - The CPU code is built in every variant (Armv8.0 to Armv9 with dot product, i8mm, SVE…), each a
#   library of its own; the one this phone's processor supports is loaded at run time.
# - KleidiAI (Arm's matrix kernels, arm64 only) is on, pinned below by SHA-256 (llama.cpp's own
#   CMake pins the same release by MD5; the first declaration wins).
# - OpenMP is off: ggml's own thread pool, no extra runtime library to ship.
# - The GPU: OpenCL with the Adreno kernels (arm64 only), as llama.cpp's OpenCL docs build it for
#   Android. It links against Khronos's ICD loader built from source, but that loader isn't
#   shipped (app/build.gradle.kts excludes libOpenCL.so): at run time the phone's own
#   libOpenCL.so is used (uses-native-library in the manifest, optional). Where there's none, or
#   the GPU isn't one ggml-opencl supports, its library doesn't load and the processor reads.
#   The app's one-time speed test decides between them where both work.
#   Qualcomm's prebuilt Adreno kernel library isn't fetched (it's for Windows on Arm anyway).
#
# issue #870 — and whisper.cpp v1.9.6 (commit 96ec4d98), Read Along (AI)'s listening model, pinned
# by SHA-256 the same way. It's added after llama.cpp, so it finds the ggml target already there
# and builds on that ggml (llama.cpp v1.2.0's, which is newer than its own) instead of its own copy:
# one libggml for X-Ray and Read Along (AI). Change both pins together, checking whisper still builds.
cmake_minimum_required(VERSION 3.22)
project(dexxicon_llama LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

include(FetchContent)
FetchContent_Declare(
    llama_cpp
    URL https://github.com/ggml-org/llama.cpp/archive/refs/tags/v1.2.0.tar.gz
    URL_HASH SHA256=37b7738ab4410424bc0534720c39b9cfd0157f2ee99f971b2428f512c386f895
    DOWNLOAD_EXTRACT_TIMESTAMP TRUE
)

set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_OPENCL_USE_ADRENO_BIN_KERNELS OFF CACHE BOOL "" FORCE)
set(GGML_OPENCL_ADRENO_BIN_KERNELS_FETCH OFF CACHE BOOL "" FORCE)
if (ANDROID_ABI STREQUAL "arm64-v8a")
    set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)
    set(GGML_OPENCL ON CACHE BOOL "" FORCE)
    set(GGML_OPENCL_USE_ADRENO_KERNELS ON CACHE BOOL "" FORCE)

    FetchContent_Declare(
        kleidiai
        URL https://github.com/ARM-software/kleidiai/releases/download/v1.32.0/kleidiai-v1.32.0-src.tar.gz
        URL_HASH SHA256=a48d373e7c5d721a0aecbf5ddaf0bdf245bc8064e6b84086f13db0e102b553a6
        DOWNLOAD_EXTRACT_TIMESTAMP TRUE
    )
    FetchContent_Declare(
        opencl_headers
        URL https://github.com/KhronosGroup/OpenCL-Headers/archive/refs/tags/v2026.05.29.tar.gz
        URL_HASH SHA256=d9e6c48357de5002da11ce45de600e0c3ffe6ab4f628a3b9fe2b38603161658a
        DOWNLOAD_EXTRACT_TIMESTAMP TRUE
    )
    FetchContent_Declare(
        opencl_icd_loader
        URL https://github.com/KhronosGroup/OpenCL-ICD-Loader/archive/refs/tags/v2026.05.29.tar.gz
        URL_HASH SHA256=48fd0c5181db7cd046f4f731d5955694892e10998d49d09ee0d997e7e04fd939
        DOWNLOAD_EXTRACT_TIMESTAMP TRUE
    )
    set(OPENCL_SDK_BUILD_SAMPLES OFF CACHE BOOL "" FORCE)
    set(OPENCL_ICD_LOADER_BUILD_TESTING OFF CACHE BOOL "" FORCE)
    set(ENABLE_OPENCL_LAYERINFO OFF CACHE BOOL "" FORCE)
    FetchContent_MakeAvailable(opencl_headers)
    set(OPENCL_ICD_LOADER_HEADERS_DIR "${opencl_headers_SOURCE_DIR}" CACHE PATH "" FORCE)
    FetchContent_MakeAvailable(opencl_icd_loader)
    # ggml-opencl's find_package(OpenCL): the headers above, and the loader's target to link to.
    set(OpenCL_INCLUDE_DIR "${opencl_headers_SOURCE_DIR}" CACHE PATH "" FORCE)
    set(OpenCL_LIBRARY OpenCL CACHE STRING "" FORCE)
else ()
    set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)
    set(GGML_OPENCL OFF CACHE BOOL "" FORCE)
endif ()
set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
FetchContent_MakeAvailable(llama_cpp)

FetchContent_Declare(
    whisper_cpp
    URL https://github.com/ggml-org/whisper.cpp/archive/refs/tags/v1.9.6.tar.gz
    URL_HASH SHA256=7ab15dc88022d2425ad94dcffd8abbf1b6d7018089b4e48d6b40780738e0b445
    DOWNLOAD_EXTRACT_TIMESTAMP TRUE
)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(WHISPER_USE_SYSTEM_GGML OFF CACHE BOOL "" FORCE)
# Static, inside libdexxicon_llama.so: nothing else is shipped for it (its other library, parakeet,
# isn't used and isn't packaged).
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
FetchContent_MakeAvailable(whisper_cpp)
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)

add_library(dexxicon_llama SHARED dexxicon_llama.cpp xray_llama.cpp dexxicon_whisper.cpp dx_whisper.cpp)
target_include_directories(dexxicon_llama PRIVATE include)
target_link_libraries(dexxicon_llama PRIVATE llama whisper ggml android log)
# 16 KB pages (Android 15+): NDK r28 and later align every library for them by default.
