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
