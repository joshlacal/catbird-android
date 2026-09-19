#!/usr/bin/env python3
"""Capture exact source trees in existing, dedicated jj build workspaces.

Root-parented copies cannot follow mutable ancestors when another source lane
seals work. This affects only explicitly supplied build workspaces, never the
source working copies. Compiler outputs in ignored target directories survive.
"""
import argparse
import datetime
import hashlib
import json
from pathlib import Path
import re
import subprocess


def run(path, *args):
    return subprocess.check_output(["jj", "--config", "snapshot.auto-track=none()", *args], cwd=path, text=True).strip()


def capture(path, revision):
    if not re.fullmatch(r"[0-9a-f]{40}", revision):
        raise ValueError("An exact 40-character source commit is required")
    if ".builds" not in path.parts:
        raise ValueError("Only a dedicated .builds workspace can be rewritten")
    resolved = run(path, "log", "--no-graph", "-r", revision, "-T", "commit_id")
    if resolved != revision:
        raise ValueError("Source revision did not resolve exactly")
    previous = run(path, "log", "--no-graph", "-r", "@", "-T", "commit_id")
    run(path, "new", "-r", "root()")
    run(path, "restore", "--from", revision)
    run(path, "describe", "-m", f"build-only: Capture exact Android request source tree {revision}")
    # The seal/new pair is intentionally adjacent, before any further inspection.
    run(path, "new")
    sealed = run(path, "log", "--no-graph", "-r", "@-", "-T", "commit_id")
    workspace = run(path, "log", "--no-graph", "-r", "@", "-T", "commit_id")
    paths = run(path, "file", "list", "-r", "@").splitlines()
    hashes = {name: hashlib.sha256((path / name).read_bytes()).hexdigest()
              for name in paths if (path / name).is_file()}
    return {"originCommit": revision, "priorBuildWorkspaceCommit": previous,
            "rootParentedCaptureCommit": sealed, "buildWorkspaceCommit": workspace,
            "filesSha256": hashlib.sha256(json.dumps(hashes, sort_keys=True,
                separators=(",", ":")).encode()).hexdigest(), "files": hashes}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--build-root", type=Path, required=True)
    parser.add_argument("--core-revision", required=True)
    parser.add_argument("--atproto-revision", required=True)
    args = parser.parse_args()
    root = args.build_root.resolve()
    result = {"createdAt": datetime.datetime.now(datetime.timezone.utc).isoformat(),
              "qualification": "unreviewed-candidate", "inputs": {}}
    for name, revision in (("catbird-mls", args.core_revision), ("catbird-atproto", args.atproto_revision)):
        result["inputs"][name] = capture(root / name, revision)
    manifest = root / "capture-manifest.json"
    if manifest.exists():
        previous = root / ("capture-manifest-retained-" + hashlib.sha256(manifest.read_bytes()).hexdigest() + ".json")
        manifest.rename(previous)
    manifest.write_text(json.dumps(result, indent=2) + "\n")
    print(manifest)


if __name__ == "__main__":
    main()
