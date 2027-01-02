#!/usr/bin/env python3
"""Keep machine-specific paths out of the tracked native build receipts.

catbird-mls/scripts/native-artifact-manifest.py records where it found each
input under the receipt's ``diagnostics`` key, as absolute paths. Those paths
are not part of the hashed receipt identity (``inputs`` / ``inputs_sha256`` and
``postprocessing.parent_content_sha256`` all exclude ``diagnostics``), but they
leak the builder's home directory and scratch checkout names into a tracked,
published file.

``relativize`` rewrites every diagnostics path after regenerate.sh has written
the receipts:

* a path inside the workspace root (the directory holding ``android/`` and the
  sibling ``catbird-mls/``, ``catbird-atproto/`` and ``labyrinth/`` checkouts)
  becomes a POSIX path relative to that root, e.g. ``catbird-mls/Cargo.toml``;
* a path inside the Android SDK becomes ``<android-sdk>/<relative path>``;
* anything else is an error: the receipt is left untouched and the run fails.

``check`` fails closed when a receipt still carries an absolute path, a home
directory, or a retired scratch checkout name anywhere in the file. With
``--verify``, it also expands the recorded pipeline inputs back to real paths
and runs ``native-artifact-manifest.py verify-android`` with them, so the
tracked bundle can be verified without the absolute paths the generator would
otherwise read from ``diagnostics``. With ``--sources``, it checks the recorded
SDK revision and path-package files offline before a native build is available.
"""

import argparse
import hashlib
import json
import os
import re
import subprocess
import sys
from pathlib import Path

SDK_TOKEN = "<android-sdk>"
RECEIPTS = ("native-build-manifest.json", "native-packaged-manifest.json")
# Scratch checkouts that once fed these receipts. A receipt naming any of them
# was built from something other than the canonical sibling checkouts.
FORBIDDEN = re.compile(
    r"/Users/|/home/|^~|dec1-w\d|wave1-|y9b-|catbird-mls-android-build"
)


def default_sdk_root():
    for name in ("ANDROID_SDK_ROOT", "ANDROID_HOME"):
        value = os.environ.get(name)
        if value:
            return Path(value)
    return Path.home() / "Library" / "Android" / "sdk"


def _inside(path, root):
    for candidate_path, candidate_root in (
        (os.path.abspath(path), os.path.abspath(root)),
        (os.path.realpath(path), os.path.realpath(root)),
    ):
        try:
            return Path(candidate_path).relative_to(candidate_root)
        except ValueError:
            continue
    return None


def portable_path(raw, workspace_root, sdk_root):
    if not os.path.isabs(raw):
        if FORBIDDEN.search(raw):
            raise ValueError(f"receipt path names a forbidden location: {raw}")
        return raw
    relative = _inside(raw, workspace_root)
    if relative is not None:
        return relative.as_posix()
    relative = _inside(raw, sdk_root)
    if relative is not None:
        return f"{SDK_TOKEN}/{relative.as_posix()}"
    raise ValueError(
        f"receipt path is outside the workspace root and the Android SDK: {raw}"
    )


def _rewrite(value, workspace_root, sdk_root):
    if isinstance(value, dict):
        return {k: _rewrite(v, workspace_root, sdk_root) for k, v in value.items()}
    if isinstance(value, list):
        return [_rewrite(v, workspace_root, sdk_root) for v in value]
    if isinstance(value, str) and (os.path.isabs(value) or "/" in value):
        return portable_path(value, workspace_root, sdk_root)
    return value


def relativize_receipt(receipt, workspace_root, sdk_root):
    """Return a copy of ``receipt`` whose diagnostics hold only portable paths."""
    result = dict(receipt)
    diagnostics = receipt.get("diagnostics")
    if diagnostics is None:
        return result
    rewritten = _rewrite(diagnostics, workspace_root, sdk_root)
    rewritten["path_base"] = (
        "paths are relative to the workspace root that holds android/ and "
        f"catbird-mls/; {SDK_TOKEN} is the Android SDK root"
    )
    result["diagnostics"] = rewritten
    return result


