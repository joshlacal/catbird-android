#!/usr/bin/env python3
"""Unit and integration tests for verify_release_signatures.py."""

from __future__ import annotations

import contextlib
import io
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest import mock
import zipfile

sys.path.insert(0, str(Path(__file__).parent))
import verify_release_signatures as vrs  # noqa: E402

SAMPLE_DIGEST_A = "a6f69776a99aec08ce76167d7a3ab90b9a6e092af4fcaa29b253995189ef1d87"
SAMPLE_DIGEST_A_COLON = ":".join(
    SAMPLE_DIGEST_A[i : i + 2].upper() for i in range(0, len(SAMPLE_DIGEST_A), 2)
)
SAMPLE_DIGEST_B = "290c1eeb9ad5fb107fa579bb7f9002037e3f3f8acbc1206c9eb917f0071b1f39"
SAMPLE_DIGEST_B_COLON = ":".join(
    SAMPLE_DIGEST_B[i : i + 2].upper() for i in range(0, len(SAMPLE_DIGEST_B), 2)
)

SAMPLE_APKSIGNER_OK = f"""\
Verifies
Verified using v1 scheme (JAR signing): false
Verified using v2 scheme (APK Signature Scheme v2): true
Verified using v3 scheme (APK Signature Scheme v3): true
Number of signers: 1
Signer #1 certificate DN: CN=Catbird Release
Signer #1 certificate SHA-256 digest: {SAMPLE_DIGEST_A}
"""

SAMPLE_KEYTOOL_PRINTCERT_OK = f"""\
Signer #1:

Certificate #1:
Owner: CN=Catbird Release
Issuer: CN=Catbird Release
Certificate fingerprints:
\t SHA1: 5D:3E:22:22:2F:C5:78:20:17:F6:7E:68:F4:32:D0:05:06:6F:AD:56
\t SHA256: {SAMPLE_DIGEST_A_COLON}
"""

SAMPLE_KEYTOOL_RFC_OK = """\
Signer #1:

Certificate #1:
-----BEGIN CERTIFICATE-----
MIIBFAKECERTDATA==
-----END CERTIFICATE-----
"""

SAMPLE_KEYTOOL_LIST_OK = f"""\
Alias name: catbird-release
Entry type: PrivateKeyEntry
Certificate chain length: 1
Certificate[1]:
Owner: CN=Catbird Release
Certificate fingerprints:
\t SHA256: {SAMPLE_DIGEST_A_COLON}
"""

SAMPLE_JARSIGNER_OK = """\
sm         5 Tue Dec 29 13:34:48 UTC 2026 BundleConfig.pb

jar verified.
"""


def _completed(returncode: int = 0, stdout: str = "", stderr: str = "") -> subprocess.CompletedProcess[str]:
    return subprocess.CompletedProcess(args=["tool"], returncode=returncode, stdout=stdout, stderr=stderr)


