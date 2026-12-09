#!/usr/bin/env python3
"""Read and verify pinned sibling repository revisions for Catbird Android CI.

Single source of truth: Catbird/sibling-repos.lock.json.
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

CATBIRD_DIR = Path(__file__).resolve().parents[1]
LOCKFILE = CATBIRD_DIR / "sibling-repos.lock.json"
SHA_RE = re.compile(r"^[0-9a-f]{40}$")
REPO_RE = re.compile(r"^[A-Za-z0-9_.-]+/[A-Za-z0-9_.+-]+$")


def require(condition: bool, message: str) -> None:
    if not condition:
        raise ValueError(message)


def load_lockfile(lockfile: Path = LOCKFILE) -> dict:
    require(lockfile.is_file(), f"Missing sibling lockfile: {lockfile}")
    data = json.loads(lockfile.read_text(encoding="utf-8"))
    require(data.get("schemaVersion") == 1, f"Unsupported schemaVersion in {lockfile}")
    repos = data.get("repositories")
    require(isinstance(repos, dict) and repos, f"Missing repositories map in {lockfile}")
    for name, entry in repos.items():
        require(isinstance(entry, dict), f"Malformed entry for {name}")
        repo = entry.get("repository", "")
        rev = entry.get("revision", "")
        require(bool(REPO_RE.fullmatch(repo)), f"Invalid repository '{repo}' for {name}")
        require(bool(SHA_RE.fullmatch(rev)), f"Full 40-char SHA required for {name}, got '{rev}'")
    return data


def output_key(name: str) -> str:
    return re.sub(r"[^a-z0-9]+", "_", name.lower()).strip("_")


def cmd_manifest(args: argparse.Namespace) -> int:
    data = load_lockfile(args.lockfile)
    for name, entry in data["repositories"].items():
        key = output_key(name)
        print(f"{key}_revision={entry['revision']}")
        print(f"{key}_repository={entry['repository']}")
    for tool, version in data.get("toolchains", {}).items():
        key = output_key(tool)
        print(f"toolchain_{key}={version}")
    return 0


def git_rev_parse(repo_dir: Path) -> str:
    return subprocess.check_output(
        ["git", "-C", str(repo_dir), "rev-parse", "HEAD"],
        text=True,
    ).strip()


def cmd_checkouts(args: argparse.Namespace) -> int:
    data = load_lockfile(args.lockfile)
    repos = data["repositories"]
    selected = (
        [name.strip() for name in args.only.split(",") if name.strip()]
        if args.only
        else [name for name, entry in repos.items() if not entry.get("optionalInStandaloneCi")]
    )
    unknown = [name for name in selected if name not in repos]
    require(not unknown, f"Unknown repository names requested: {unknown}")

    workspace_root = args.workspace_root.resolve()
    failures: list[str] = []
    warnings: list[str] = []

    for name in selected:
        entry = repos[name]
        checkout_dir = workspace_root / name
        if not checkout_dir.is_dir():
            failures.append(f"Missing sibling checkout: {checkout_dir}")
            continue
        try:
            actual_rev = git_rev_parse(checkout_dir)
        except (subprocess.CalledProcessError, OSError) as exc:
            failures.append(f"Unable to read git HEAD for {name} at {checkout_dir}: {exc}")
            continue

        expected_rev = entry["revision"]
        if actual_rev != expected_rev:
            msg = f"{name} revision drift: expected {expected_rev}, found {actual_rev}"
            if args.strict:
                failures.append(msg)
            else:
                warnings.append(msg)

    for warning in warnings:
        print(f"verify-ci-dependencies: WARNING: {warning}", file=sys.stderr)
    if failures:
        for failure in failures:
            print(f"verify-ci-dependencies: ERROR: {failure}", file=sys.stderr)
        return 1

    print(
        f"verify-ci-dependencies: verified {len(selected)} sibling checkout(s) "
        f"(strict={args.strict})"
    )
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--lockfile", type=Path, default=LOCKFILE)
    sub = parser.add_subparsers(dest="command", required=True)

    sub.add_parser("manifest", help="Emit key=value pins for GitHub Actions GITHUB_OUTPUT")

    checkouts = sub.add_parser("checkouts", help="Verify sibling checkouts against the lockfile")
    checkouts.add_argument(
        "--workspace-root",
        type=Path,
        default=CATBIRD_DIR.parent.parent,
        help="Parent directory containing sibling repositories",
    )
    checkouts.add_argument(
        "--only",
        default="",
        help="Comma-separated subset of repository keys to verify",
    )
    checkouts.add_argument(
        "--strict",
        action="store_true",
        help="Fail with non-zero exit code if any sibling HEAD differs from the lockfile SHA",
    )

    args = parser.parse_args(argv)
    try:
        if args.command == "manifest":
            return cmd_manifest(args)
        return cmd_checkouts(args)
    except ValueError as exc:
        print(f"verify-ci-dependencies: ERROR: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
