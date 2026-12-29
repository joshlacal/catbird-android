#!/usr/bin/env python3
"""Tests for the MLS JNI bundle provisioner (mls_jni_bundle.py)."""

import hashlib
import io
import json
import os
import sys
import tarfile
import tempfile
import unittest
import urllib.error
import urllib.request
from email.message import Message
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).parent))
import mls_jni_bundle as bundle

ABIS = ["arm64-v8a", "armeabi-v7a", "x86", "x86_64"]
BUILD_ID = "6e1440ef-aaa2-45f9-930d-43cdebd27db2"


def payload(abi):
    return (abi.encode() * 997)[: 4096 + len(abi)]


def write_manifest(path, overrides=None):
    artifacts = {}
    for abi in ABIS:
        data = payload(abi)
        artifacts[f"src/main/jniLibs/{abi}/libcatbird_mls.so"] = {
            "bytes": len(data),
            "sha256": hashlib.sha256(data).hexdigest(),
        }
    artifacts["src/main/kotlin/blue/catbird/mls/catbird_mls.kt"] = {"bytes": 1, "sha256": "0" * 64}
    manifest = {"abis": ABIS, "artifacts": artifacts, "build_id": BUILD_ID}
    manifest.update(overrides or {})
    path.write_text(json.dumps(manifest))


def write_libs(root, mutate=None):
    for abi in ABIS:
        data = payload(abi)
        if mutate and abi in mutate:
            data = mutate[abi](data)
        lib = root / abi / "libcatbird_mls.so"
        lib.parent.mkdir(parents=True, exist_ok=True)
        lib.write_bytes(data)


def tar_with(path, members):
    with tarfile.open(path, "w:gz") as tar:
        for name, data in members:
            info = tarfile.TarInfo(name)
            info.size = len(data)
            tar.addfile(info, io.BytesIO(data))


