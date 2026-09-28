#!/usr/bin/env python3
"""Build and install a Kotlin/JNI pair from one captured Rust workspace.

The legacy generator runs in a fresh staging module. Installation only happens
after source fingerprints remain stable and all four native libraries exist.
Replaced generated directories are retained for recovery, never deleted.
"""
import argparse
import datetime
import hashlib
import json
from pathlib import Path
import os
import shutil
import subprocess
import tempfile


def digest(path):
    h = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            h.update(block)
    return h.hexdigest()


def output(command, cwd):
    return subprocess.check_output(command, cwd=cwd, text=True).strip()


def source_identity(path):
    files = output(["jj", "file", "list", "-r", "@"], path).splitlines()
    hashes = {name: digest(path / name) for name in files if (path / name).is_file()}
    encoded = json.dumps(hashes, sort_keys=True, separators=(",", ":")).encode()
    return {
        "commit": output(["jj", "log", "--no-graph", "-r", "@", "-T", "commit_id"], path),
        "sha256": hashlib.sha256(encoded).hexdigest(),
        "files": hashes,
    }


def verify(module):
    manifest = json.loads((module / "request-bindings-manifest.json").read_text())
    required = {f"src/main/jniLibs/{abi}/libcatbird_mls.so" for abi in (
        "arm64-v8a", "armeabi-v7a", "x86", "x86_64")}
    required.add("src/main/kotlin/blue/catbird/mls/catbird_mls.kt")
    required.add("src/generated/kotlin/blue/catbird/mls/CatbirdMlsContractVersion.kt")
    if set(manifest["artifacts"]) != required:
        raise RuntimeError("Incomplete or unexpected Kotlin/JNI artifact set")
    for name, expected in manifest["artifacts"].items():
        path = module / name
        if path.stat().st_size != expected["bytes"] or digest(path) != expected["sha256"]:
            raise RuntimeError(f"Generated artifact identity mismatch: {name}")
    return manifest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--rust", type=Path)
    parser.add_argument("--verify", action="store_true")
    args = parser.parse_args()
    module = Path(__file__).resolve().parent
    if args.verify:
        verify(module)
        print("Pinned Kotlin/JNI artifact identity verified")
        return
    if args.rust is None:
        parser.error("--rust must name an isolated captured catbird-mls workspace")
    rust = args.rust.resolve()
    atproto = rust.parent / "catbird-atproto"
    before = {"catbird-mls": source_identity(rust), "catbird-atproto": source_identity(atproto)}
    staging = Path(tempfile.mkdtemp(prefix="catbird-android-request-bindings-"))
    (staging / "inputs-before.json").write_text(json.dumps(before, indent=2) + "\n")
    staged_module = staging / "mlsffi"
    staged_module.mkdir()
    generators = {}
    for name in ("regenerate.sh", "emit-contract-version.sh", "patch_clean_chat_bindings.py", "regenerate-pinned.py", "generate-callback-delegates.py"):
        shutil.copy2(module / name, staged_module / name)
        generators[name] = digest(module / name)
    env = dict(os.environ, CATBIRD_MLS_DIR=str(rust), CMAKE_POLICY_VERSION_MINIMUM="3.5")
    print(f"Retained generation staging directory: {staging}", flush=True)
    subprocess.run([str(staged_module / "regenerate.sh"), "--output-dir", str(staging / "build")],
                   env=env, check=True)
    after = {"catbird-mls": source_identity(rust), "catbird-atproto": source_identity(atproto)}
    (staging / "inputs-after.json").write_text(json.dumps(after, indent=2) + "\n")
    if before != after:
        raise RuntimeError(f"Rust inputs changed during generation; artifacts retained at {staging}")
    for name, expected in generators.items():
        if digest(module / name) != expected:
            raise RuntimeError("Generator changed during build; refusing installation")
    artifacts = {}
    for base in ("src/main/kotlin", "src/main/jniLibs", "src/generated/kotlin"):
        for path in sorted((staged_module / base).rglob("*")):
            if path.is_file():
                artifacts[str(path.relative_to(staged_module))] = {
                    "sha256": digest(path), "bytes": path.stat().st_size}
    manifest = {
        "format": 1, "qualification": "unreviewed-candidate",
        "createdAt": datetime.datetime.now(datetime.timezone.utc).isoformat(),
        "inputs": before, "generators": generators, "artifacts": artifacts,
        "sourceOrigins": json.loads((rust.parent / "capture-manifest.json").read_text()) if (rust.parent / "capture-manifest.json").exists() else None,
        "rustc": output(["rustc", "--version"], rust),
        "cargo": output(["cargo", "--version"], rust),
        "features": "default", "profile": "release",
        "targets": ["aarch64-linux-android", "armv7-linux-androideabi", "i686-linux-android", "x86_64-linux-android"],
        "staging": str(staging),
    }
    (staged_module / "request-bindings-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n")
    verify(staged_module)
    archive = module / "_trash" / staging.name
    for name in ("src/main/kotlin", "src/main/jniLibs", "src/generated/kotlin", "request-bindings-manifest.json"):
        target = module / name
        if target.exists():
            retained = archive / name
            retained.parent.mkdir(parents=True, exist_ok=True)
            shutil.move(str(target), str(retained))
        target.parent.mkdir(parents=True, exist_ok=True)
        source = staged_module / name
        if source.is_dir():
            shutil.copytree(source, target)
        else:
            shutil.copy2(source, target)
    verify(module)
    subprocess.run(["python3", str(module / "generate-callback-delegates.py")], check=True)
    print(f"Installed coherent Kotlin/JNI candidate; prior artifacts retained at {archive}")


if __name__ == "__main__":
    main()
