#!/usr/bin/env bash
# Unified fail-closed infrastructure linter for GitHub Actions YAML workflows,
# Bash hooks/scripts, and Python tooling scripts.
#
# Usage:
#   bash Catbird/scripts/lint-infra.sh           # Lint all tracked infra files
#   bash Catbird/scripts/lint-infra.sh --all     # Lint all tracked infra files
#   bash Catbird/scripts/lint-infra.sh --staged  # Lint staged infra files only

set -euo pipefail

usage() {
  echo "Usage: $0 [--all | --staged]" >&2
  exit 2
}

MODE="--all"
if [[ $# -eq 1 ]]; then
  case "$1" in
    --all|--staged)
      MODE="$1"
      ;;
    -h|--help)
      usage
      ;;
    *)
      usage
      ;;
  esac
elif [[ $# -gt 1 ]]; then
  usage
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(git -C "$SCRIPT_DIR" rev-parse --show-toplevel 2>/dev/null || (cd "$SCRIPT_DIR/../.." && pwd))"

require_tool() {
  local tool="$1"
  if command -v "$tool" >/dev/null 2>&1; then
    return 0
  fi
  echo "ERROR: Required infrastructure linter '$tool' was not found on PATH." >&2
  case "$tool" in
    actionlint)
      echo "  Install via Homebrew: brew install actionlint" >&2
      echo "  Or download a release binary from: https://github.com/rhysd/actionlint/releases" >&2
      ;;
    shellcheck)
      echo "  Install via Homebrew: brew install shellcheck" >&2
      echo "  Install on Debian/Ubuntu: sudo apt-get install shellcheck" >&2
      echo "  Or download a release binary from: https://github.com/koalaman/shellcheck/releases" >&2
      ;;
    ruff)
      echo "  Install via Homebrew: brew install ruff" >&2
      echo "  Install via pipx/uv: pipx install ruff  (or: uv tool install ruff)" >&2
      ;;
  esac
  exit 1
}

WORKFLOW_FILES=()
ACTION_FILES=()
BASH_FILES=()
PYTHON_FILES=()
RECHECK_ALL_PYTHON=0
RECHECK_ALL_WORKFLOWS=0

classify_path() {
  local p="$1"
  [[ -z "$p" ]] && return 0
  [[ -f "$REPO_ROOT/$p" ]] || return 0

  case "$p" in
    compose-samples/*|*/.venv/*|*/build/*|*/__pycache__/*)
      return 0
      ;;
    ruff.toml)
      RECHECK_ALL_PYTHON=1
      ;;
    .github/workflows/*.yml|.github/workflows/*.yaml)
      WORKFLOW_FILES+=("$p")
      ;;
    .github/actions/*.yml|.github/actions/*.yaml)
      ACTION_FILES+=("$p")
      RECHECK_ALL_WORKFLOWS=1
      ;;
    .githooks/*|Catbird/*.sh)
      BASH_FILES+=("$p")
      ;;
    Catbird/*.py)
      PYTHON_FILES+=("$p")
      ;;
  esac
}

if [[ "$MODE" == "--all" ]]; then
  while IFS= read -r -d '' path; do
    classify_path "$path"
  done < <(git -C "$REPO_ROOT" ls-files -z)
else
  while IFS= read -r -d '' path; do
    classify_path "$path"
  done < <(git -C "$REPO_ROOT" diff --cached --name-only --diff-filter=ACMR -z)

  if [[ "$RECHECK_ALL_WORKFLOWS" -eq 1 && ${#WORKFLOW_FILES[@]} -eq 0 ]]; then
    while IFS= read -r -d '' path; do
      case "$path" in
        .github/workflows/*.yml|.github/workflows/*.yaml)
          [[ -f "$REPO_ROOT/$path" ]] && WORKFLOW_FILES+=("$path")
          ;;
      esac
    done < <(git -C "$REPO_ROOT" ls-files -z)
  fi

  if [[ "$RECHECK_ALL_PYTHON" -eq 1 ]]; then
    PYTHON_FILES=()
    while IFS= read -r -d '' path; do
      case "$path" in
        compose-samples/*|*/.venv/*|*/build/*|*/__pycache__/*)
          continue
          ;;
        Catbird/*.py)
          [[ -f "$REPO_ROOT/$path" ]] && PYTHON_FILES+=("$path")
          ;;
      esac
    done < <(git -C "$REPO_ROOT" ls-files -z)
  fi
fi

if [[ ${#WORKFLOW_FILES[@]} -eq 0 && ${#ACTION_FILES[@]} -eq 0 && ${#BASH_FILES[@]} -eq 0 && ${#PYTHON_FILES[@]} -eq 0 ]]; then
  echo "lint-infra: OK ($MODE, no matching infrastructure files)"
  exit 0
fi

cd "$REPO_ROOT"

if [[ ${#WORKFLOW_FILES[@]} -gt 0 || ${#ACTION_FILES[@]} -gt 0 ]]; then
  require_tool actionlint
  if [[ ${#WORKFLOW_FILES[@]} -gt 0 ]]; then
    actionlint "${WORKFLOW_FILES[@]}"
  fi
  if [[ ${#ACTION_FILES[@]} -gt 0 ]] && command -v python3 >/dev/null 2>&1 && python3 -c "import yaml" 2>/dev/null; then
    python3 -c '
import sys, yaml
for path in sys.argv[1:]:
    with open(path, encoding="utf-8") as fh:
        data = yaml.safe_load(fh)
    if not isinstance(data, dict) or "runs" not in data:
        raise SystemExit(f"{path}: composite action YAML must define a top-level runs mapping")
' "${ACTION_FILES[@]}"
  fi
fi

if [[ ${#BASH_FILES[@]} -gt 0 ]]; then
  require_tool shellcheck
  shellcheck "${BASH_FILES[@]}"
fi

if [[ ${#PYTHON_FILES[@]} -gt 0 ]]; then
  require_tool ruff
  ruff check --config "$REPO_ROOT/ruff.toml" "${PYTHON_FILES[@]}"
fi

echo "lint-infra: OK ($MODE, workflows=${#WORKFLOW_FILES[@]}, actions=${#ACTION_FILES[@]}, bash=${#BASH_FILES[@]}, python=${#PYTHON_FILES[@]})"
