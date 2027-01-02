"""The test fixture and the Android libraries must use the same catbird-mls pin."""

import json
import unittest
from pathlib import Path


class NativeSourcePinTest(unittest.TestCase):
    def test_native_receipts_match_the_fixture_source(self):
        module = Path(__file__).resolve().parent
        lock = json.loads((module.parent / "sibling-repos.lock.json").read_text(encoding="utf-8"))
        pinned = lock["repositories"]["catbird-mls"]["revision"]
        self.assertRegex(pinned, r"^[0-9a-f]{40}$")
        for filename in ("native-build-manifest.json", "native-packaged-manifest.json"):
            with self.subTest(filename=filename):
                receipt = json.loads((module / filename).read_text(encoding="utf-8"))
                self.assertEqual(
                    receipt["inputs"]["native_source_revision"],
                    pinned,
                    f"{filename} and sibling-repos.lock.json disagree on catbird-mls. "
                    "Align the sibling pin and regenerate the JNI bundle from that checkout.",
                )
