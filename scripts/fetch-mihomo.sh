#!/usr/bin/env bash
# Download official Mihomo Android binaries (arm64-v8a + x86_64) into app/src/main/jniLibs/
set -euo pipefail

VERSION="${MIHOMO_VERSION:-v1.19.34}"
ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
JNI_DIR="$ROOT_DIR/app/src/main/jniLibs"

mkdir -p "$JNI_DIR/arm64-v8a" "$JNI_DIR/x86_64"

download_abi() {
  local abi="$1"
  local asset="$2"
  local url="https://github.com/MetaCubeX/mihomo/releases/download/${VERSION}/${asset}"
  local target="$JNI_DIR/${abi}/libmihomo.so"
  echo "Downloading ${asset} -> ${target}"
  curl -fL --progress-bar "$url" | gunzip > "$target"
  chmod 755 "$target"
}

download_abi "arm64-v8a" "mihomo-android-arm64-v8-${VERSION}.gz"
download_abi "x86_64" "mihomo-android-amd64-${VERSION}.gz"

ls -lh "$JNI_DIR/arm64-v8a/libmihomo.so" "$JNI_DIR/x86_64/libmihomo.so"
echo "Done! You can now run ./gradlew assembleRelease"
