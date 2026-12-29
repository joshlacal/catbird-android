#!/usr/bin/env bash
# Configure this git repository to use the versioned .githooks/ directory.
# Note: In jj-colocated repositories that enforce a global jj-guard hooksPath,
# keep jj as your VCS writer and run Catbird/scripts/check-secret-hygiene.sh --tracked directly.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"

chmod +x \
  "$REPO_ROOT/.githooks/pre-commit" \
  "$REPO_ROOT/Catbird/scripts/check-secret-hygiene.sh" \
  "$REPO_ROOT/Catbird/scripts/lint-infra.sh"

if [[ "${1:-}" == "--dry-run" ]]; then
  echo "Would run: git -C \"$REPO_ROOT\" config core.hooksPath .githooks"
  exit 0
fi

git -C "$REPO_ROOT" config core.hooksPath .githooks
echo "Configured core.hooksPath = .githooks for $REPO_ROOT"
