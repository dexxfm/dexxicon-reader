# issue #811, part 3 — llama.cpp for X-Ray on Android, from its pinned source (v1.2.0, build
# b13368, commit 7b923e60), checked against its SHA-256, plus the JNI wrapper the app calls.
#
# Choices, as llama.cpp's own Android example (examples/llama.android) makes them unless noted:
# - The CPU code is built in every variant (Armv8.0 to Armv9 with dot product, i8mm, SVE…), each a
#   library of its own; the one this phone's processor supports is loaded at run time.
# - KleidiAI is off: it's fetched from another site at build time.
# - OpenMP is off: ggml's own thread pool, no extra runtime library to ship.
# - The GPU (OpenCL, for Adreno) isn't built yet: it needs Khronos's OpenCL headers and loader.
#   When it is, it's one more library loaded the same way, and the app's speed test picks it.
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
set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_OPENCL OFF CACHE BOOL "" FORCE)
set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
FetchContent_MakeAvailable(llama_cpp)

add_library(dexxicon_llama SHARED dexxicon_llama.cpp xray_llama.cpp)
target_include_directories(dexxicon_llama PRIVATE include)
target_link_libraries(dexxicon_llama PRIVATE llama ggml android log)
# 16 KB pages (Android 15+): NDK r28 and later align every library for them by default.
