"""Exercise the opt-in offline source check with no SDK, Cargo, binaries or network."""

import hashlib
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from manifest_paths import RECEIPTS, digest_json

SCRIPT = Path(__file__).with_name("manifest_paths.py")


class ManifestSourcesTest(unittest.TestCase):
    def setUp(self):
        scratch = tempfile.TemporaryDirectory()
        self.addCleanup(scratch.cleanup)
        self.root = Path(scratch.name).resolve()
        self.module = self.root / "android/Catbird/mlsffi"
        self.module.mkdir(parents=True)
        pins = {"catbird-mls": {"revision": "a" * 40}, "labyrinth": {"revision": "b" * 40}}
        (self.module.parent / "sibling-repos.lock.json").write_text(json.dumps({"repositories": pins}))
        self.inputs = {"native_source_revision": "a" * 40, "resolved_features": {}, "path_packages": []}
        self.paths = {}
        for name, directory in [("catbird_mls", "catbird-mls"), ("labyrinth-protocol", "labyrinth/protocol")]:
            package = self.root / directory
            package.mkdir(parents=True)
            key = f"path#{name}@0.1.0"
            self.paths[key] = f"{directory}/Cargo.toml"
            self.inputs["resolved_features"][key] = []
            files = {}
            for relative in ["Cargo.toml", "../Cargo.lock" if name == "labyrinth-protocol" else "Cargo.lock"]:
                path = package / relative
                path.write_text(name)
                files[relative] = hashlib.sha256(path.read_bytes()).hexdigest()
            self.inputs["path_packages"].append({"name": name, "version": "0.1.0", "files": files})

    def run_check(self, *flags, inputs_digest=None):
        build = {"schema": 2, "kind": "android", "inputs": self.inputs,
                 "inputs_sha256": inputs_digest or digest_json(self.inputs)}
        parent = digest_json(build)
        build["diagnostics"] = {"path_package_manifests": self.paths}
        packaged = {**build, "postprocessing": {"parent_content_sha256": parent}}
        for name, receipt in zip(RECEIPTS, (build, packaged), strict=True):
            (self.module / name).write_text(json.dumps(receipt))
        return subprocess.run(
            [sys.executable, str(SCRIPT), "--workspace-root", str(self.root),
             "--module-dir", str(self.module), "check", *flags],
            capture_output=True, text=True, check=False,
        )

    def test_matches_inherited_workspace_lock_without_native_tools(self):
        result = self.run_check("--sources")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("4/4", result.stdout)

    def test_stale_sibling_reported_even_with_exact_sdk_pin(self):
        (self.root / "labyrinth/Cargo.lock").write_text("different dependency")
        (self.root / "labyrinth/protocol/Cargo.toml").rename(self.root / "moved.toml")
        self.assertEqual(self.run_check().returncode, 0)
        result = self.run_check("--sources")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("2/4", result.stdout)
        self.assertIn("changed ../Cargo.lock", result.stderr)
        self.assertIn("missing Cargo.toml", result.stderr)

    def test_rejects_source_revision_drift_even_if_files_match(self):
        self.inputs["native_source_revision"] = "c" * 40
        result = self.run_check("--sources")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("differs from lock", result.stderr)

    def test_rejects_stale_inputs_digest_even_if_receipts_agree(self):
        result = self.run_check("--sources", inputs_digest="0" * 64)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("invalid or inconsistent native input digests", result.stderr)

    def test_rejects_malformed_receipt(self):
        self.inputs.pop("path_packages")
        result = self.run_check("--sources")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("malformed source receipt", result.stderr)
        self.assertNotIn("Traceback", result.stderr)

    def test_requires_every_resolved_path_package(self):
        self.inputs["path_packages"].pop()
        result = self.run_check("--sources")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("incomplete or ambiguous", result.stderr)

    def test_inherited_file_must_stay_inside_sibling(self):
        self.inputs["path_packages"][1]["files"]["../../catbird-mls/Cargo.lock"] = "d" * 64
        result = self.run_check("--sources")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("outside sibling", result.stderr)

    def test_symlink_to_another_sibling_is_outside_the_package(self):
        (self.root / "labyrinth/protocol/link").symlink_to(self.root / "catbird-mls/Cargo.lock")
        self.inputs["path_packages"][1]["files"]["link"] = "e" * 64
        result = self.run_check("--sources")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("outside sibling", result.stderr)