class MlsJniBundleTest(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.tmp = Path(self._tmp.name)
        self.manifest = self.tmp / "native-packaged-manifest.json"
        write_manifest(self.manifest)
        self.source = self.tmp / "source-jnilibs"
        self.target = self.tmp / "target-jnilibs"
        self.out = self.tmp / "out"

    def tearDown(self):
        self._tmp.cleanup()

    def run_cli(self, *args, jnilibs=None):
        return bundle.main(["--manifest", str(self.manifest), "--jnilibs", str(jnilibs or self.target), *args])

    def packed(self):
        write_libs(self.source)
        self.assertEqual(self.run_cli("pack", "--out", str(self.out), jnilibs=self.source), 0)
        return self.out / bundle.asset_name(BUILD_ID)

    def test_release_coordinates_derive_from_build_id(self):
        self.assertEqual(bundle.release_tag(BUILD_ID), f"mls-jni-{BUILD_ID}")
        self.assertEqual(
            bundle.asset_url("joshlacal/catbird-android", BUILD_ID),
            f"https://github.com/joshlacal/catbird-android/releases/download/mls-jni-{BUILD_ID}/"
            f"catbird-mls-jni-{BUILD_ID}.tar.gz",
        )

    def test_pack_then_fetch_round_trip_installs_verified_libs(self):
        archive = self.packed()
        self.assertEqual(self.run_cli("fetch", "--archive", str(archive)), 0)
        self.assertEqual(self.run_cli("verify"), 0)
        for abi in ABIS:
            lib = self.target / abi / "libcatbird_mls.so"
            self.assertEqual(lib.read_bytes(), payload(abi))
            self.assertEqual(lib.stat().st_mode & 0o222, 0, "installed libs are read-only")

    def test_pack_is_byte_reproducible(self):
        first = self.packed().read_bytes()
        self.out = self.tmp / "out2"
        self.assertEqual(self.packed().read_bytes(), first)

    def test_pack_refuses_libraries_that_do_not_match(self):
        write_libs(self.source, mutate={"x86": lambda d: d[:-1] + b"!"})
        self.assertEqual(self.run_cli("pack", "--out", str(self.out), jnilibs=self.source), 1)
        self.assertFalse((self.out / bundle.asset_name(BUILD_ID)).exists())

    def test_fetch_is_noop_when_installed_libs_already_match(self):
        write_libs(self.target)
        missing = self.tmp / "does-not-exist.tar.gz"
        self.assertEqual(self.run_cli("fetch", "--archive", str(missing)), 0)

    def test_fetch_replaces_tampered_cached_libs(self):
        write_libs(self.target, mutate={"arm64-v8a": lambda d: b"X" + d[1:]})
        self.assertEqual(self.run_cli("verify"), 1)
        self.assertEqual(self.run_cli("fetch", "--archive", str(self.packed())), 0)
        self.assertEqual(self.run_cli("verify"), 0)

    def test_fetch_rejects_tampered_archive_member_and_installs_nothing(self):
        members = [(f"{abi}/libcatbird_mls.so", payload(abi)) for abi in ABIS]
        members[2] = (members[2][0], b"Z" + members[2][1][1:])
        archive = self.tmp / "tampered.tar.gz"
        tar_with(archive, members)
        self.assertEqual(self.run_cli("fetch", "--archive", str(archive)), 1)
        self.assertFalse(self.target.exists())

    def test_fetch_rejects_missing_abi(self):
        archive = self.tmp / "partial.tar.gz"
        tar_with(archive, [(f"{abi}/libcatbird_mls.so", payload(abi)) for abi in ABIS[:3]])
        self.assertEqual(self.run_cli("fetch", "--archive", str(archive)), 1)
        self.assertFalse(self.target.exists())

    def test_fetch_rejects_unexpected_or_traversal_members(self):
        good = [(f"{abi}/libcatbird_mls.so", payload(abi)) for abi in ABIS]
        for extra in ("../evil.so", "/abs/libcatbird_mls.so", "x86/other.so", "README"):
            with self.subTest(extra=extra):
                archive = self.tmp / "extra.tar.gz"
                tar_with(archive, [*good, (extra, b"x")])
                self.assertEqual(self.run_cli("fetch", "--archive", str(archive)), 1)
                self.assertFalse(self.target.exists())

    def test_fetch_rejects_symlink_member(self):
        archive = self.tmp / "link.tar.gz"
        with tarfile.open(archive, "w:gz") as tar:
            info = tarfile.TarInfo("x86/libcatbird_mls.so")
            info.type = tarfile.SYMTYPE
            info.linkname = "/etc/passwd"
            tar.addfile(info)
        self.assertEqual(self.run_cli("fetch", "--archive", str(archive)), 1)

    def test_fetch_rejects_corrupt_archive(self):
        archive = self.tmp / "corrupt.tar.gz"
        archive.write_bytes(b"not a tarball")
        self.assertEqual(self.run_cli("fetch", "--archive", str(archive)), 1)

    def test_unreachable_url_fails_closed(self):
        self.assertEqual(self.run_cli("fetch", "--url", "http://127.0.0.1:9/missing.tar.gz"), 1)
        self.assertFalse(self.target.exists())

    def test_malformed_manifest_fails_closed(self):
        for overrides in ({"build_id": ""}, {"build_id": "../x"}, {"abis": []}, {"artifacts": None}):
            with self.subTest(overrides=overrides):
                write_manifest(self.manifest, overrides)
                self.assertEqual(self.run_cli("verify"), 1)

    def test_real_manifest_parses(self):
        build_id, expected = bundle.load_expected(bundle.DEFAULT_MANIFEST)
        self.assertTrue(build_id)
        self.assertEqual(sorted(expected), ABIS)


class _FakeResponse(io.BytesIO):
    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc, tb):
        self.close()
        return False


class _RecordingOpener:
    def __init__(self, outcomes):
        self.outcomes = list(outcomes)
        self.requests = []

    def open(self, request, timeout=None):
        self.requests.append((request, timeout))
        outcome = self.outcomes.pop(0)
        if isinstance(outcome, BaseException):
            raise outcome
        return _FakeResponse(outcome)


def _http_error(url, code, headers=None):
    hdrs = Message()
    for key, value in (headers or {}).items():
        hdrs[key] = value
    return urllib.error.HTTPError(url, code, f"HTTP {code}", hdrs, io.BytesIO(b""))


