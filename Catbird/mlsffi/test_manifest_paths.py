#!/usr/bin/env python3
"""Tests for the receipt path portability pass (manifest_paths.py)."""

import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
from manifest_paths import (
    expand_path,
    forbidden_strings,
    relativize_receipt,
)

SCRIPT = Path(__file__).with_name("manifest_paths.py")


def receipt(workspace, sdk):
    return {
        "inputs": {"native_source_revision": "a" * 40},
        "inputs_sha256": "b" * 64,
        "diagnostics": {
            "native_source_root": f"{workspace}/catbird-mls",
            "path_package_manifests": {
                "path#catbird_mls@0.1.0": f"{workspace}/catbird-mls/Cargo.toml",
                "path#labyrinth@0.1.0": f"{workspace}/labyrinth/Cargo.toml",
            },
            "extra_pipeline_inputs": {
                "android-module/regenerate.sh": f"{workspace}/android/Catbird/mlsffi/regenerate.sh",
                "android-ndk/clang": f"{sdk}/ndk/30.0/toolchains/bin/clang-21",
            },
            "postprocess_tool": f"{sdk}/ndk/30.0/toolchains/bin/llvm-objcopy",
            "vcs": "jj",
        },
    }


class ManifestPathsTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        base = Path(self.tmp.name).resolve()
        self.workspace = base / "ws"
        self.sdk = base / "sdk"
        self.workspace.mkdir()
        self.sdk.mkdir()

    def tearDown(self):
        self.tmp.cleanup()

    def test_relativize_rewrites_only_diagnostics(self):
        original = receipt(self.workspace, self.sdk)
        result = relativize_receipt(original, self.workspace, self.sdk)
        diagnostics = result["diagnostics"]
        self.assertEqual(diagnostics["native_source_root"], "catbird-mls")
        self.assertEqual(
            diagnostics["path_package_manifests"]["path#labyrinth@0.1.0"],
            "labyrinth/Cargo.toml",
        )
        self.assertEqual(
            diagnostics["extra_pipeline_inputs"]["android-module/regenerate.sh"],
            "android/Catbird/mlsffi/regenerate.sh",
        )
        self.assertEqual(
            diagnostics["extra_pipeline_inputs"]["android-ndk/clang"],
            "<android-sdk>/ndk/30.0/toolchains/bin/clang-21",
        )
        self.assertEqual(
            diagnostics["postprocess_tool"],
            "<android-sdk>/ndk/30.0/toolchains/bin/llvm-objcopy",
        )
        self.assertEqual(diagnostics["vcs"], "jj")
        self.assertEqual(result["inputs"], original["inputs"])
        self.assertEqual(result["inputs_sha256"], original["inputs_sha256"])
        self.assertEqual(list(forbidden_strings(result)), [])

    def test_path_outside_workspace_and_sdk_fails(self):
        original = receipt(self.workspace, self.sdk)
        original["diagnostics"]["native_source_root"] = "/opt/elsewhere/catbird-mls"
        with self.assertRaisesRegex(ValueError, "outside the workspace root"):
            relativize_receipt(original, self.workspace, self.sdk)

    def test_retired_checkout_inside_workspace_is_flagged(self):
        original = receipt(self.workspace, self.sdk)
        original["diagnostics"]["native_source_root"] = f"{self.workspace}/catbird-mls-android-build"
        result = relativize_receipt(original, self.workspace, self.sdk)
        hits = list(forbidden_strings(result))
        self.assertEqual(hits, [("$.diagnostics.native_source_root", "catbird-mls-android-build")])

    def test_check_detects_absolute_and_retired_paths(self):
        for bad in ("/Users/someone/x", "y9b-labyrinth/Cargo.toml", "../dec1-w0/wave1-catbird-atproto"):
            hits = list(forbidden_strings({"diagnostics": {"p": bad}}))
            self.assertEqual(len(hits), 1, bad)

    def test_expand_round_trip(self):
        self.assertEqual(
            expand_path("<android-sdk>/ndk/30.0/bin/clang", self.workspace, self.sdk),
            self.sdk / "ndk/30.0/bin/clang",
        )
        self.assertEqual(
            expand_path("catbird-mls/Cargo.toml", self.workspace, self.sdk),
            self.workspace / "catbird-mls/Cargo.toml",
        )
        with self.assertRaises(ValueError):
            expand_path("/abs/path", self.workspace, self.sdk)

    def test_cli_relativize_then_check(self):
        path = self.workspace / "native-build-manifest.json"
        path.write_text(json.dumps(receipt(self.workspace, self.sdk)))
        common = [sys.executable, str(SCRIPT), "--workspace-root", str(self.workspace),
                  "--sdk-root", str(self.sdk)]
        before = subprocess.run([*common, "check", str(path)], capture_output=True, text=True, check=False)
        self.assertEqual(before.returncode, 1)
        subprocess.run([*common, "relativize", str(path)], check=True, capture_output=True)
        after = subprocess.run([*common, "check", str(path)], capture_output=True, text=True, check=False)
        self.assertEqual(after.returncode, 0, after.stderr)

    def test_cli_relativize_leaves_file_untouched_on_error(self):
        path = self.workspace / "native-build-manifest.json"
        bad = receipt(self.workspace, self.sdk)
        bad["diagnostics"]["native_source_root"] = "/opt/elsewhere"
        text = json.dumps(bad)
        path.write_text(text)
        run = subprocess.run(
            [sys.executable, str(SCRIPT), "--workspace-root", str(self.workspace),
             "--sdk-root", str(self.sdk), "relativize", str(path)],
            capture_output=True, text=True, check=False,
        )
        self.assertEqual(run.returncode, 1)
        self.assertEqual(path.read_text(), text)

    def test_symlinked_sibling_checkout_stays_relative_to_workspace_root(self):
        external_sibling = Path(self.tmp.name).resolve() / "shared-labyrinth"
        external_sibling.mkdir()
        (external_sibling / "Cargo.toml").write_text("[package]\nname = \"labyrinth\"\n")
        (self.workspace / "labyrinth").symlink_to(external_sibling)
        original = receipt(self.workspace, self.sdk)
        result = relativize_receipt(original, self.workspace, self.sdk)
        self.assertEqual(
            result["diagnostics"]["path_package_manifests"]["path#labyrinth@0.1.0"],
            "labyrinth/Cargo.toml",
        )
        self.assertEqual(list(forbidden_strings(result)), [])


if __name__ == "__main__":
    unittest.main()
