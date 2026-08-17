#!/usr/bin/env python3
"""Regression tests for the fail-closed generated Kotlin compatibility pass."""

from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).parent))
from patch_clean_chat_bindings import patch_text  # noqa: E402


RAW = '''prefix
sealed class CleanChatTransportFfiException: kotlin.Exception() {
    class InvalidRequest(
        val `message`: kotlin.String
        ) : CleanChatTransportFfiException() {
        override val message
            get() = "message=${ `message` }"
    }

    companion object ErrorHandler
}

public object FfiConverterTypeCleanChatTransportFfiError : FfiConverterRustBuffer<CleanChatTransportFfiException> {
    fun allocation() = FfiConverterString.allocationSize(value.`message`)
    fun write() = FfiConverterString.write(value.`message`, buf)
}

public object Next
suffix'''


class PatchCleanChatBindingsTest(unittest.TestCase):
    def test_raw_to_patched(self):
        patched = patch_text(RAW)
        self.assertEqual(patched.count("`message`"), 0)
        self.assertEqual(patched.count("`errorMessage`"), 4)

    def test_patched_is_idempotent(self):
        patched = patch_text(RAW)
        self.assertEqual(patch_text(patched), patched)

    def test_missing_marker_fails(self):
        with self.assertRaises(ValueError):
            patch_text(RAW.replace("public object FfiConverterTypeCleanChatTransportFfiError", "public object Other"))

    def test_duplicate_marker_fails(self):
        with self.assertRaises(ValueError):
            patch_text(RAW.replace(
                "sealed class CleanChatTransportFfiException: kotlin.Exception() {",
                "sealed class CleanChatTransportFfiException: kotlin.Exception() {\n"
                "sealed class CleanChatTransportFfiException: kotlin.Exception() {",
                1,
            ))

    def test_mixed_or_partial_fails(self):
        partially = RAW.replace("val `message`", "val `errorMessage`")
        with self.assertRaises(ValueError):
            patch_text(partially)
        mixed = RAW.replace("FfiConverterString.allocationSize(value.`message`)", "FfiConverterString.allocationSize(value.`errorMessage`)")
        with self.assertRaises(ValueError):
            patch_text(mixed)


if __name__ == "__main__":
    unittest.main()