def forbidden_strings(value, where="$"):
    """Yield (json path, string) for every absolute or retired-checkout string."""
    if isinstance(value, dict):
        for key, item in value.items():
            yield from forbidden_strings(key, f"{where}.<key>")
            yield from forbidden_strings(item, f"{where}.{key}")
    elif isinstance(value, list):
        for index, item in enumerate(value):
            yield from forbidden_strings(item, f"{where}[{index}]")
    elif isinstance(value, str) and (value.startswith("/") or FORBIDDEN.search(value)):
        yield where, value


def expand_path(portable, workspace_root, sdk_root):
    if portable.startswith(SDK_TOKEN + "/"):
        return Path(sdk_root) / portable[len(SDK_TOKEN) + 1:]
    if os.path.isabs(portable):
        raise ValueError(f"receipt path is absolute: {portable}")
    return Path(workspace_root) / portable


def digest_json(value):
    # Same canonical form as native-artifact-manifest.py digest_json.
    encoded = json.dumps(value, sort_keys=True, separators=(",", ":")).encode()
    return hashlib.sha256(encoded).hexdigest()


def write_json(path, value):
    # Same serialisation as native-artifact-manifest.py write_json.
    Path(path).write_text(json.dumps(value, indent=2, sort_keys=True) + "\n")


def cmd_relativize(args):
    loaded = {}
    for path in args.manifests:
        receipt = json.loads(Path(path).read_text())
        loaded[path] = relativize_receipt(receipt, args.workspace_root, args.sdk_root)
    # Write only after every receipt rewrote cleanly.
    for path, receipt in loaded.items():
        write_json(path, receipt)
        print(f"manifest_paths: relativized {path}")


def check_sources(build, packaged, module_dir, workspace_root):
    """Check recorded path dependencies without invoking Cargo or requiring JNI binaries."""
    if any(receipt.get("schema") != 2 or receipt.get("kind") != "android" for receipt in (build, packaged)):
        raise ValueError("expected schema 2 Android receipts")
    inputs = packaged["inputs"]
    if inputs != build["inputs"] or digest_json(inputs) != packaged["inputs_sha256"]:
        raise ValueError("invalid or inconsistent native input digests")
    paths = packaged["diagnostics"]["path_package_manifests"]
    if paths != build["diagnostics"]["path_package_manifests"]:
        raise ValueError("receipts disagree on path package locations")
    packages = inputs["path_packages"]
    names = [f"path#{p['name']}@{p['version']}" for p in packages]
    expected = {key for key in inputs["resolved_features"] if key.startswith("path#")}
    if not names or len(set(names)) != len(names) or set(names) != set(paths) or set(names) != expected:
        raise ValueError("incomplete or ambiguous path package list")
    if [paths[name] for name in names if name.startswith("path#catbird_mls@")] != ["catbird-mls/Cargo.toml"]:
        raise ValueError("expected the SDK package at catbird-mls/Cargo.toml")

    lock = json.loads((module_dir.parent / "sibling-repos.lock.json").read_text())["repositories"]
    issues = []
    pin = lock["catbird-mls"]["revision"]
    if not re.fullmatch(r"[0-9a-f]{40}", pin):
        raise ValueError("catbird-mls lock requires an exact revision")
    if inputs["native_source_revision"] != pin:
        issues.append(f"catbird-mls source {inputs['native_source_revision']} differs from lock {pin}")
    checked = matched = 0
    for name, package in zip(names, packages, strict=True):
        manifest = Path(paths[name])
        if (manifest.is_absolute() or ".." in manifest.parts or len(manifest.parts) < 2
                or manifest.name != "Cargo.toml" or manifest.parts[0] not in lock):
            raise ValueError(f"{name} must identify a sibling Cargo.toml")
        root = (workspace_root / manifest.parts[0]).resolve()
        directory = workspace_root / manifest.parent
        if "Cargo.toml" not in package["files"]:
            raise ValueError(f"{name} has no Cargo.toml digest")
        changed = []
        for relative, digest in package["files"].items():
            # Inherited workspace inputs can be ../Cargo.lock, but stay in the same sibling.
            path = (directory / relative).resolve()
            if Path(relative).is_absolute() or not path.is_relative_to(root):
                raise ValueError(f"{name} input outside sibling: {relative}")
            checked += 1
            if not path.is_file():
                changed.append(f"missing {relative}")
            elif hashlib.sha256(path.read_bytes()).hexdigest() != digest:
                changed.append(f"changed {relative}")
            else:
                matched += 1
        if changed:
            issues.append(f"{name} ({len(changed)} mismatches): {', '.join(changed[:3])}")
    print(f"manifest_paths: {matched}/{checked} recorded path package inputs match")
    if issues:
        raise ValueError("\n".join(issues))


