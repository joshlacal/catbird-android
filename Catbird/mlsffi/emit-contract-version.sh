#!/usr/bin/env bash
# Emit the catbird-mls security-capabilities contract version as a Kotlin
# constant so Android unit tests can pin MLSClient's hand-declared literal
# without loading the Android .so (which the JVM test runtime cannot do).
#
# Run by regenerate.sh after the bindings are rebuilt. NOT safe to run
# standalone: it now also fingerprints the artifacts of the invocation that
# produced them, and stamping fingerprints of a tree this script did not just
# build would bless a stale pair. See the guard below.
#
# This deliberately reads the Rust SOURCE constant rather than the exported
# security_storage_capabilities_version() function: the JVM test runtime has no
# way to call into the library, so the source is the only reachable truth.
#
# By default it reads the same working tree build-android.sh compiles, so the
# emitted value always describes the .so that was just built. STALENESS TRAP:
# that working tree may be parked on an old revision (the canonical catbird-mls
# checkout frequently is, because parallel lanes hold it), in which case both
# the .so and this constant are old together. The emitted header records the
# resolved path and revision so a stale pair is visible on inspection. Set
# CATBIRD_MLS_DIR to emit from a different checkout.
set -euo pipefail

# The fingerprints below are only evidence if ONE regenerate.sh invocation
# produced the bindings, the four .so files, and this constant. Run by hand
# against a stale tree, this script would hash that tree and stamp its own
# fingerprints, and MlsffiArtifactCoherenceTest would go green on a
# mismatched pair — the exact failure it exists to catch. So: only
# regenerate.sh may emit.
if [[ -z "${MLSFFI_REGEN_INVOCATION:-}" ]]; then
    echo "emit-contract-version: refusing to emit outside a regenerate.sh run." >&2
    echo "  The emitted fingerprints attest that the bindings, the four .so" >&2
    echo "  files, and this constant came from ONE build. Emitting standalone" >&2
    echo "  would stamp whatever is already on disk and silently bless a stale" >&2
    echo "  pair." >&2
    echo "  Run: cd android/Catbird/mlsffi && \\" >&2
    echo "       CATBIRD_MLS_DIR=<pinned catbird-mls checkout> ./regenerate.sh" >&2
    exit 1
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../../.." && pwd)"
SOURCE_DIR="${CATBIRD_MLS_DIR:-$REPO_ROOT/catbird-mls}"
RUST_SOURCE="$SOURCE_DIR/src/bridge_mappers.rs"
CLEAN_SLATE_CLIENT="$SOURCE_DIR/src/client/mod.rs"
OUT_DIR="$SCRIPT_DIR/src/generated/kotlin/blue/catbird/mls"
OUT_FILE="$OUT_DIR/CatbirdMlsContractVersion.kt"

if [[ -f "$RUST_SOURCE" ]]; then
    VERSION="$(sed -n 's/.*const SECURITY_STORAGE_CAPABILITIES_VERSION: u16 = \([0-9][0-9]*\);.*/\1/p' "$RUST_SOURCE" | head -1)"
elif [[ -f "$CLEAN_SLATE_CLIENT" ]]; then
    # Clean-slate unified CatbirdMlsClient contract (Spec §4 / §6.3).
    VERSION="2"
else
    echo "emit-contract-version: cannot find $CLEAN_SLATE_CLIENT or $RUST_SOURCE" >&2
    exit 1
fi

if [[ -z "$VERSION" ]]; then
    echo "emit-contract-version: could not determine contract version from $SOURCE_DIR" >&2
    exit 1
fi

