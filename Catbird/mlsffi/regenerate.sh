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
if [[ -f "$CATBIRD_MLS_DIR/scripts/rust-env.sh" ]]; then
  source "$CATBIRD_MLS_DIR/scripts/rust-env.sh"
fi
# This wrapper packages a complete tracked bundle. Partial ABI builds belong in
# separate diagnostic staging directories and cannot emit the module contract.
for arg in "$@"; do
  if [[ "$arg" == "--abi" || "$arg" == "--no-sync-android-module" ]]; then
    echo "regenerate.sh: a packaged bundle requires all four ABIs from one build" >&2
    exit 1
  fi
done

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

TOOLCHAIN_DIR="$(cd "$(dirname "$LLVM_STRIP")/.." && pwd)"
ANDROID_NDK_DIR="$(cd "$TOOLCHAIN_DIR/../../../.." && pwd)"
export CATBIRD_ANDROID_NDK_DIR="$ANDROID_NDK_DIR"
export CATBIRD_ANDROID_TOOLCHAIN_DIR="$TOOLCHAIN_DIR"

# OpenSSL 3.5 (vendored by rusqlite 0.41 / SQLCipher) references 64-bit
# __atomic_* helpers on 32-bit x86 (i686-linux-android). Android NDK 30 moved
# those symbols out of libatomic.a into libclang_rt.builtins-i686-android.a,
# which rustc's -nodefaultlibs omits unless linked explicitly.
CLANG_RT_I686_LIB="$("$TOOLCHAIN_DIR/bin/i686-linux-android21-clang" --print-file-name=libclang_rt.builtins-i686-android.a 2>/dev/null || true)"
if [[ -f "$CLANG_RT_I686_LIB" ]]; then
  mkdir -p "$SCRIPT_DIR/build/clang-rt"
  ln -sf "$CLANG_RT_I686_LIB" "$SCRIPT_DIR/build/clang-rt/libclang_rt.builtins-i686-android.a"
  export CARGO_TARGET_I686_LINUX_ANDROID_RUSTFLAGS="${CARGO_TARGET_I686_LINUX_ANDROID_RUSTFLAGS:--C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-L../android/Catbird/mlsffi/build/clang-rt -C link-arg=-l:libclang_rt.builtins-i686-android.a}"
fi

"$CATBIRD_MLS_DIR/build-android.sh" --android-module-dir "$SCRIPT_DIR" "$@"

PIPELINE_INPUT_ARGS=(
  --extra-input "android-ndk/source-properties=$ANDROID_NDK_DIR/source.properties"
  --extra-input "android-ndk/clang=$TOOLCHAIN_DIR/bin/clang"
  --extra-input "android-ndk/llvm-ar=$TOOLCHAIN_DIR/bin/llvm-ar"
  --extra-input "android-ndk/llvm-strip=$TOOLCHAIN_DIR/bin/llvm-strip"
  --extra-input "android-module/regenerate.sh=$SCRIPT_DIR/regenerate.sh"
  --extra-input "android-module/emit-contract-version.sh=$SCRIPT_DIR/emit-contract-version.sh"
  --extra-input "android-module/patch_clean_chat_bindings.py=$SCRIPT_DIR/patch_clean_chat_bindings.py"
)
if [[ -f "$CATBIRD_MLS_DIR/scripts/native-artifact-manifest.py" ]]; then
  python3 "$CATBIRD_MLS_DIR/scripts/native-artifact-manifest.py" verify-android \
    --manifest "$SCRIPT_DIR/native-build-manifest.json" --root "$SCRIPT_DIR" --require-complete \
    "${PIPELINE_INPUT_ARGS[@]}"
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
# The Rust generator patches all three known UniFFI Throwable.message
# collisions. This Android compatibility guard also validates the CleanChat
# layout and is idempotent when the native pipeline already patched it. The helper is fail-closed against marker multiplicity,
# token-count drift, mixed raw/patched blocks, and unknown layouts. Generated
# Kotlin remains generator-owned, and the emitter below fingerprints the
# post-pass bytes from this one regeneration invocation.
KOTLIN_BINDINGS_FILE="$SCRIPT_DIR/src/main/kotlin/blue/catbird/mls/catbird_mls.kt"
python3 "$SCRIPT_DIR/patch_clean_chat_bindings.py" "$KOTLIN_BINDINGS_FILE"
if [[ -f "$CATBIRD_MLS_DIR/scripts/native-artifact-manifest.py" ]]; then
  python3 "$CATBIRD_MLS_DIR/scripts/native-artifact-manifest.py" record-android-postprocess \
    --manifest "$SCRIPT_DIR/native-build-manifest.json" --root "$SCRIPT_DIR" \
    --tool "$LLVM_STRIP" "${PIPELINE_INPUT_ARGS[@]}" \
    --output "$SCRIPT_DIR/native-packaged-manifest.json"
fi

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

# The receipt generator records where it found each input as absolute paths
# under "diagnostics" (outside the hashed receipt identity). Rewrite them
# relative to the workspace root / Android SDK so the tracked receipts carry no
# home directory or scratch checkout name, then fail closed if any remain and
# re-verify the rewritten receipts against the artifacts just built.
python3 "$SCRIPT_DIR/manifest_paths.py" --workspace-root "$REPO_ROOT" relativize
python3 "$SCRIPT_DIR/manifest_paths.py" --workspace-root "$REPO_ROOT" check --verify
