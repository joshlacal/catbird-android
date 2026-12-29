#!/usr/bin/env python3
"""Tests for check-secret-hygiene.sh and root .gitignore parity."""

import subprocess
import unittest
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPT_DIR.parents[1]
SCRIPT_PATH = SCRIPT_DIR / "check-secret-hygiene.sh"

# Canonical lowercase forbidden paths covering every pattern in
# check-secret-hygiene.sh and root .gitignore, at root and nested paths.
FORBIDDEN_PATHS = [
    "release.keystore",
    "Catbird/app/release.keystore",
    "upload.jks",
    "Catbird/signing/upload.jks",
    "signing.p12",
    "certs/signing.p12",
    "release.pfx",
    "certs/release.pfx",
    "upload.pk8",
    "keys/upload.pk8",
    "authkey_12345.p8",
    "keys/authkey_12345.p8",
    "server.pem",
    "tls/server.pem",
    "private.key",
    "tls/private.key",
    ".env",
    "Catbird/.env",
    ".env.local",
    ".env.production",
    "Catbird/app/.env.staging",
    "google-services.json",
    "Catbird/app/google-services.json",
    "keystore.properties",
    "Catbird/keystore.properties",
    "local.properties",
    "Catbird/local.properties",
    "play-service-account.json",
    "secrets/play-service-account-prod.json",
    "gcp_service_account.json",
    "secrets/gcp_service_account_ci.json",
    "app-firebase-adminsdk-12345.json",
    "Catbird/app/my-firebase-adminsdk-abcde.json",
    ".debug/token.txt",
    "Catbird/.debug/session.json",
    "nested/dir/.debug/nested/file.log",
]

# Mixed-case and uppercase variants (must be blocked by check-secret-hygiene.sh;
# .gitignore is case-sensitive on Linux so these are checked against the script).
MIXED_CASE_FORBIDDEN_PATHS = [
    "RELEASE.KEYSTORE",
    "UPLOAD.JKS",
    "SIGNING.P12",
    "RELEASE.PFX",
    "UPLOAD.PK8",
    "AuthKey_12345.P8",
    "Server.PEM",
    "Private.KEY",
    ".ENV",
    "Catbird/.ENV.LOCAL",
    "Google-Services.JSON",
    "Keystore.Properties",
    "Local.Properties",
    "Play-Service-Account.JSON",
    "GCP_Service_Account_Prod.JSON",
    "App-Firebase-AdminSDK-12345.JSON",
    ".DEBUG/token.txt",
    "Catbird/.Debug/session.json",
]

# Benign paths that must neither be blocked by check-secret-hygiene.sh nor
# ignored by root .gitignore.
BENIGN_PATHS = [
    "README.md",
    "Catbird/build.gradle.kts",
    "Catbird/app/src/main/MainActivity.kt",
    "Catbird/app/schemas/schema.json",
    "Catbird/scripts/check-secret-hygiene.sh",
    "docs/env-guide.md",
    "config/keystore_notes.txt",
    "firebase_config.json",
    "service_notes.json",
    "debug/notes.txt",
    "my.env.bak",
]


def run_hygiene(*args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["bash", str(SCRIPT_PATH), *args],
        cwd=REPO_ROOT,
        capture_output=True,
        text=True,
        check=False,
    )


def run_check_ignore(path: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["git", "-C", str(REPO_ROOT), "check-ignore", "--no-index", path],
        capture_output=True,
        text=True,
        check=False,
    )


class CheckSecretHygieneTest(unittest.TestCase):
    def test_forbidden_paths_rejected_by_script_and_ignored_by_gitignore(self):
        for path in FORBIDDEN_PATHS:
            with self.subTest(path=path):
                script_result = run_hygiene("--files", path)
                self.assertEqual(
                    script_result.returncode,
                    1,
                    f"expected check-secret-hygiene.sh to reject {path!r}, "
                    f"got rc={script_result.returncode}, stdout={script_result.stdout!r}",
                )
                self.assertIn(path, script_result.stderr)

                ignore_result = run_check_ignore(path)
                self.assertEqual(
                    ignore_result.returncode,
                    0,
                    f"expected root .gitignore to ignore {path!r}, "
                    f"got rc={ignore_result.returncode}, stderr={ignore_result.stderr!r}",
                )

    def test_mixed_case_forbidden_paths_rejected_by_script(self):
        for path in MIXED_CASE_FORBIDDEN_PATHS:
            with self.subTest(path=path):
                result = run_hygiene("--files", path)
                self.assertEqual(
                    result.returncode,
                    1,
                    f"expected check-secret-hygiene.sh to reject {path!r}, "
                    f"got rc={result.returncode}, stdout={result.stdout!r}",
                )
                self.assertIn(path, result.stderr)

    def test_benign_paths_allowed_by_script_and_not_ignored(self):
        for path in BENIGN_PATHS:
            with self.subTest(path=path):
                script_result = run_hygiene("--files", path)
                self.assertEqual(
                    script_result.returncode,
                    0,
                    f"expected check-secret-hygiene.sh to allow {path!r}, "
                    f"got rc={script_result.returncode}, stderr={script_result.stderr!r}",
                )

                ignore_result = run_check_ignore(path)
                self.assertEqual(
                    ignore_result.returncode,
                    1,
                    f"expected root .gitignore NOT to ignore {path!r}, "
                    f"got rc={ignore_result.returncode}, stdout={ignore_result.stdout!r}",
                )

    def test_multiple_files_reports_all_violations_only(self):
        result = run_hygiene(
            "--files",
            "README.md",
            "release.pfx",
            "Catbird/.env.local",
            "docs/env-guide.md",
            "app-firebase-adminsdk-12345.json",
        )
        self.assertEqual(result.returncode, 1)
        self.assertIn("release.pfx", result.stderr)
        self.assertIn("Catbird/.env.local", result.stderr)
        self.assertIn("app-firebase-adminsdk-12345.json", result.stderr)
        self.assertNotIn("README.md", result.stderr)
        self.assertNotIn("docs/env-guide.md", result.stderr)

    def test_tracked_repo_files_pass(self):
        result = run_hygiene("--tracked")
        self.assertEqual(
            result.returncode,
            0,
            f"expected --tracked to pass, got stderr={result.stderr!r}",
        )
        self.assertIn("0 forbidden files", result.stdout)

    def test_invalid_usage_exits_with_code_2(self):
        for args in ((), ("--unknown",), ("--files",), ("--tracked", "extra")):
            with self.subTest(args=args):
                result = run_hygiene(*args)
                self.assertEqual(result.returncode, 2)
                self.assertIn("Usage:", result.stderr)


if __name__ == "__main__":
    unittest.main()
