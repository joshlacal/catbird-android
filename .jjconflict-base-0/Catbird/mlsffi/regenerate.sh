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

# The Rust generator's Kotlin compatibility pass currently covers the legacy
# OrchestratorBridgeException and MlsCommitException message-field collisions.
# CleanChatTransportFfiException has the same UniFFI shape (a Generic-like
# `message` field plus Throwable.message override), so extend that pass here in
# the Android wrapper. Keep this bounded and deterministic: generated Kotlin
# remains generator-owned, and the emitter below fingerprints the post-pass
# bytes from this one regeneration invocation.
KOTLIN_BINDINGS_FILE="$SCRIPT_DIR/src/main/kotlin/blue/catbird/mls/catbird_mls.kt"
python3 - "$KOTLIN_BINDINGS_FILE" <<'PY'
from pathlib import Path
import sys

path = Path(sys.argv[1])
text = path.read_text()

class_head = "sealed class CleanChatTransportFfiException: kotlin.Exception() {"
class_tail = "\n\n    companion object ErrorHandler"
conv_head = "public object FfiConverterTypeCleanChatTransportFfiError"
conv_tail = "\npublic object "

def rescope(value, head, tail):
    start = value.find(head)
    if start == -1:
        return value
    end = value.find(tail, start)
    if end == -1:
        raise SystemExit(f"missing tail marker after {head!r}: {tail!r}")
    block = value[start:end]
    return value[:start] + block.replace("`message`", "`errorMessage`") + value[end:]

updated = rescope(text, class_head, class_tail)
updated = rescope(updated, conv_head, conv_tail)
if updated != text:
    path.write_text(updated)
PY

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
