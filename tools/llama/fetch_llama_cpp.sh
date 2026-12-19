#!/bin/bash
# issue #811, part 3 — puts llama.cpp's pinned source in core/llama/llama.cpp for the iPhone's
# Swift package build (core/llama/Package.swift). The same release and checksum as Android's
# CMake (core/llama/src/main/cpp/CMakeLists.txt): change both together.
#
#   tools/llama/fetch_llama_cpp.sh
#
# Does nothing when that release is already there.
set -euo pipefail

TAG="v1.2.0"   # build b13368, commit 7b923e60af99239b876f33c192b736623ab573cf
SHA256="37b7738ab4410424bc0534720c39b9cfd0157f2ee99f971b2428f512c386f895"
URL="https://github.com/ggml-org/llama.cpp/archive/refs/tags/$TAG.tar.gz"

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
DEST="$ROOT/core/llama/llama.cpp"
STAMP="$DEST/.dexxicon-$SHA256"
[ -f "$STAMP" ] && exit 0

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
curl -fsSL --retry 3 -o "$TMP/llama.tar.gz" "$URL"
GOT="$(shasum -a 256 "$TMP/llama.tar.gz" | cut -d' ' -f1)"
if [ "$GOT" != "$SHA256" ]; then
  echo "llama.cpp $TAG doesn't match its checksum (got $GOT)" >&2
  exit 1
fi
rm -rf "$DEST"
mkdir -p "$DEST"
tar -xzf "$TMP/llama.tar.gz" -C "$DEST" --strip-components 1
touch "$STAMP"
echo "llama.cpp $TAG is in core/llama/llama.cpp"
