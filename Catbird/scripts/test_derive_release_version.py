#!/usr/bin/env python3
"""Tests for derive_release_version.py (monotonic Android versionCode)."""

from pathlib import Path
import contextlib
import io
import sys
import unittest

sys.path.insert(0, str(Path(__file__).parent))
from derive_release_version import (  # noqa: E402
    PLAY_MAX_VERSION_CODE,
    VersionError,
    from_inputs,
    from_tag,
    main,
)

# Release order a user can install in place, oldest first, with expected codes.
ORDERED_TAGS = [
    ("v0.0.1-alpha.0", 1100),
    ("v0.0.1", 1999),
    ("v1.2.2", 10202999),
    ("v1.2.3-alpha.1", 10203101),
    ("v1.2.3-alpha.2", 10203102),
    ("v1.2.3-alpha.99", 10203199),
    ("v1.2.3-beta.0", 10203200),
    ("v1.2.3-beta.1", 10203201),
    ("v1.2.3-rc.1", 10203301),
    ("v1.2.3-rc.10", 10203310),
    ("v1.2.3", 10203999),
    ("v1.2.4-alpha.1", 10204101),
    ("v1.2.99", 10299999),
    ("v1.3.0-beta.1", 10300201),
    ("v1.99.99", 19999999),
    ("v2.0.0-rc.1", 20000301),
    ("v2.0.0", 20000999),
    ("v209.99.99", 2099999999),
]


class DeriveReleaseVersionTest(unittest.TestCase):
    def test_table_of_tags_maps_to_expected_codes(self):
        for tag, code in ORDERED_TAGS:
            with self.subTest(tag=tag):
                name, actual, pre = from_tag(tag)
                self.assertEqual(actual, code)
                self.assertEqual(name, tag[1:])
                self.assertEqual(pre, "-" in tag)

    def test_codes_strictly_increase_across_channels_and_bumps(self):
        codes = [from_tag(tag)[1] for tag, _ in ORDERED_TAGS]
        self.assertEqual(codes, sorted(set(codes)), "codes must be unique and strictly increasing")

    def test_prerelease_and_final_of_same_version_never_collide(self):
        seen = {}
        for base in ("v1.2.3", "v0.1.0", "v10.0.0"):
            tags = [base] + [f"{base}-{label}.{n}" for label in ("alpha", "beta", "rc") for n in (0, 1, 50, 99)]
            for tag in tags:
                code = from_tag(tag)[1]
                self.assertNotIn(code, seen, f"{tag} collides with {seen.get(code)}")
                seen[code] = tag

    def test_max_code_is_within_play_and_int_limits(self):
        top = from_tag("v209.99.99")[1]
        self.assertLess(top, PLAY_MAX_VERSION_CODE)
        self.assertLess(top, 2**31 - 1)

    def test_rejects_invalid_tags(self):
        for tag in (
            "1.2.3", "v1.2", "v1.2.3.4", "v01.2.3", "v1.2.3-beta", "v1.2.3-dev.1",
            "v1.2.3-beta.1.2", "v1.2.3-RC.1", "v1.2.3+build.5", "v1.2.3-rc.100",
            "v1.100.0", "v1.0.100", "v210.0.0", "v0.0.0", "v0.0.0-rc.1", "v1.2.3-beta.01", "",
        ):
            with self.subTest(tag=tag):
                with self.assertRaises(VersionError):
                    from_tag(tag)

    def test_manual_inputs_validate_range(self):
        self.assertEqual(from_inputs("1.2.0", "10200"), ("1.2.0", 10200, False))
        self.assertEqual(from_inputs("v1.2.0-rc.1", "1"), ("1.2.0-rc.1", 1, True))
        self.assertEqual(from_inputs("1.0.0", str(PLAY_MAX_VERSION_CODE))[1], PLAY_MAX_VERSION_CODE)
        for name, code in (
            ("1.2", "1"), ("1.2.0", "0"), ("1.2.0", "-1"), ("1.2.0", "abc"),
            ("1.2.0", str(PLAY_MAX_VERSION_CODE + 1)), ("1.2.0", "2147483648"), ("1.2.0", " "),
        ):
            with self.subTest(name=name, code=code):
                with self.assertRaises(VersionError):
                    from_inputs(name, code)

    def run_main(self, *argv):
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            status = main(list(argv))
        return status, out.getvalue(), err.getvalue()

    def test_cli_emits_github_output_lines(self):
        status, out, _ = self.run_main("--tag", "v1.2.3-beta.4")
        self.assertEqual(status, 0)
        self.assertEqual(out, "version_name=1.2.3-beta.4\nversion_code=10203204\nis_prerelease=true\n")

    def test_cli_rejects_bad_or_mixed_arguments(self):
        for argv in (("--tag", "v1.2.3-dev.1"), ("--tag", "v1.2.3", "--version-code", "1"), ("--version-name", "1.2.3"), ()):
            with self.subTest(argv=argv):
                status, out, err = self.run_main(*argv)
                self.assertEqual(status, 1)
                self.assertEqual(out, "")
                self.assertIn("derive_release_version:", err)


if __name__ == "__main__":
    unittest.main()
