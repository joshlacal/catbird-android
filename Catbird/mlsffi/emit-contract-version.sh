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
RUST_SOURCE="${CATBIRD_MLS_DIR:-$REPO_ROOT/catbird-mls}/src/bridge_mappers.rs"
OUT_DIR="$SCRIPT_DIR/src/generated/kotlin/blue/catbird/mls"
OUT_FILE="$OUT_DIR/CatbirdMlsContractVersion.kt"

if [[ ! -f "$RUST_SOURCE" ]]; then
    echo "emit-contract-version: cannot find $RUST_SOURCE" >&2
    exit 1
fi

# Never fall back to a default. A wrong value here would silently disarm the
# guard this file exists to provide, which is worse than failing the regen.
VERSION="$(sed -n 's/.*const SECURITY_STORAGE_CAPABILITIES_VERSION: u16 = \([0-9][0-9]*\);.*/\1/p' "$RUST_SOURCE" | head -1)"

if [[ -z "$VERSION" ]]; then
    echo "emit-contract-version: could not extract SECURITY_STORAGE_CAPABILITIES_VERSION from $RUST_SOURCE" >&2
    echo "emit-contract-version: the constant may have been renamed or reformatted; fix this script rather than hardcoding a value" >&2
    exit 1
fi

SOURCE_DIR="$(cd "$(dirname "$RUST_SOURCE")/.." && pwd)"

# The exact source revision comes only from the verified build receipt.
source "$SOURCE_DIR/scripts/rust-env.sh"
PACKAGED_MANIFEST="$SCRIPT_DIR/native-packaged-manifest.json"
python3 "$SOURCE_DIR/scripts/native-artifact-manifest.py" verify-android \
  --manifest "$PACKAGED_MANIFEST" --root "$SCRIPT_DIR" --require-complete
SOURCE_REV="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["inputs"]["native_source_revision"])' "$PACKAGED_MANIFEST")"
if [[ ! "$SOURCE_REV" =~ ^[a-f0-9]{40}$ ]]; then
    echo "emit-contract-version: missing exact source identity" >&2
    exit 1
fi
SOURCE_INPUTS_SHA="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["inputs_sha256"])' "$PACKAGED_MANIFEST")"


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
