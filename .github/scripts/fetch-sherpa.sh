#!/usr/bin/env bash
# Fetches the pinned sherpa-onnx Android AAR (Apache-2.0) for offline
# voice. Not committed to the repo (58 MB); verified by SHA-256.
set -euo pipefail
VERSION="2.0.4"
SHA256="1a0408dd0b315e20c2f7a340476c56e5581e923f44e0dc38e9f7750640905efc"
DEST="app/libs/sherpa-onnx-${VERSION}.aar"
mkdir -p app/libs
if [ -f "$DEST" ] && echo "$SHA256  $DEST" | sha256sum -c - >/dev/null 2>&1; then
  echo "sherpa-onnx AAR already present and verified"
  exit 0
fi
curl -fL --retry 3 -o "$DEST" \
  "https://github.com/k2-fsa/sherpa-onnx/releases/download/v${VERSION}/sherpa-onnx-${VERSION}.aar"
echo "$SHA256  $DEST" | sha256sum -c -
