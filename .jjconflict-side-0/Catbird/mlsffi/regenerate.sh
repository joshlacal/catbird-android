#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../../.." && pwd)"

# One checkout drives BOTH the native build and the emitted constant. They must
# never come from different sources: that is exactly how a .so and its declared
# contract version drift apart. Override to regenerate from a pinned workspace
# instead of the canonical checkout, which parallel lanes often leave parked on
# an old revision.
CATBIRD_MLS_DIR="${CATBIRD_MLS_DIR:-$REPO_ROOT/catbird-mls}"
export CATBIRD_MLS_DIR

"$CATBIRD_MLS_DIR/build-android.sh" --android-module-dir "$SCRIPT_DIR" "$@"

# Strip debuginfo from the packaged .so files while preserving dynamic symbol
# tables needed by UniFFI runtime resolution. This shrinks tracked repository
# size from ~1.8 GB to ~130 MB.
resolve_llvm_strip() {
  for ndk_candidate in "${ANDROID_NDK_HOME:-}" "${ANDROID_NDK_ROOT:-}" "${NDK_HOME:-}"; do
    if [[ -n "$ndk_candidate" && -d "$ndk_candidate" ]]; then
      local strip_bin
      strip_bin="$(find "$ndk_candidate/toolchains/llvm/prebuilt" -mindepth 1 -name llvm-strip 2>/dev/null | sort | head -n 1 || true)"
      if [[ -n "$strip_bin" && -x "$strip_bin" ]]; then
        echo "$strip_bin"
        return 0
      fi
    fi
  done

  local sdk_root="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Library/Android/sdk}}"
  if [[ -d "$sdk_root/ndk" ]]; then
    local strip_bin
    strip_bin="$(find "$sdk_root/ndk" -mindepth 2 -name llvm-strip 2>/dev/null | sort -V | tail -n 1 || true)"
    if [[ -n "$strip_bin" && -x "$strip_bin" ]]; then
      echo "$strip_bin"
      return 0
    fi
  fi

  if command -v llvm-strip >/dev/null 2>&1; then
    command -v llvm-strip
    return 0
  fi

  return 1
}

LLVM_STRIP="$(resolve_llvm_strip || true)"
if [[ -z "$LLVM_STRIP" || ! -x "$LLVM_STRIP" ]]; then
  echo "regenerate.sh: ERROR: could not locate llvm-strip in Android NDK or PATH" >&2
  exit 1
fi

echo "Stripping debug info from packaged native libraries using $LLVM_STRIP..."
for abi in arm64-v8a armeabi-v7a x86 x86_64; do
  so_file="$SCRIPT_DIR/src/main/jniLibs/$abi/libcatbird_mls.so"
  if [[ -f "$so_file" ]]; then
    "$LLVM_STRIP" --strip-debug "$so_file"
  else
    echo "regenerate.sh: warning: library not found at $so_file" >&2
  fi
done
# The Rust generator's Kotlin compatibility pass currently covers the legacy
# OrchestratorBridgeException and MlsCommitException message-field collisions.
# CleanChatTransportFfiException has the same UniFFI shape (a Generic-like
# `message` field plus Throwable.message override), so extend that pass here in
# the Android wrapper. The helper is fail-closed against marker multiplicity,
# token-count drift, mixed raw/patched blocks, and unknown layouts. Generated
# Kotlin remains generator-owned, and the emitter below fingerprints the
# post-pass bytes from this one regeneration invocation.
KOTLIN_BINDINGS_FILE="$SCRIPT_DIR/src/main/kotlin/blue/catbird/mls/catbird_mls.kt"
python3 "$SCRIPT_DIR/patch_clean_chat_bindings.py" "$KOTLIN_BINDINGS_FILE"

# Re-emit the contract-version constant from the same catbird-mls source the
# bindings were just built from, so a contract bump fails the next :app unit
# test run instead of surviving to app runtime.
#
# This token is the emitter's proof that it is running inside the invocation
# that just built the artifacts it is about to fingerprint. It is deliberately
# set here and nowhere else: the emitter refuses without it, which is what stops
# anyone from re-stamping a stale tree's fingerprints and turning
# MlsffiArtifactCoherenceTest into a rubber stamp.
MLSFFI_REGEN_INVOCATION="$$@$(date -u +%Y%m%dT%H%M%SZ)" \
    "$SCRIPT_DIR/emit-contract-version.sh"