class VerifyReleaseSignaturesUnitTest(unittest.TestCase):
    def setUp(self):
        self._tmpdir = tempfile.TemporaryDirectory()
        self.tmp = Path(self._tmpdir.name)
        self.apk = self.tmp / "app-release.apk"
        self.aab = self.tmp / "app-release.aab"
        self.keystore = self.tmp / "release.keystore"
        self.apk.write_bytes(b"apk")
        self.aab.write_bytes(b"aab")
        self.keystore.write_bytes(b"ks")

    def tearDown(self):
        self._tmpdir.cleanup()

    def _run_cli(self, *argv: str) -> tuple[int, str, str]:
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = vrs.main(list(argv))
        return code, out.getvalue(), err.getvalue()

    def _mock_tools(self):
        return contextlib.ExitStack()

    def test_scheme_prefixed_signer_uses_the_certificate_digest(self):
        output = (
            f"Verifies\nV3.0 Signer: certificate SHA-256 digest: {SAMPLE_DIGEST_A}\n"
            f"V3.0 Signer: public key SHA-256 digest: {SAMPLE_DIGEST_B}\n"
        )
        self.assertEqual(vrs.parse_apksigner_sha256(output), SAMPLE_DIGEST_A)

    def test_mismatched_scheme_prefixed_signers_are_rejected(self):
        output = SAMPLE_APKSIGNER_OK + f"V3.0 Signer: certificate SHA-256 digest: {SAMPLE_DIGEST_B}\n"
        with self.assertRaises(vrs.VerificationError):
            vrs.parse_apksigner_sha256(output)

    def test_public_key_digest_alone_is_rejected(self):
        with self.assertRaises(vrs.VerificationError):
            vrs.parse_apksigner_sha256(f"Verifies\nV3.0 Signer: public key SHA-256 digest: {SAMPLE_DIGEST_A}\n")

    def test_valid_signatures_without_keystore_prints_digests_and_github_output(self):
        gh_out = self.tmp / "github_output.txt"

        def fake_run(cmd, env=None, capture_output=True, text=True, check=False):
            exe = Path(cmd[0]).name
            if exe == "apksigner":
                self.assertIn("--min-sdk-version", cmd)
                self.assertIn("26", cmd)
                return _completed(0, SAMPLE_APKSIGNER_OK)
            if exe == "keytool" and "-printcert" in cmd and "-rfc" not in cmd:
                return _completed(0, SAMPLE_KEYTOOL_PRINTCERT_OK)
            if exe == "keytool" and "-printcert" in cmd and "-rfc" in cmd:
                return _completed(0, SAMPLE_KEYTOOL_RFC_OK)
            if exe == "keytool" and "-importcert" in cmd:
                return _completed(0, "Certificate was added to keystore\n")
            if exe == "jarsigner":
                self.assertEqual(cmd[1:5], ["-verify", "-strict", "-verbose", "-certs"])
                return _completed(0, SAMPLE_JARSIGNER_OK)
            raise AssertionError(f"unexpected command: {cmd}")

        with (
            mock.patch.object(vrs, "find_apksigner", return_value="/fake/apksigner"),
            mock.patch.object(vrs, "find_jdk_tool", side_effect=lambda name, _: f"/fake/{name}"),
            mock.patch.object(vrs.subprocess, "run", side_effect=fake_run),
        ):
            code, out, err = self._run_cli(
                "--apk",
                str(self.apk),
                "--aab",
                str(self.aab),
                "--expected-sha256",
                SAMPLE_DIGEST_A_COLON,
                "--github-output",
                str(gh_out),
            )

        self.assertEqual(code, 0, err)
        self.assertEqual(err, "")
        self.assertIn(f"APK SHA-256: {SAMPLE_DIGEST_A}", out)
        self.assertIn(f"AAB SHA-256: {SAMPLE_DIGEST_A}", out)
        self.assertIn(f"Expected SHA-256: {SAMPLE_DIGEST_A}", out)
        self.assertEqual(gh_out.read_text(encoding="utf-8"), f"signing_cert_sha256={SAMPLE_DIGEST_A}\n")

    def test_valid_signatures_with_keystore_verifies_against_keystore(self):
        def fake_run(cmd, env=None, capture_output=True, text=True, check=False):
            exe = Path(cmd[0]).name
            if exe == "apksigner":
                return _completed(0, SAMPLE_APKSIGNER_OK)
            if exe == "keytool" and "-printcert" in cmd:
                return _completed(0, SAMPLE_KEYTOOL_PRINTCERT_OK)
            if exe == "jarsigner":
                self.assertIn("-keystore", cmd)
                self.assertIn("-storepass:env", cmd)
                self.assertNotIn("super-secret-pass", cmd)
                return _completed(0, SAMPLE_JARSIGNER_OK)
            if exe == "keytool" and "-list" in cmd:
                self.assertIn("-storepass:env", cmd)
                self.assertNotIn("super-secret-pass", cmd)
                return _completed(0, SAMPLE_KEYTOOL_LIST_OK)
            raise AssertionError(f"unexpected command: {cmd}")

        with (
            mock.patch.dict(os.environ, {"CATBIRD_RELEASE_STORE_PASSWORD": "super-secret-pass"}),
            mock.patch.object(vrs, "find_apksigner", return_value="/fake/apksigner"),
            mock.patch.object(vrs, "find_jdk_tool", side_effect=lambda name, _: f"/fake/{name}"),
            mock.patch.object(vrs.subprocess, "run", side_effect=fake_run),
        ):
            code, out, err = self._run_cli(
                "--apk",
                str(self.apk),
                "--aab",
                str(self.aab),
                "--keystore",
                str(self.keystore),
                "--key-alias",
                "catbird-release",
            )

        self.assertEqual(code, 0, err)
        self.assertIn(f"Keystore SHA-256: {SAMPLE_DIGEST_A}", out)
        self.assertNotIn("super-secret-pass", out)
        self.assertNotIn("super-secret-pass", err)

    def test_fails_on_unsigned_apk(self):
        def fake_run(cmd, env=None, capture_output=True, text=True, check=False):
            return _completed(1, "", "DOES NOT VERIFY\nERROR: No JAR signatures")

        with (
            mock.patch.object(vrs, "find_apksigner", return_value="/fake/apksigner"),
            mock.patch.object(vrs, "find_jdk_tool", side_effect=lambda name, _: f"/fake/{name}"),
            mock.patch.object(vrs.subprocess, "run", side_effect=fake_run),
        ):
            code, out, err = self._run_cli("--apk", str(self.apk), "--aab", str(self.aab))

        self.assertEqual(code, 1)
        self.assertEqual(out, "")
        self.assertIn("APK signature verification failed", err)

    def test_fails_on_unsigned_aab(self):
        def fake_run(cmd, env=None, capture_output=True, text=True, check=False):
            exe = Path(cmd[0]).name
            if exe == "apksigner":
                return _completed(0, SAMPLE_APKSIGNER_OK)
            if exe == "keytool" and "-printcert" in cmd:
                return _completed(0, "Not a signed jar file\n")
            raise AssertionError(f"unexpected command: {cmd}")

        with (
            mock.patch.object(vrs, "find_apksigner", return_value="/fake/apksigner"),
            mock.patch.object(vrs, "find_jdk_tool", side_effect=lambda name, _: f"/fake/{name}"),
            mock.patch.object(vrs.subprocess, "run", side_effect=fake_run),
        ):
            code, out, err = self._run_cli("--apk", str(self.apk), "--aab", str(self.aab))

        self.assertEqual(code, 1)
        self.assertEqual(out, "")
        self.assertIn("not a signed JAR/AAB archive", err)

    def test_fails_on_aab_with_unsigned_entries_or_verification_warning(self):
        for label, jarsigner_stdout, expected_msg in (
            (
                "unsigned_entry",
                "jar verified.\n\nWarning:\nThis jar contains unsigned entries which have not been integrity-checked.\n",
                "unsigned entries",
            ),
            (
                "unexpected_warning",
                "jar verified.\n\nWarning:\nThe SHA1 digest algorithm is considered a security risk.\n",
                "verification warnings",
            ),
            (
                "jarsigner_error_section",
                "jar verified.\n\nError:\nThis jar contains entries whose signer certificate has expired.\n",
                "verification errors",
            ),
            (
                "jar_is_unsigned",
                "no manifest.\n\njar is unsigned.\n",
                "AAB archive is unsigned",
            ),
        ):
            with self.subTest(label=label):
                with self.assertRaises(vrs.VerificationError) as ctx:
                    vrs.validate_jarsigner_output(jarsigner_stdout)
                self.assertIn(expected_msg, str(ctx.exception))

    def test_allows_benign_android_jarsigner_notices(self):
        benign_output = """\
sm         5 Tue Dec 29 13:34:48 UTC 2026 BundleConfig.pb

jar verified.

Warning:
POSIX file permission and/or symlink attributes detected. These attributes are ignored when signing and are not protected by the signature.
This jar contains signatures that do not include a timestamp.
This jar contains entries whose signer certificate will expire within six months.
"""
        vrs.validate_jarsigner_output(benign_output)

    def test_fails_on_mismatched_apk_and_aab_certificates(self):
        mismatched_keytool = SAMPLE_KEYTOOL_PRINTCERT_OK.replace(
            SAMPLE_DIGEST_A_COLON, SAMPLE_DIGEST_B_COLON
        )

        def fake_run(cmd, env=None, capture_output=True, text=True, check=False):
            exe = Path(cmd[0]).name
            if exe == "apksigner":
                return _completed(0, SAMPLE_APKSIGNER_OK)
            if exe == "keytool" and "-printcert" in cmd and "-rfc" not in cmd:
                return _completed(0, mismatched_keytool)
            if exe == "keytool" and "-printcert" in cmd and "-rfc" in cmd:
                return _completed(0, SAMPLE_KEYTOOL_RFC_OK)
            if exe == "keytool" and "-importcert" in cmd:
                return _completed(0, "")
            if exe == "jarsigner":
                return _completed(0, SAMPLE_JARSIGNER_OK)
            raise AssertionError(f"unexpected command: {cmd}")

        with (
            mock.patch.object(vrs, "find_apksigner", return_value="/fake/apksigner"),
            mock.patch.object(vrs, "find_jdk_tool", side_effect=lambda name, _: f"/fake/{name}"),
            mock.patch.object(vrs.subprocess, "run", side_effect=fake_run),
        ):
            code, out, err = self._run_cli("--apk", str(self.apk), "--aab", str(self.aab))

        self.assertEqual(code, 1)
        self.assertEqual(out, "")
        self.assertIn("do not match", err)

    def test_fails_on_mismatched_expected_sha256(self):
        def fake_run(cmd, env=None, capture_output=True, text=True, check=False):
            exe = Path(cmd[0]).name
            if exe == "apksigner":
                return _completed(0, SAMPLE_APKSIGNER_OK)
            if exe == "keytool" and "-printcert" in cmd and "-rfc" not in cmd:
                return _completed(0, SAMPLE_KEYTOOL_PRINTCERT_OK)
            if exe == "keytool" and "-printcert" in cmd and "-rfc" in cmd:
                return _completed(0, SAMPLE_KEYTOOL_RFC_OK)
            if exe == "keytool" and "-importcert" in cmd:
                return _completed(0, "")
            if exe == "jarsigner":
                return _completed(0, SAMPLE_JARSIGNER_OK)
            raise AssertionError(f"unexpected command: {cmd}")

        with (
            mock.patch.object(vrs, "find_apksigner", return_value="/fake/apksigner"),
            mock.patch.object(vrs, "find_jdk_tool", side_effect=lambda name, _: f"/fake/{name}"),
            mock.patch.object(vrs.subprocess, "run", side_effect=fake_run),
        ):
            code, _, err = self._run_cli(
                "--apk",
                str(self.apk),
                "--aab",
                str(self.aab),
                "--expected-sha256",
                SAMPLE_DIGEST_B,
            )

        self.assertEqual(code, 1)
        self.assertIn("does not match expected fingerprint", err)

    def test_fails_closed_when_tools_are_missing(self):
        with (
            mock.patch.dict(os.environ, {}, clear=True),
            mock.patch.object(shutil, "which", return_value=None),
        ):
            with self.assertRaises(vrs.VerificationError) as ctx:
                vrs.find_apksigner()
            self.assertIn("apksigner not found", str(ctx.exception))

            with self.assertRaises(vrs.VerificationError) as ctx:
                vrs.find_jdk_tool("jarsigner")
            self.assertIn("jarsigner not found", str(ctx.exception))

            with self.assertRaises(vrs.VerificationError) as ctx:
                vrs.find_jdk_tool("keytool")
            self.assertIn("keytool not found", str(ctx.exception))

    def test_find_apksigner_picks_highest_build_tools_version(self):
        sdk = self.tmp / "sdk"
        for ver in ("33.0.2", "35.0.0", "34.0.0"):
            tool = sdk / "build-tools" / ver / "apksigner"
            tool.parent.mkdir(parents=True, exist_ok=True)
            tool.write_text("#!/bin/sh\n", encoding="utf-8")
            tool.chmod(0o755)

        with (
            mock.patch.dict(os.environ, {"ANDROID_HOME": str(sdk)}, clear=True),
            mock.patch.object(shutil, "which", return_value=None),
        ):
            found = vrs.find_apksigner()

        self.assertEqual(found, str(sdk / "build-tools" / "35.0.0" / "apksigner"))

    def test_scrubs_keystore_password_from_failure_output(self):
        secret = "ultra-secret-keystore-pw-9988"

        def fake_run(cmd, env=None, capture_output=True, text=True, check=False):
            exe = Path(cmd[0]).name
            if exe == "apksigner":
                return _completed(0, SAMPLE_APKSIGNER_OK)
            if exe == "keytool" and "-printcert" in cmd:
                return _completed(0, SAMPLE_KEYTOOL_PRINTCERT_OK)
            if exe == "jarsigner":
                return _completed(1, "", f"jarsigner error echoing {secret}")
            raise AssertionError(f"unexpected command: {cmd}")

        with (
            mock.patch.dict(os.environ, {"CATBIRD_RELEASE_STORE_PASSWORD": secret}),
            mock.patch.object(vrs, "find_apksigner", return_value="/fake/apksigner"),
            mock.patch.object(vrs, "find_jdk_tool", side_effect=lambda name, _: f"/fake/{name}"),
            mock.patch.object(vrs.subprocess, "run", side_effect=fake_run),
        ):
            code, out, err = self._run_cli(
                "--apk",
                str(self.apk),
                "--aab",
                str(self.aab),
                "--keystore",
                str(self.keystore),
                "--key-alias",
                "catbird-release",
            )

        self.assertEqual(code, 1)
        self.assertNotIn(secret, out)
        self.assertNotIn(secret, err)
        self.assertIn("[REDACTED]", err)