class DownloadAuthAndRetryTest(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.tmp = Path(self._tmp.name)
        self.dest = self.tmp / "bundle.tar.gz"

    def tearDown(self):
        self._tmp.cleanup()

    def test_github_token_attached_for_github_https_urls(self):
        for url in (
            "https://github.com/joshlacal/catbird-android/releases/download/tag/asset.tar.gz",
            "https://api.github.com/repos/joshlacal/catbird-android/releases/assets/123",
        ):
            with self.subTest(url=url):
                opener = _RecordingOpener([b"ok"])
                with mock.patch.dict(os.environ, {"GITHUB_TOKEN": "  token-from-github  "}, clear=True):
                    bundle.download(url, self.dest, limit=1024, opener=opener, sleep=lambda _: None)
                self.assertEqual(self.dest.read_bytes(), b"ok")
                req, timeout = opener.requests[0]
                self.assertEqual(req.get_header("Authorization"), "Bearer token-from-github")
                self.assertEqual(timeout, bundle.DOWNLOAD_TIMEOUT_SECONDS)

    def test_gh_token_fallback_when_github_token_blank_or_missing(self):
        url = "https://github.com/joshlacal/catbird-android/releases/download/tag/asset.tar.gz"
        for env in (
            {"GH_TOKEN": "token-from-gh"},
            {"GITHUB_TOKEN": "   \t\n ", "GH_TOKEN": "  token-from-gh  "},
        ):
            with self.subTest(env=env):
                opener = _RecordingOpener([b"ok"])
                with mock.patch.dict(os.environ, env, clear=True):
                    bundle.download(url, self.dest, limit=1024, opener=opener, sleep=lambda _: None)
                self.assertEqual(opener.requests[0][0].get_header("Authorization"), "Bearer token-from-gh")

    def test_no_auth_header_when_tokens_unset_or_blank(self):
        url = "https://github.com/joshlacal/catbird-android/releases/download/tag/asset.tar.gz"
        for env in ({}, {"GITHUB_TOKEN": "   ", "GH_TOKEN": ""}):
            with self.subTest(env=env):
                opener = _RecordingOpener([b"ok"])
                with mock.patch.dict(os.environ, env, clear=True):
                    bundle.download(url, self.dest, limit=1024, opener=opener, sleep=lambda _: None)
                self.assertIsNone(opener.requests[0][0].get_header("Authorization"))

    def test_token_omitted_for_non_github_or_non_https_urls(self):
        for url in (
            "https://objects.githubusercontent.com/some/signed/asset.tar.gz",
            "https://example.com/asset.tar.gz",
            "https://evil-github.com/asset.tar.gz",
            "http://github.com/joshlacal/catbird-android/releases/download/tag/asset.tar.gz",
        ):
            with self.subTest(url=url):
                opener = _RecordingOpener([b"ok"])
                with mock.patch.dict(os.environ, {"GITHUB_TOKEN": "secret-test-token"}, clear=True):
                    bundle.download(url, self.dest, limit=1024, opener=opener, sleep=lambda _: None)
                self.assertIsNone(opener.requests[0][0].get_header("Authorization"))

    def test_redirect_handler_strips_auth_on_cross_host_and_downgrade_redirects(self):
        handler = bundle._CrossHostAuthStrippingRedirectHandler()
        orig = urllib.request.Request(
            "https://github.com/joshlacal/catbird-android/releases/download/tag/asset.tar.gz",
            headers={"Authorization": "Bearer secret-test-token", "User-Agent": "catbird-android-ci"},
        )
        cross_host = handler.redirect_request(
            orig,
            None,
            302,
            "Found",
            Message(),
            "https://objects.githubusercontent.com/signed-url/asset.tar.gz?token=abc",
        )
        self.assertIsNone(cross_host.get_header("Authorization"))
        self.assertEqual(cross_host.get_header("User-agent"), "catbird-android-ci")

        downgrade = handler.redirect_request(
            orig,
            None,
            302,
            "Found",
            Message(),
            "http://github.com/joshlacal/catbird-android/releases/download/tag/asset.tar.gz",
        )
        self.assertIsNone(downgrade.get_header("Authorization"))

        same_host = handler.redirect_request(
            orig,
            None,
            302,
            "Found",
            Message(),
            "https://github.com/joshlacal/catbird-android/releases/download/other/asset.tar.gz",
        )
        self.assertEqual(same_host.get_header("Authorization"), "Bearer secret-test-token")

    def test_retries_on_http_429_502_503_and_honors_capped_retry_after(self):
        url = "https://github.com/joshlacal/catbird-android/releases/download/tag/asset.tar.gz"
        opener = _RecordingOpener(
            [
                _http_error(url, 429, {"Retry-After": "3"}),
                _http_error(url, 502, {"Retry-After": "999"}),
                _http_error(url, 503, {"Retry-After": "not-a-number"}),
                b"bundle-bytes",
            ]
        )
        sleeps = []
        stderr = io.StringIO()
        with (
            mock.patch.dict(os.environ, {"GITHUB_TOKEN": "super-secret-value"}, clear=True),
            mock.patch("sys.stderr", stderr),
        ):
            bundle.download(url, self.dest, limit=1024, opener=opener, sleep=sleeps.append)

        self.assertEqual(self.dest.read_bytes(), b"bundle-bytes")
        self.assertEqual(len(opener.requests), 4)
        self.assertEqual(sleeps, [3.0, bundle.DOWNLOAD_MAX_RETRY_AFTER_SECONDS, 4.0])
        self.assertNotIn("super-secret-value", stderr.getvalue())

    def test_retries_on_url_error_and_timeout_error(self):
        url = "https://github.com/joshlacal/catbird-android/releases/download/tag/asset.tar.gz"
        opener = _RecordingOpener(
            [
                urllib.error.URLError("temporary dns failure"),
                TimeoutError("timed out"),
                b"recovered",
            ]
        )
        sleeps = []
        with mock.patch("sys.stderr", io.StringIO()):
            bundle.download(url, self.dest, limit=1024, opener=opener, sleep=sleeps.append)

        self.assertEqual(self.dest.read_bytes(), b"recovered")
        self.assertEqual(len(opener.requests), 3)
        self.assertEqual(sleeps, [1.0, 2.0])

    def test_fast_failure_on_non_retryable_4xx_errors(self):
        url = "https://github.com/joshlacal/catbird-android/releases/download/tag/asset.tar.gz"
        for code in (401, 403, 404):
            with self.subTest(code=code):
                opener = _RecordingOpener([_http_error(url, code)])
                sleeps = []
                with self.assertRaises(bundle.BundleError) as ctx:
                    bundle.download(url, self.dest, limit=1024, opener=opener, sleep=sleeps.append)
                self.assertIn(f"HTTP {code}", str(ctx.exception))
                self.assertEqual(len(opener.requests), 1)
                self.assertEqual(sleeps, [])

    def test_fast_failure_on_size_limit_exceeded(self):
        url = "https://github.com/joshlacal/catbird-android/releases/download/tag/asset.tar.gz"
        opener = _RecordingOpener([b"0123456789"])
        sleeps = []
        with self.assertRaises(bundle.BundleError) as ctx:
            bundle.download(url, self.dest, limit=4, opener=opener, sleep=sleeps.append)
        self.assertIn("exceeds 4 bytes", str(ctx.exception))
        self.assertEqual(len(opener.requests), 1)
        self.assertEqual(sleeps, [])
        self.assertFalse(self.dest.exists())

    def test_retry_exhaustion_raises_bundle_error_after_backoff(self):
        url = "https://github.com/joshlacal/catbird-android/releases/download/tag/asset.tar.gz"
        opener = _RecordingOpener([_http_error(url, 503) for _ in range(bundle.DOWNLOAD_MAX_ATTEMPTS)])
        sleeps = []
        stderr = io.StringIO()
        with (
            mock.patch.dict(os.environ, {"GITHUB_TOKEN": "never-log-this-token"}, clear=True),
            mock.patch("sys.stderr", stderr),
            self.assertRaises(bundle.BundleError) as ctx,
        ):
            bundle.download(url, self.dest, limit=1024, opener=opener, sleep=sleeps.append)

        self.assertIn("HTTP 503", str(ctx.exception))
        self.assertEqual(len(opener.requests), bundle.DOWNLOAD_MAX_ATTEMPTS)
        self.assertEqual(sleeps, [1.0, 2.0, 4.0])
        self.assertNotIn("never-log-this-token", stderr.getvalue())


if __name__ == "__main__":
    unittest.main()
