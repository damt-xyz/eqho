#!/usr/bin/env bash
# Download the ready-made transcribe.cpp libraries (MIT), which run Cohere Transcribe 2.0 on the graphics card.
# The version and the checksums are fixed. The libraries go into a folder of their own ("transcribe"),
# because their ggml files have the same names as those of whisper.cpp.
#
# Usage: bash packaging/fetch-transcribe.sh <windows-x64|linux-x64|macos-arm64|macos-x64> <output folder>
set -euo pipefail

VERSION="0.6.0"
case "${1:-}" in
  windows-x64) NAME="windows-x86_64-cpu-vulkan"; SHA="d30604227513b5b6545544940806379b5d4e2349efd47265d4db6611cdab453f"; LIB="transcribe.dll" ;;
  linux-x64) NAME="linux-x86_64-cpu-vulkan"; SHA="6c5825c73f98f7413c66450fabb31e9c3213434f9491356aa78e09ea8964da6d"; LIB="libtranscribe.so" ;;
  macos-arm64) NAME="macos-arm64-metal"; SHA="fd0449374270bf29e38669dbb503d9ab646b0ee6f04a6fff208f2e76c41bde2a"; LIB="libtranscribe.dylib" ;;
  macos-x64) NAME="macos-x86_64-cpu"; SHA="0b5382a82b973c6d2bed58a6fb309af0eb863fc3296a220d5f548dc2c7c3967f"; LIB="libtranscribe.dylib" ;;
  *) echo "usage: $0 <windows-x64|linux-x64|macos-arm64|macos-x64> <output folder>" >&2; exit 2 ;;
esac
OUT="${2:?output folder missing}"

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
curl -fL --retry 3 --silent --show-error -o "$TMP/lib.tar.gz" \
  "https://github.com/handy-computer/transcribe.cpp/releases/download/v${VERSION}/transcribe-native-${VERSION}-${NAME}.tar.gz"
if command -v sha256sum >/dev/null 2>&1; then
  GOT="$(sha256sum < "$TMP/lib.tar.gz" | cut -d' ' -f1)"
else
  GOT="$(shasum -a 256 < "$TMP/lib.tar.gz" | cut -d' ' -f1)"
fi
if [[ "$GOT" != "$SHA" ]]; then
  echo "error: wrong checksum for transcribe.cpp ${VERSION} ${NAME}: $GOT" >&2
  exit 1
fi

mkdir -p "$TMP/files" "$OUT"
tar -xzf "$TMP/lib.tar.gz" -C "$TMP/files"
find "$TMP/files" -type f \( -name '*.dll' -o -name '*.so' -o -name '*.so.*' -o -name '*.dylib' -o -name '*.metallib' \) -exec cp {} "$OUT/" \;
if [[ ! -f "$OUT/$LIB" ]]; then
  echo "error: $LIB is missing in transcribe.cpp ${VERSION} ${NAME}" >&2
  exit 1
fi
ls -l "$OUT"
