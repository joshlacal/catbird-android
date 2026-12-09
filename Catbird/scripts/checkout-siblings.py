#!/usr/bin/env python3
"""Bootstrap pinned sibling repositories from Catbird/sibling-repos.lock.json.

Intended for CI runners and clean standalone environments (not jj-colocated
developer workspaces where siblings are already checked out alongside android/).

Usage:
  python3 Catbird/scripts/checkout-siblings.py --workspace-root /path/to/ws --profile jvm
  python3 Catbird/scripts/checkout-siblings.py --workspace-root /path/to/ws --profile native
  python3 Catbird/scripts/checkout-siblings.py --workspace-root /path/to/ws --only Petrel,PetrelCatbird
"""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
from pathlib import Path

CATBIRD_DIR = Path(__file__).resolve().parents[1]
LOCKFILE = CATBIRD_DIR / "sibling-repos.lock.json"

PROFILE_REQUIRED_FOR = {
    "jvm": "jvm-tests",
    "native": "native-tests",
    "release": "release",
    "all": None,
}


def run_git(args: list[str], cwd: Path | None = None) -> str:
    return subprocess.check_output(["git", *args], cwd=cwd, text=True).strip()


def select_repositories(repos: dict, profile: str | None, only: str) -> list[str]:
    if only:
        names = [n.strip() for n in only.split(",") if n.strip()]
        unknown = [n for n in names if n not in repos]
        if unknown:
            raise ValueError(f"Unknown repository name(s): {unknown}")
        return names
    tag = PROFILE_REQUIRED_FOR[profile or "jvm"]
    selected = []
    for name, entry in repos.items():
        if entry.get("optionalInStandaloneCi"):
            continue
        if tag is None or tag in entry.get("requiredFor", []):
            selected.append(name)
    return selected


def checkout_repo(workspace_root: Path, name: str, entry: dict, dry_run: bool) -> None:
    url = entry.get("url") or f"https://github.com/{entry['repository']}.git"
    revision = entry["revision"]
    target = workspace_root / name

    if dry_run:
        print(f"[dry-run] {name}: {url} @ {revision} -> {target}")
        return

    if not target.exists():
        target.mkdir(parents=True, exist_ok=True)
        run_git(["init"], cwd=target)
        run_git(["remote", "add", "origin", url], cwd=target)

    run_git(["fetch", "--depth", "1", "origin", revision], cwd=target)
    run_git(["checkout", "--detach", revision], cwd=target)
    head = run_git(["rev-parse", "HEAD"], cwd=target)
    if head != revision:
        raise RuntimeError(f"{name}: expected {revision}, got {head}")
    print(f"checkout-siblings: {name} @ {head} ({target})")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--lockfile", type=Path, default=LOCKFILE)
    parser.add_argument("--workspace-root", type=Path, required=True)
    parser.add_argument("--profile", choices=tuple(PROFILE_REQUIRED_FOR), default="jvm")
    parser.add_argument("--only", default="")
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args(argv)

    data = json.loads(args.lockfile.read_text(encoding="utf-8"))
    if data.get("schemaVersion") != 1:
        print(f"checkout-siblings: unsupported schemaVersion in {args.lockfile}", file=sys.stderr)
        return 1

    repos = data["repositories"]
    selected = select_repositories(repos, args.profile, args.only)
    workspace_root = args.workspace_root.resolve()
    for name in selected:
        checkout_repo(workspace_root, name, repos[name], args.dry_run)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
