#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../../.." && pwd)"

"$REPO_ROOT/catbird-mls/build-android.sh" --android-module-dir "$SCRIPT_DIR" "$@"

# Re-emit the contract-version constant from the same catbird-mls source the
# bindings were just built from, so a contract bump fails the next :app unit
# test run instead of surviving to app runtime.
"$SCRIPT_DIR/emit-contract-version.sh"
