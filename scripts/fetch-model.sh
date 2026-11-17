#!/usr/bin/env bash
# Downloads the all-MiniLM-L6-v2 embedding model (384 dimensions) and verifies it with SHA-256.
#
#   scripts/fetch-model.sh                 -> ./models/all-MiniLM-L6-v2/{model.onnx,tokenizer.json}
#   MODEL_DIR=/some/dir scripts/fetch-model.sh
#
# The files are NOT in the repository: model.onnx is 90 MB (a Git LFS object upstream), and GitHub's raw URL serves only the
# 133-byte LFS pointer for it, so it is fetched from the media URL. The backend reads the same MODEL_DIR (default ./models).
# Re-running is safe: files that already match their checksum are kept.
set -euo pipefail

MODEL_DIR="${MODEL_DIR:-./models}"
TARGET="$MODEL_DIR/all-MiniLM-L6-v2"
BASE="spring-projects/spring-ai/main/models/spring-ai-transformers/src/main/resources/onnx/all-MiniLM-L6-v2"

MODEL_URL="https://media.githubusercontent.com/media/$BASE/model.onnx"
MODEL_SHA256="e3dde332c13808c718680e7bf74a574e7e5d06f55bd6e1527e51509dcb8206f3" # 90,387,630 bytes
TOKENIZER_URL="https://raw.githubusercontent.com/$BASE/tokenizer.json"
TOKENIZER_SHA256="da0e79933b9ed51798a3ae27893d3c5fa4a201126cef75586296df9b4d2c62a0" # 711,661 bytes

sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi
}

fetch() { # url, file, expected sha256
  local url="$1" file="$2" expected="$3"
  if [ -f "$file" ] && [ "$(sha256_of "$file")" = "$expected" ]; then
    echo "ok (already present, checksum matches): $file"
    return
  fi
  echo "downloading $(basename "$file") ..."
  # a progress bar only on a terminal (in a container build it would flood the log); a stalled transfer is abandoned and retried
  local progress=(-sS); [ -t 2 ] && progress=(--progress-bar)
  curl -fL "${progress[@]}" --retry 3 --retry-delay 2 --connect-timeout 20 --speed-limit 50000 --speed-time 30 -o "$file.part" "$url"
  local actual
  actual="$(sha256_of "$file.part")"
  if [ "$actual" != "$expected" ]; then
    rm -f "$file.part"
    echo "CHECKSUM MISMATCH for $(basename "$file"): expected $expected, got $actual" >&2
    echo "(the upstream file may have changed; do not use it until the checksum in this script is reviewed)" >&2
    exit 1
  fi
  mv "$file.part" "$file"
  echo "ok (checksum verified): $file"
}

mkdir -p "$TARGET"
fetch "$MODEL_URL" "$TARGET/model.onnx" "$MODEL_SHA256"
fetch "$TOKENIZER_URL" "$TARGET/tokenizer.json" "$TOKENIZER_SHA256"
echo "model ready in $TARGET"
echo "note: the first embedding also downloads the tokenizer's native library into ~/.djl.ai (about 250 MB, once)."