def cmd_check(args):
    failures = []
    for path in args.manifests:
        receipt = json.loads(Path(path).read_text())
        for where, value in forbidden_strings(receipt):
            failures.append(f"{path}: {where} = {value}")
    if failures:
        for line in failures:
            print(f"manifest_paths: non-portable path: {line}", file=sys.stderr)
        raise SystemExit(1)
    print(f"manifest_paths: {len(args.manifests)} receipt(s) hold only portable paths")
    if not (args.verify or args.sources):
        return
    module_dir = Path(args.module_dir)
    catbird_mls = Path(args.workspace_root) / "catbird-mls"
    generator = catbird_mls / "scripts" / "native-artifact-manifest.py"
    build_path = module_dir / RECEIPTS[0]
    packaged_path = module_dir / RECEIPTS[1]
    # The build receipt describes the unstripped outputs, so only the packaged
    # receipt can be checked against the files on disk. The build receipt is
    # checked through the link the packaged receipt carries to it.
    build = json.loads(build_path.read_text())
    packaged = json.loads(packaged_path.read_text())
    parent = {k: v for k, v in build.items() if k not in {"diagnostics", "postprocessing"}}
    if packaged.get("postprocessing", {}).get("parent_content_sha256") != digest_json(parent):
        raise SystemExit("manifest_paths: packaged receipt does not link to this build receipt")
    if packaged.get("inputs_sha256") != build.get("inputs_sha256"):
        raise SystemExit("manifest_paths: build and packaged receipts disagree on inputs")
    print("manifest_paths: packaged receipt links to the build receipt")
    if args.sources:
        try:
            check_sources(build, packaged, module_dir, Path(args.workspace_root))
        except (AttributeError, KeyError, TypeError) as error:
            raise ValueError(f"malformed source receipt or sibling lock: {error}") from error
    if not args.verify:
        return
    for path in [packaged_path]:
        receipt = packaged
        recorded = receipt.get("diagnostics", {}).get("extra_pipeline_inputs", {})
        labels = receipt.get("inputs", {}).get("extra_pipeline_inputs", {})
        if set(recorded) != set(labels):
            raise SystemExit(f"manifest_paths: {path}: diagnostics and inputs disagree on pipeline inputs")
        extra = []
        for label in sorted(labels):
            if label.startswith("android-module/"):
                current = module_dir / label.removeprefix("android-module/")
            else:
                current = expand_path(recorded[label], args.workspace_root, args.sdk_root)
            extra += ["--extra-input", f"{label}={current}"]
        subprocess.run(
            [sys.executable, str(generator), "verify-android", "--manifest", str(path),
             "--root", str(module_dir), "--require-complete", *extra],
            cwd=catbird_mls, check=True,
        )
        print(f"manifest_paths: verify-android passed for {path}")


def main():
    module_dir = Path(__file__).resolve().parent
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--workspace-root", default=str(module_dir.parent.parent.parent))
    parser.add_argument("--sdk-root", default=str(default_sdk_root()))
    parser.add_argument("--module-dir", default=str(module_dir))
    sub = parser.add_subparsers(dest="command", required=True)
    relativize = sub.add_parser("relativize")
    relativize.add_argument("manifests", nargs="*")
    check = sub.add_parser("check")
    check.add_argument("--verify", action="store_true")
    check.add_argument("--sources", action="store_true",
                       help="Compare the SDK pin and recorded path package files offline")
    check.add_argument("manifests", nargs="*")
    args = parser.parse_args()
    if args.command == "check" and args.sources and args.manifests:
        parser.error("--sources checks the receipt pair in --module-dir, not individual manifests")
    if not args.manifests:
        base = Path(args.module_dir) if args.command == "check" else module_dir
        args.manifests = [str(base / name) for name in RECEIPTS]
    try:
        if args.command == "relativize":
            cmd_relativize(args)
        else:
            cmd_check(args)
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        print(f"manifest_paths: {error}", file=sys.stderr)
        raise SystemExit(1) from error


if __name__ == "__main__":
    main()
