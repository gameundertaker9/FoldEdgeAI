#!/usr/bin/env bash
# FoldEdge AI — Fetch pinned third_party dependencies (llama.cpp + Vulkan-Headers)
# and apply Android NDK compatibility patches.

set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
THIRD_PARTY_DIR="${ROOT_DIR}/third_party"
LLAMA_COMMIT="9c6a37dab2ee86d34a054ec69a984fc26c108d56"
VULKAN_COMMIT="b32b336a4e540ca06c830c48deee337b6f5bca20"

mkdir -p "${THIRD_PARTY_DIR}"

if [ ! -d "${THIRD_PARTY_DIR}/llama.cpp/.git" ]; then
  echo "[1/3] Cloning llama.cpp (${LLAMA_COMMIT})..."
  git init "${THIRD_PARTY_DIR}/llama.cpp"
  git -C "${THIRD_PARTY_DIR}/llama.cpp" remote add origin https://github.com/ggml-org/llama.cpp.git
  git -C "${THIRD_PARTY_DIR}/llama.cpp" fetch --depth 1 origin "${LLAMA_COMMIT}"
  git -C "${THIRD_PARTY_DIR}/llama.cpp" checkout FETCH_HEAD
else
  echo "[1/3] llama.cpp already present."
fi

PATCH_FILE="${ROOT_DIR}/patches/llama-cpp-moshi-header.patch"
if [ -f "${PATCH_FILE}" ]; then
  if git -C "${THIRD_PARTY_DIR}/llama.cpp" apply --check "${PATCH_FILE}" 2>/dev/null; then
    echo "[2/3] Applying moshi.cpp header patch..."
    git -C "${THIRD_PARTY_DIR}/llama.cpp" apply "${PATCH_FILE}"
  else
    echo "[2/3] moshi.cpp patch already applied (or not needed)."
  fi
fi

if [ ! -d "${THIRD_PARTY_DIR}/Vulkan-Headers/.git" ]; then
  echo "[3/3] Cloning Vulkan-Headers (${VULKAN_COMMIT})..."
  git init "${THIRD_PARTY_DIR}/Vulkan-Headers"
  git -C "${THIRD_PARTY_DIR}/Vulkan-Headers" remote add origin https://github.com/KhronosGroup/Vulkan-Headers.git
  git -C "${THIRD_PARTY_DIR}/Vulkan-Headers" fetch --depth 1 origin "${VULKAN_COMMIT}"
  git -C "${THIRD_PARTY_DIR}/Vulkan-Headers" checkout FETCH_HEAD
else
  echo "[3/3] Vulkan-Headers already present."
fi

echo "Done! Next: ./gradlew assembleDebug testDebugUnitTest"
