#!/usr/bin/env bash
# Scan staged, tracked, or explicitly supplied paths for forbidden signing
# keystores and local credential files.
#
# Usage:
#   Catbird/scripts/check-secret-hygiene.sh --tracked
#   Catbird/scripts/check-secret-hygiene.sh --staged
#   Catbird/scripts/check-secret-hygiene.sh --files <path> [<path> ...]

set -euo pipefail

usage() {
  echo "Usage: $0 (--tracked | --staged | --files <path>...)" >&2
  exit 2
}

if [[ $# -lt 1 ]]; then
  usage
fi

MODE="$1"
shift

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(git -C "$SCRIPT_DIR" rev-parse --show-toplevel 2>/dev/null || (cd "$SCRIPT_DIR/../.." && pwd))"

is_forbidden_path() {
  local rel_path="$1"
  local lower_path
  lower_path="$(printf '%s' "$rel_path" | tr '[:upper:]' '[:lower:]')"
  local base_name
  base_name="$(basename "$lower_path")"

  case "$lower_path" in
    .debug/*|*/.debug/*)
      return 0
      ;;
  esac

  case "$base_name" in
    *.keystore|*.jks|*.p12|*.pfx|*.pk8|*.p8|*.pem|*.key)
      return 0
      ;;
    .env|.env.*)
      return 0
      ;;
    google-services.json|keystore.properties|local.properties)
      return 0
      ;;
    *service-account*.json|*service_account*.json|*firebase-adminsdk*.json)
      return 0
      ;;
  esac
  return 1
}

VIOLATIONS=()
CHECKED_COUNT=0

check_path() {
  local p="$1"
  [[ -z "$p" ]] && return 0
  CHECKED_COUNT=$((CHECKED_COUNT + 1))
  if is_forbidden_path "$p"; then
    VIOLATIONS+=("$p")
  fi
}

case "$MODE" in
  --tracked)
    if [[ $# -ne 0 ]]; then
      usage
    fi
    while IFS= read -r -d '' path; do
      check_path "$path"
    done < <(git -C "$REPO_ROOT" ls-files -z)
    ;;
  --staged)
    if [[ $# -ne 0 ]]; then
      usage
    fi
    while IFS= read -r -d '' path; do
      check_path "$path"
    done < <(git -C "$REPO_ROOT" diff --cached --name-only --diff-filter=ACMR -z)
    ;;
  --files)
    if [[ $# -lt 1 ]]; then
      usage
    fi
    for path in "$@"; do
      check_path "$path"
    done
    ;;
  *)
    usage
    ;;
esac

if [[ ${#VIOLATIONS[@]} -gt 0 ]]; then
  echo "ERROR: Forbidden keystore or credential file(s) detected ($MODE):" >&2
  for v in "${VIOLATIONS[@]}"; do
    echo "  - $v" >&2
  done
  echo "Remove these files from version control; they must remain local and gitignored." >&2
  exit 1
fi

echo "check-secret-hygiene: OK ($MODE, checked $CHECKED_COUNT path(s), 0 forbidden files)"
