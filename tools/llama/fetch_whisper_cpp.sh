#!/bin/bash
# issue #870 — puts whisper.cpp's pinned source in core/llama/whisper.cpp for the iPhone's Swift
# package build (core/llama/Package.swift), where it's built on llama.cpp's ggml as on Android. The
# same release and checksum as Android's CMake (core/llama/src/main/cpp/CMakeLists.txt): change
# both together.
#
#   tools/llama/fetch_whisper_cpp.sh
#
# Does nothing when that release is already there.
set -euo pipefail

TAG="v1.9.6"   # commit 96ec4d98
SHA256="7ab15dc88022d2425ad94dcffd8abbf1b6d7018089b4e48d6b40780738e0b445"
URL="https://github.com/ggml-org/whisper.cpp/archive/refs/tags/$TAG.tar.gz"

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
DEST="$ROOT/core/llama/whisper.cpp"
STAMP="$DEST/.dexxicon-$SHA256"
[ -f "$STAMP" ] && exit 0

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
curl -fsSL --retry 3 -o "$TMP/whisper.tar.gz" "$URL"
GOT="$(shasum -a 256 "$TMP/whisper.tar.gz" | cut -d' ' -f1)"
if [ "$GOT" != "$SHA256" ]; then
  echo "whisper.cpp $TAG doesn't match its checksum (got $GOT)" >&2
  exit 1
fi
rm -rf "$DEST"
mkdir -p "$DEST"
# Only what the iPhone builds: whisper's own source and headers (its ggml copy isn't used).
tar -xzf "$TMP/whisper.tar.gz" -C "$DEST" --strip-components 1 "whisper.cpp-${TAG#v}/src" "whisper.cpp-${TAG#v}/include" "whisper.cpp-${TAG#v}/LICENSE"
touch "$STAMP"
echo "whisper.cpp $TAG is in core/llama/whisper.cpp"