def _has_real_signing_tools() -> bool:
    try:
        vrs.find_apksigner()
        vrs.find_jdk_tool("jarsigner")
        vrs.find_jdk_tool("keytool")
        return True
    except vrs.VerificationError:
        return False


@unittest.skipUnless(_has_real_signing_tools(), "apksigner, jarsigner, and keytool required")
class VerifyReleaseSignaturesIntegrationTest(unittest.TestCase):
    """End-to-end tests exercising real keytool, apksigner, and jarsigner binaries."""

    def setUp(self):
        self._tmpdir = tempfile.TemporaryDirectory()
        self.tmp = Path(self._tmpdir.name)
        self.apksigner = vrs.find_apksigner()
        self.jarsigner = vrs.find_jdk_tool("jarsigner")
        self.keytool = vrs.find_jdk_tool("keytool")

    def tearDown(self):
        self._tmpdir.cleanup()

    def _create_keystore(self, name: str, alias: str, password: str, validity_days: int = 2) -> Path:
        ks = self.tmp / name
        env = os.environ.copy()
        env["TEST_KS_PW"] = password
        subprocess.run(
            [
                self.keytool,
                "-genkeypair",
                "-noprompt",
                "-storetype",
                "PKCS12",
                "-keystore",
                str(ks),
                "-storepass:env",
                "TEST_KS_PW",
                "-keypass:env",
                "TEST_KS_PW",
                "-alias",
                alias,
                "-keyalg",
                "RSA",
                "-keysize",
                "2048",
                "-validity",
                str(validity_days),
                "-dname",
                f"CN={alias}",
            ],
            env=env,
            check=True,
            capture_output=True,
        )
        return ks

    def _create_unsigned_archive(self, name: str) -> Path:
        path = self.tmp / name
        with zipfile.ZipFile(path, "w") as zf:
            zf.writestr("AndroidManifest.xml", b"dummy-manifest")
            zf.writestr("classes.dex", b"dummy-dex")
        return path

    def _sign_apk(self, apk: Path, ks: Path, alias: str, password: str) -> None:
        env = os.environ.copy()
        env["TEST_KS_PW"] = password
        subprocess.run(
            [
                self.apksigner,
                "sign",
                "--ks",
                str(ks),
                "--ks-key-alias",
                alias,
                "--ks-pass",
                "env:TEST_KS_PW",
                "--key-pass",
                "env:TEST_KS_PW",
                "--min-sdk-version",
                "26",
                str(apk),
            ],
            env=env,
            check=True,
            capture_output=True,
        )

    def _sign_aab(self, aab: Path, ks: Path, alias: str, password: str) -> None:
        env = os.environ.copy()
        env["TEST_KS_PW"] = password
        subprocess.run(
            [
                self.jarsigner,
                "-keystore",
                str(ks),
                "-storepass:env",
                "TEST_KS_PW",
                "-keypass:env",
                "TEST_KS_PW",
                str(aab),
                alias,
            ],
            env=env,
            check=True,
            capture_output=True,
        )

    def test_real_ephemeral_keystore_passes_with_and_without_keystore(self):
        pw = "ephemeral-dry-run-pass"
        ks = self._create_keystore("dry.keystore", "catbird-dry-run", pw, validity_days=2)
        apk = self._create_unsigned_archive("app-release.apk")
        aab = self._create_unsigned_archive("app-release.aab")
        self._sign_apk(apk, ks, "catbird-dry-run", pw)
        self._sign_aab(aab, ks, "catbird-dry-run", pw)

        # Build-job mode: verify against keystore
        with mock.patch.dict(os.environ, {"CATBIRD_RELEASE_STORE_PASSWORD": pw}):
            res_ks = vrs.verify_release_signatures(
                apk_path=apk,
                aab_path=aab,
                keystore_path=ks,
                key_alias="catbird-dry-run",
            )
        self.assertEqual(res_ks.apk_sha256, res_ks.aab_sha256)
        self.assertEqual(res_ks.apk_sha256, res_ks.keystore_sha256)

        # Publish-job mode: verify without keystore using expected fingerprint
        res_pub = vrs.verify_release_signatures(
            apk_path=apk,
            aab_path=aab,
            expected_sha256=res_ks.apk_sha256,
        )
        self.assertEqual(res_pub.apk_sha256, res_ks.apk_sha256)

    def test_real_unsigned_entry_in_aab_fails_closed(self):
        pw = "test-pass-123"
        ks = self._create_keystore("ks.keystore", "catbird", pw)
        apk = self._create_unsigned_archive("app-release.apk")
        aab = self._create_unsigned_archive("app-release.aab")
        self._sign_apk(apk, ks, "catbird", pw)
        self._sign_aab(aab, ks, "catbird", pw)

        # Inject an unsigned file after signing
        with zipfile.ZipFile(aab, "a") as zf:
            zf.writestr("injected_unsigned.bin", b"malicious")

        with self.assertRaises(vrs.VerificationError):
            vrs.verify_release_signatures(apk_path=apk, aab_path=aab)

    def test_real_mismatched_keystores_fail_closed(self):
        pw = "test-pass-123"
        ks1 = self._create_keystore("ks1.keystore", "key1", pw)
        ks2 = self._create_keystore("ks2.keystore", "key2", pw)
        apk = self._create_unsigned_archive("app-release.apk")
        aab = self._create_unsigned_archive("app-release.aab")
        self._sign_apk(apk, ks1, "key1", pw)
        self._sign_aab(aab, ks2, "key2", pw)

        with self.assertRaises(vrs.VerificationError) as ctx:
            vrs.verify_release_signatures(apk_path=apk, aab_path=aab)
        self.assertIn("do not match", str(ctx.exception))


if __name__ == "__main__":
    unittest.main()
