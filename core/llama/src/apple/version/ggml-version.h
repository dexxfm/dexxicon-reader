// issue #811 — what ggml's CMake writes from ggml-version.h.in, for the iPhone's Swift package
// build (core/llama/Package.swift), which has no CMake. Keep in step with the pinned release.
#pragma once

#define GGML_VERSION "1.3.0"
#define GGML_COMMIT  "7b923e6"

#define GGML_VERSION_MAJOR (1)
#define GGML_VERSION_MINOR (3)
#define GGML_VERSION_PATCH (0)