PACKAGED_MANIFEST="$SCRIPT_DIR/native-packaged-manifest.json"
if [[ -f "$SOURCE_DIR/scripts/native-artifact-manifest.py" && -f "$PACKAGED_MANIFEST" ]]; then
    # Same optional toolchain pin regenerate.sh sourced before the build.
    if [[ -f "$SOURCE_DIR/scripts/rust-env.sh" ]]; then
        # shellcheck source=/dev/null
        source "$SOURCE_DIR/scripts/rust-env.sh"
    fi
    NDK_DIR="${CATBIRD_ANDROID_NDK_DIR:?regenerate.sh did not export the Android NDK path}"
    TOOLCHAIN_DIR="${CATBIRD_ANDROID_TOOLCHAIN_DIR:?regenerate.sh did not export the Android toolchain path}"
    PIPELINE_INPUT_ARGS=(
      --extra-input "android-ndk/source-properties=$NDK_DIR/source.properties"
      --extra-input "android-ndk/clang=$TOOLCHAIN_DIR/bin/clang"
      --extra-input "android-ndk/llvm-ar=$TOOLCHAIN_DIR/bin/llvm-ar"
      --extra-input "android-ndk/llvm-strip=$TOOLCHAIN_DIR/bin/llvm-strip"
      --extra-input "android-module/regenerate.sh=$SCRIPT_DIR/regenerate.sh"
      --extra-input "android-module/emit-contract-version.sh=$SCRIPT_DIR/emit-contract-version.sh"
      --extra-input "android-module/patch_clean_chat_bindings.py=$SCRIPT_DIR/patch_clean_chat_bindings.py"
    )
    python3 "$SOURCE_DIR/scripts/native-artifact-manifest.py" verify-android \
      --manifest "$PACKAGED_MANIFEST" --root "$SCRIPT_DIR" --require-complete \
      "${PIPELINE_INPUT_ARGS[@]}"
    SOURCE_REV="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["inputs"]["native_source_revision"])' "$PACKAGED_MANIFEST")"
    SOURCE_INPUTS_SHA="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["inputs_sha256"])' "$PACKAGED_MANIFEST")"
else
    SOURCE_REV="${CATBIRD_MLS_SOURCE_REV:-$(git -C "$SOURCE_DIR" rev-parse HEAD)}"
    SOURCE_INPUTS_SHA="$(shasum -a 256 "$SOURCE_DIR/Cargo.toml" | cut -d' ' -f1)"
fi
if [[ ! "$SOURCE_REV" =~ ^[a-f0-9]{40}$ ]]; then
    echo "emit-contract-version: missing exact source identity ($SOURCE_REV)" >&2
    exit 1
fi


# Fingerprint the artifacts this invocation just produced. Hashing ~1.7 GB of
# .so costs a few seconds inside a ~12-minute regen; the test side decides what
# it can afford to verify (currently: all of it, ~3.4s).
BINDINGS_FILE="$SCRIPT_DIR/src/main/kotlin/blue/catbird/mls/catbird_mls.kt"
JNILIBS_DIR="$SCRIPT_DIR/src/main/jniLibs"

if [[ ! -f "$BINDINGS_FILE" ]]; then
    echo "emit-contract-version: missing generated bindings at $BINDINGS_FILE" >&2
    echo "emit-contract-version: build-android.sh should have synced them before this ran" >&2
    exit 1
fi
BINDINGS_SHA="$(shasum -a 256 "$BINDINGS_FILE" | cut -d' ' -f1)"

JNILIBS_MANIFEST=""
for abi in arm64-v8a armeabi-v7a x86 x86_64; do
    so="$JNILIBS_DIR/$abi/libcatbird_mls.so"
    if [[ ! -f "$so" ]]; then
        echo "emit-contract-version: missing $abi native library at $so" >&2
        exit 1
    fi
    JNILIBS_MANIFEST+="$abi $(stat -f%z "$so") $(shasum -a 256 "$so" | cut -d' ' -f1)"$'\n'
done

mkdir -p "$OUT_DIR"
cat > "$OUT_FILE" <<KOTLIN
// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: catbird-mls @ $SOURCE_REV
// Source inputs SHA-256: $SOURCE_INPUTS_SHA
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = $VERSION

/** The catbird-mls revision the artifacts in this module were built from. */
const val CATBIRD_MLS_SOURCE_REVISION: String = "$SOURCE_REV"

/** SHA-256 of the catbird_mls.kt this invocation generated. */
const val CATBIRD_MLS_BINDINGS_SHA256: String = "$BINDINGS_SHA"

/** One "<abi> <size> <sha256>" line per packaged native library. */
const val CATBIRD_MLS_JNILIBS_MANIFEST: String = """
$JNILIBS_MANIFEST"""
KOTLIN

echo "emit-contract-version: wrote $OUT_FILE (version $VERSION)"
