#!/usr/bin/env bash
# Emit the catbird-mls security-capabilities contract version as a Kotlin
# constant so Android unit tests can pin MLSClient's hand-declared literal
# without loading the Android .so (which the JVM test runtime cannot do).
#
# Run by regenerate.sh after the bindings are rebuilt. Safe to run standalone.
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
SOURCE_REV="$(/usr/bin/git -C "$SOURCE_DIR" rev-parse --short HEAD 2>/dev/null || echo unknown)"

mkdir -p "$OUT_DIR"
cat > "$OUT_FILE" <<KOTLIN
// GENERATED FILE — DO NOT EDIT.
// Emitted by mlsffi/emit-contract-version.sh from catbird-mls
// src/bridge_mappers.rs (SECURITY_STORAGE_CAPABILITIES_VERSION).
//
// Source: $SOURCE_DIR @ $SOURCE_REV
//
// Exists so :app unit tests can pin MLSClient's hand-declared capabilities
// version against the library this module actually ships, without loading the
// Android .so. MLSClient must keep its own literal: the declaration is an
// attestation of which contract the platform implements, so auto-echoing this
// value would defeat the bridge's validation gate.
package blue.catbird.mls

const val CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION: Int = $VERSION
KOTLIN

echo "emit-contract-version: wrote $OUT_FILE (version $VERSION)"
