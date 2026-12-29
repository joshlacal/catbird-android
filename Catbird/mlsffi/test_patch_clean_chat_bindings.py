#!/usr/bin/env python3
"""Regression tests for the fail-closed Clean Chat compatibility pass."""

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
from patch_clean_chat_bindings import (
    CLASS_HEAD,
    CLASS_TAIL,
    CONVERTER_HEAD,
    CONVERTER_TAIL,
    _class_template,
    _converter_template,
    patch_text,
)

PREFIX = "prefix\n"
SUFFIX = "\npublic object Next\nsuffix"
RAW = PREFIX + _class_template("message") + CLASS_TAIL + _converter_template("message") + CONVERTER_TAIL + SUFFIX
PATCHED = PREFIX + _class_template("errorMessage") + CLASS_TAIL + _converter_template("errorMessage") + CONVERTER_TAIL + SUFFIX
SCRIPT = Path(__file__).with_name("patch_clean_chat_bindings.py")


class PatchCleanChatBindingsTest(unittest.TestCase):
    def test_raw_to_patched(self):
        self.assertEqual(patch_text(RAW), PATCHED)

    def test_uniffi_032_blank_lines_preserved(self):
        raw = RAW.replace(CLASS_TAIL, "\n    \n" + CLASS_TAIL)
        patched = PATCHED.replace(CLASS_TAIL, "\n    \n" + CLASS_TAIL)
        self.assertEqual(patch_text(raw), patched)
        self.assertEqual(patch_text(patched), patched)

    def test_patched_is_idempotent(self):
        self.assertEqual(patch_text(PATCHED), PATCHED)

    def test_rust_detail_field_is_idempotent(self):
        detail = PREFIX + _class_template("detail", "detail") + CLASS_TAIL + _converter_template("detail") + CONVERTER_TAIL + SUFFIX
        self.assertEqual(patch_text(detail), detail)

    def test_cli_success_and_idempotence(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "bindings.kt"
            path.write_text(RAW)
            first = subprocess.run([sys.executable, str(SCRIPT), str(path)], capture_output=True, text=True, check=False)
            self.assertEqual(first.returncode, 0, first.stderr)
            self.assertEqual(path.read_text(), PATCHED)
            second = subprocess.run([sys.executable, str(SCRIPT), str(path)], capture_output=True, text=True, check=False)
            self.assertEqual(second.returncode, 0, second.stderr)
            self.assertEqual(path.read_text(), PATCHED)

    def assert_cli_rejects_unchanged(self, content):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "bindings.kt"
            path.write_text(content)
            original = path.read_bytes()
            result = subprocess.run([sys.executable, str(SCRIPT), str(path)], capture_output=True, text=True, check=False)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("refusing input", result.stderr)
            self.assertEqual(path.read_bytes(), original)

    def test_missing_marker(self):
        self.assert_cli_rejects_unchanged(RAW.replace(CONVERTER_HEAD, "public object Other", 1))

    def test_duplicate_marker(self):
        duplicate = RAW.replace(CLASS_HEAD, CLASS_HEAD + "\n" + CLASS_HEAD, 1)
        self.assert_cli_rejects_unchanged(duplicate)

    def test_mixed_and_partial(self):
        self.assert_cli_rejects_unchanged(RAW.replace("val `message`", "val `errorMessage`", 1))
        self.assert_cli_rejects_unchanged(RAW.replace("allocationSize(value.`message`)", "allocationSize(value.`errorMessage`)", 1))

    def test_nullable_private_extra_member_and_reordered_calls(self):
        self.assert_cli_rejects_unchanged(RAW.replace("kotlin.String", "kotlin.String?", 1))
        self.assert_cli_rejects_unchanged(RAW.replace("        val `message`", "        private val `message`", 1))
        self.assert_cli_rejects_unchanged(RAW.replace("        override val message", "        val extra = 1\n        override val message", 1))
        reordered = RAW.replace(
            "FfiConverterString.allocationSize(value.`message`)\n            )",
            "FfiConverterString.write(value.`message`, buf)\n                + FfiConverterString.allocationSize(value.`message`)\n            )",
            1,
        )
        self.assert_cli_rejects_unchanged(reordered)


if __name__ == "__main__":
    unittest.main()
