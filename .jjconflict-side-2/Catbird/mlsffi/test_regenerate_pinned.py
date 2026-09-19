#!/usr/bin/env python3
"""Offline artifact boundary tests; synthetic files cannot qualify native code."""
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

spec = importlib.util.spec_from_file_location("pinned", Path(__file__).with_name("regenerate-pinned.py"))
pinned = importlib.util.module_from_spec(spec)
spec.loader.exec_module(pinned)


class ArtifactBoundaryTest(unittest.TestCase):
    def fixture(self):
        # Retain synthetic fixtures in the system temp area for failure inspection.
        module = Path(tempfile.mkdtemp(prefix="catbird-t10-manifest-test-"))
        files = [f"src/main/jniLibs/{abi}/libcatbird_mls.so" for abi in ("arm64-v8a", "armeabi-v7a", "x86", "x86_64")]
        files += ["src/main/kotlin/blue/catbird/mls/catbird_mls.kt", "src/generated/kotlin/blue/catbird/mls/CatbirdMlsContractVersion.kt"]
        artifacts = {}
        for name in files:
            path = module / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text("synthetic candidate A: " + name)
            artifacts[name] = {"sha256": pinned.digest(path), "bytes": path.stat().st_size}
        (module / "request-bindings-manifest.json").write_text(json.dumps({"artifacts": artifacts}))
        return module

    def test_coherent_artifact_set(self):
        self.assertEqual(6, len(pinned.verify(self.fixture())["artifacts"]))

    def test_other_binding_with_same_length_fails(self):
        module = self.fixture()
        binding = module / "src/main/kotlin/blue/catbird/mls/catbird_mls.kt"
        binding.write_text(binding.read_text().replace("candidate A", "candidate B"))
        with self.assertRaisesRegex(RuntimeError, "identity mismatch"):
            pinned.verify(module)

    def test_missing_abi_manifest_fails(self):
        module = self.fixture()
        path = module / "request-bindings-manifest.json"
        manifest = json.loads(path.read_text())
        manifest["artifacts"].pop("src/main/jniLibs/x86/libcatbird_mls.so")
        path.write_text(json.dumps(manifest))
        with self.assertRaisesRegex(RuntimeError, "artifact set"):
            pinned.verify(module)


if __name__ == "__main__":
    unittest.main()
