#!/usr/bin/env python3
"""Copy a guarded local gateway fixture into the isolated Android app's private files.

Build with -PcatbirdRequestFixture=true and .requestst10 first. This never changes
OS trust, clears app data, or prints sessions. The gateway must already be live.
"""
import argparse
import json
import os
from pathlib import Path
import re
import shlex
import subprocess

PACKAGE_DEFAULT = "blue.catbird.debug"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--package", default=PACKAGE_DEFAULT)
    parser.add_argument("--manifest", type=Path, required=True)
    parser.add_argument("--adb", default=str(Path.home() / "Library/Android/sdk/platform-tools/adb"))
    parser.add_argument("--serial", default="emulator-5554")
    args = parser.parse_args()
    if os.environ.get("FINAL_APK_PATH"):
        assert args.serial.startswith("emulator-") and args.serial != "emulator-5554", \
            "Final runtime fixture must target an explicitly selected dedicated emulator"
    package = args.package
    manifest_path = args.manifest.resolve(strict=True)
    manifest = json.loads(manifest_path.read_text())
    assert manifest["fixtureOnly"] is True
    assert re.fullmatch(r"https://gateway-[a-z0-9-]+\.request-fixture\.catbird\.blue", manifest["origin"])
    sessions_path = manifest_path.parent / "sessions.json"
    assert sessions_path.stat().st_mode & 0o077 == 0, "Sessions must remain owner-only"
    sessions = json.loads(sessions_path.read_text())
    dids = {row["did"] for row in manifest["accounts"]}
    assert len(dids) >= 2 and all(did.startswith("did:web:") and did.endswith(".request-fixture.catbird.blue") for did in dids)
    assert {row["did"] for row in sessions["accounts"]} == dids
    for host, target in manifest["hosts"].items():
        assert host.endswith(".request-fixture.catbird.blue") or host in ("chat.catbird.blue", "public.api.bsky.app")
        assert re.fullmatch(r"127\.0\.0\.1:[0-9]{1,5}", target)
    config = {"manifest": manifest, "caPem": Path(manifest["caPem"]).read_text(), "connectAddress": "10.0.2.2"}
    adb = [args.adb, "-s", args.serial]
    subprocess.run(adb + ["shell", "am", "force-stop", package], check=True, stdout=subprocess.DEVNULL)
    subprocess.run(adb + ["shell", "run-as", package, "mkdir", "-p", "files/request-fixture"], check=True)
    subprocess.run(adb + ["shell", "run-as", package, "chmod", "700", "files/request-fixture"], check=True)
    for name, value in (("transport.json", config), ("sessions.json", sessions)):
        command = "umask 077; cat > " + shlex.quote("files/request-fixture/" + name) + "; chmod 600 " + shlex.quote("files/request-fixture/" + name)
        subprocess.run(adb + ["shell", "run-as " + package + " sh -c " + shlex.quote(command)],
                       input=json.dumps(value).encode(), check=True, stdout=subprocess.DEVNULL)
    print(f"Installed private fixture configuration into {package} on {args.serial}; no OS trust changes.")


if __name__ == "__main__":
    main()
