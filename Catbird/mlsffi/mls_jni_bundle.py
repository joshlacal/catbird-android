#!/usr/bin/env python3
"""Provision the four ``libcatbird_mls.so`` ABI libraries from a prebuilt bundle.

The JNI libraries are not tracked (``/src/main/jniLibs/`` is gitignored: ~186 MB
of stripped binaries), but ``native-packaged-manifest.json`` *is* tracked and
records the exact byte count and SHA-256 of every library. That committed
manifest is the trust anchor: a bundle is only installed when every file in it
matches the manifest bit for bit, so a tampered or stale release asset, cache
entry or local file fails closed. ``:mlsffi:verifyMlsJniBundle`` and
``MlsffiArtifactCoherenceTest`` then re-check the same digests in Gradle.

The bundle for a manifest is a deterministic ``.tar.gz`` holding
``<abi>/libcatbird_mls.so`` for the four ABIs, published as the single asset of
the GitHub Release tagged ``mls-jni-<build_id>`` in ``joshlacal/catbird-android``.
``build_id`` comes from the manifest, so a regen (new manifest) names a new
release and an old one can never satisfy it.

Commands:

* ``verify``  check the installed libraries against the manifest.
* ``fetch``   no-op when ``verify`` passes; otherwise download the bundle (or
              read ``--archive``), verify every member and install atomically.
* ``pack``    build the bundle from installed, verified libraries (maintainer
              side, after ``regenerate.sh``). It never publishes; it prints the
              ``gh release create`` command for a maintainer to run.
"""

import argparse
import gzip
import hashlib
import io
import json
import math
import os
import shutil
import sys
import tarfile
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

MODULE_DIR = Path(__file__).resolve().parent
DEFAULT_MANIFEST = MODULE_DIR / "native-packaged-manifest.json"
DEFAULT_JNILIBS = MODULE_DIR / "src" / "main" / "jniLibs"
DEFAULT_REPO = "joshlacal/catbird-android"
LIB_NAME = "libcatbird_mls.so"
CHUNK = 1 << 20
GITHUB_AUTH_HOSTS = frozenset({"github.com", "api.github.com"})
DOWNLOAD_TIMEOUT_SECONDS = 120
DOWNLOAD_MAX_ATTEMPTS = 4
DOWNLOAD_BACKOFF_BASE_SECONDS = 1.0
DOWNLOAD_MAX_RETRY_AFTER_SECONDS = 60.0


class BundleError(Exception):
    pass


def load_expected(manifest_path):
    """Return ``(build_id, {abi: (bytes, sha256)})`` from the packaged manifest."""
    try:
        manifest = json.loads(Path(manifest_path).read_text())
    except (OSError, ValueError) as exc:
        raise BundleError(f"cannot read manifest {manifest_path}: {exc}") from exc
    build_id = manifest.get("build_id")
    abis = manifest.get("abis")
    artifacts = manifest.get("artifacts")
    if not isinstance(build_id, str) or not build_id.strip():
        raise BundleError("manifest has no build_id")
    if not all(c.isalnum() or c == "-" for c in build_id):
        raise BundleError(f"manifest build_id {build_id!r} is not [A-Za-z0-9-]")
    if not isinstance(abis, list) or not abis or not isinstance(artifacts, dict):
        raise BundleError("manifest is missing 'abis' or 'artifacts'")
    expected = {}
    for abi in abis:
        entry = artifacts.get(f"src/main/jniLibs/{abi}/{LIB_NAME}")
        if not isinstance(entry, dict):
            raise BundleError(f"manifest has no artifact entry for {abi}")
        size, sha = entry.get("bytes"), entry.get("sha256")
        if not isinstance(size, int) or size <= 0 or not isinstance(sha, str) or len(sha) != 64:
            raise BundleError(f"manifest entry for {abi} is malformed")
        expected[abi] = (size, sha.lower())
    return build_id, expected


def release_tag(build_id):
    return f"mls-jni-{build_id}"


def asset_name(build_id):
    return f"catbird-mls-jni-{build_id}.tar.gz"


def asset_url(repo, build_id):
    return f"https://github.com/{repo}/releases/download/{release_tag(build_id)}/{asset_name(build_id)}"


def sha256_file(path):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for block in iter(lambda: handle.read(CHUNK), b""):
            digest.update(block)
    return digest.hexdigest()


def verify_dir(root, expected):
    """Return a list of human-readable failures (empty == verified)."""
    failures = []
    for abi, (size, sha) in sorted(expected.items()):
        lib = Path(root) / abi / LIB_NAME
        if not lib.is_file() or lib.is_symlink():
            failures.append(f"missing {abi}/{LIB_NAME}")
        elif lib.stat().st_size != size:
            failures.append(f"size mismatch for {abi}: expected {size}, found {lib.stat().st_size}")
        elif sha256_file(lib) != sha:
            failures.append(f"SHA-256 mismatch for {abi}: expected {sha}")
    return failures


def extract_verified(archive, expected, dest):
    """Extract exactly the expected members of ``archive`` into ``dest``.

    Rejects any member that is not ``<abi>/libcatbird_mls.so`` for a manifest
    ABI (no links, devices, absolute or ``..`` paths), oversize members and
    duplicates, then verifies every extracted file against the manifest.
    """
    wanted = {f"{abi}/{LIB_NAME}": abi for abi in expected}
    seen = set()
    try:
        with tarfile.open(archive, "r:gz") as tar:
            for member in tar:
                name = member.name
                if member.isdir() and name.rstrip("/") in expected:
                    continue
                abi = wanted.get(name)
                if abi is None or not member.isfile():
                    raise BundleError(f"unexpected archive member {name!r}")
                if name in seen:
                    raise BundleError(f"duplicate archive member {name!r}")
                if member.size != expected[abi][0]:
                    raise BundleError(
                        f"archive member {name} is {member.size} bytes, manifest expects {expected[abi][0]}"
                    )
                seen.add(name)
                target = Path(dest) / abi / LIB_NAME
                target.parent.mkdir(parents=True, exist_ok=True)
                source = tar.extractfile(member)
                with source, open(target, "wb") as out:
                    shutil.copyfileobj(source, out, CHUNK)
    except (tarfile.TarError, OSError, EOFError) as exc:
        raise BundleError(f"cannot read bundle {archive}: {exc}") from exc
    missing = sorted(set(wanted) - seen)
    if missing:
        raise BundleError(f"bundle is missing {', '.join(missing)}")
    failures = verify_dir(dest, expected)
    if failures:
        raise BundleError("bundle does not match the manifest: " + "; ".join(failures))


def _github_token():
    """Return a non-blank GitHub token from GITHUB_TOKEN or GH_TOKEN, if set."""
    for name in ("GITHUB_TOKEN", "GH_TOKEN"):
        value = os.environ.get(name)
        if value is not None:
            token = value.strip()
            if token:
                return token
    return None


def _should_attach_github_auth(url):
    parsed = urllib.parse.urlsplit(url)
    return parsed.scheme.lower() == "https" and (parsed.hostname or "").lower() in GITHUB_AUTH_HOSTS


class _CrossHostAuthStrippingRedirectHandler(urllib.request.HTTPRedirectHandler):
    """Strip Authorization when redirecting to a different host, port, or non-HTTPS URL."""

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        redirected = super().redirect_request(req, fp, code, msg, headers, newurl)
        if redirected is None:
            return None
        src = urllib.parse.urlsplit(req.full_url)
        dst = urllib.parse.urlsplit(redirected.full_url)
        src_host = (src.hostname or "").lower()
        dst_host = (dst.hostname or "").lower()
        if dst.scheme.lower() != "https" or dst_host != src_host or dst.port != src.port:
            for key in [k for k in redirected.headers if k.lower() == "authorization"]:
                redirected.remove_header(key)
            for key in [k for k in redirected.unredirected_hdrs if k.lower() == "authorization"]:
                redirected.remove_header(key)
        return redirected


def _is_retryable_http_status(code):
    return code == 429 or 500 <= code < 600


def _retry_delay(
    attempt,
    retry_after=None,
    backoff_base=DOWNLOAD_BACKOFF_BASE_SECONDS,
    max_retry_after=DOWNLOAD_MAX_RETRY_AFTER_SECONDS,
):
    if retry_after is not None:
        try:
            parsed = float(str(retry_after).strip())
        except ValueError:
            parsed = None
        if parsed is not None and math.isfinite(parsed) and parsed >= 0:
            return min(parsed, max_retry_after)
    return backoff_base * (2 ** (attempt - 1))


def download(
    url,
    dest,
    limit,
    *,
    max_attempts=DOWNLOAD_MAX_ATTEMPTS,
    backoff_base=DOWNLOAD_BACKOFF_BASE_SECONDS,
    opener=None,
    sleep=None,
):
    if max_attempts < 1:
        raise ValueError("max_attempts must be >= 1")
    headers = {"User-Agent": "catbird-android-ci"}
    token = _github_token()
    if token and _should_attach_github_auth(url):
        headers["Authorization"] = f"Bearer {token}"

    active_opener = (
        opener if opener is not None else urllib.request.build_opener(_CrossHostAuthStrippingRedirectHandler())
    )
    sleep_fn = time.sleep if sleep is None else sleep

    for attempt in range(1, max_attempts + 1):
        request = urllib.request.Request(url, headers=dict(headers))
        try:
            with active_opener.open(request, timeout=DOWNLOAD_TIMEOUT_SECONDS) as response, open(dest, "wb") as out:
                total = 0
                for block in iter(lambda: response.read(CHUNK), b""):
                    total += len(block)
                    if total > limit:
                        raise BundleError(f"download exceeds {limit} bytes; refusing {url}")
                    out.write(block)
            return
        except BundleError:
            Path(dest).unlink(missing_ok=True)
            raise
        except urllib.error.HTTPError as exc:
            retry_after = exc.headers.get("Retry-After") if exc.headers is not None else None
            try:
                exc.close()
            except Exception:
                pass
            if not _is_retryable_http_status(exc.code) or attempt == max_attempts:
                Path(dest).unlink(missing_ok=True)
                raise BundleError(f"HTTP {exc.code} fetching {url}") from exc
            delay = _retry_delay(attempt, retry_after=retry_after, backoff_base=backoff_base)
            print(
                f"mls_jni_bundle: HTTP {exc.code} fetching {url} "
                f"(attempt {attempt}/{max_attempts}); retrying in {delay:g}s",
                file=sys.stderr,
            )
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            if attempt == max_attempts:
                Path(dest).unlink(missing_ok=True)
                raise BundleError(f"cannot fetch {url}: {exc}") from exc
            delay = _retry_delay(attempt, backoff_base=backoff_base)
            print(
                f"mls_jni_bundle: transient error fetching {url}: {exc} "
                f"(attempt {attempt}/{max_attempts}); retrying in {delay:g}s",
                file=sys.stderr,
            )
        sleep_fn(delay)


def install(staged, jnilibs, expected):
    """Replace each ABI directory under ``jnilibs`` with the verified staged copy."""
    jnilibs = Path(jnilibs)
    jnilibs.mkdir(parents=True, exist_ok=True)
    for abi in sorted(expected):
        target_dir = jnilibs / abi
        old = jnilibs / f".{abi}.old"
        if old.exists():
            shutil.rmtree(old)
        if target_dir.exists():
            target_dir.rename(old)
        shutil.move(str(Path(staged) / abi), str(target_dir))
        (target_dir / LIB_NAME).chmod(0o444)
        if old.exists():
            shutil.rmtree(old)


def missing_bundle_help(repo, build_id):
    return (
        f"No usable MLS JNI bundle for build_id {build_id}.\n"
        f"Expected release asset: {asset_url(repo, build_id)}\n"
        "A maintainer with the matching regenerate.sh output must publish it once:\n"
        "  cd android/Catbird/mlsffi && python3 mls_jni_bundle.py pack --out <dir>\n"
        "then run the 'gh release create' command that pack prints."
    )


def cmd_verify(args):
    _, expected = load_expected(args.manifest)
    failures = verify_dir(args.jnilibs, expected)
    for failure in failures:
        print(f"mls_jni_bundle: {failure}", file=sys.stderr)
    if failures:
        return 1
    print(f"mls_jni_bundle: {len(expected)} ABI libraries match {Path(args.manifest).name}")
    return 0


def cmd_fetch(args):
    build_id, expected = load_expected(args.manifest)
    if not verify_dir(args.jnilibs, expected):
        print("mls_jni_bundle: installed libraries already match the manifest")
        return 0
    limit = 2 * sum(size for size, _ in expected.values())
    with tempfile.TemporaryDirectory(prefix="mls-jni-") as tmp:
        archive = Path(args.archive) if args.archive else Path(tmp) / asset_name(build_id)
        try:
            if not args.archive:
                url = args.url or asset_url(args.repo, build_id)
                print(f"mls_jni_bundle: downloading {url}")
                download(url, archive, limit)
            staged = Path(tmp) / "staged"
            extract_verified(archive, expected, staged)
        except BundleError as exc:
            print(f"mls_jni_bundle: ERROR: {exc}", file=sys.stderr)
            print(missing_bundle_help(args.repo, build_id), file=sys.stderr)
            return 1
        install(staged, args.jnilibs, expected)
    failures = verify_dir(args.jnilibs, expected)
    if failures:
        print("mls_jni_bundle: ERROR after install: " + "; ".join(failures), file=sys.stderr)
        return 1
    print(f"mls_jni_bundle: installed {len(expected)} verified ABI libraries for build_id {build_id}")
    return 0


def write_bundle(jnilibs, expected, out_path):
    """Write a byte-reproducible bundle (fixed order, mtime, owner, mode)."""
    raw = io.BytesIO()
    with tarfile.open(fileobj=raw, mode="w", format=tarfile.PAX_FORMAT) as tar:
        for abi in sorted(expected):
            lib = Path(jnilibs) / abi / LIB_NAME
            info = tarfile.TarInfo(f"{abi}/{LIB_NAME}")
            info.size = lib.stat().st_size
            info.mode = 0o644
            info.mtime = 0
            info.uid = info.gid = 0
            info.uname = info.gname = ""
            with open(lib, "rb") as handle:
                tar.addfile(info, handle)
    with open(out_path, "wb") as out, gzip.GzipFile(filename="", mode="wb", fileobj=out, mtime=0) as gz:
        gz.write(raw.getvalue())


def cmd_pack(args):
    build_id, expected = load_expected(args.manifest)
    failures = verify_dir(args.jnilibs, expected)
    if failures:
        for failure in failures:
            print(f"mls_jni_bundle: {failure}", file=sys.stderr)
        print("mls_jni_bundle: refusing to pack libraries that do not match the manifest", file=sys.stderr)
        return 1
    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)
    bundle = out_dir / asset_name(build_id)
    write_bundle(args.jnilibs, expected, bundle)
    digest = sha256_file(bundle)
    (out_dir / f"{bundle.name}.sha256").write_text(f"{digest}  {bundle.name}\n")
    print(f"mls_jni_bundle: wrote {bundle} ({bundle.stat().st_size} bytes, sha256 {digest})")
    print("Publish once (maintainer action; release assets are immutable by convention):")
    print(
        f"  gh release create {release_tag(build_id)} --repo {args.repo} --prerelease "
        f"--title 'MLS JNI bundle {build_id}' --notes 'libcatbird_mls.so for native-packaged-manifest.json "
        f"build_id {build_id}' '{bundle}' '{bundle}.sha256'"
    )
    return 0


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    parser.add_argument("--manifest", default=str(DEFAULT_MANIFEST))
    parser.add_argument("--jnilibs", default=str(DEFAULT_JNILIBS))
    parser.add_argument("--repo", default=DEFAULT_REPO)
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("verify")
    fetch = sub.add_parser("fetch")
    source = fetch.add_mutually_exclusive_group()
    source.add_argument("--archive", help="install from a local bundle instead of downloading")
    source.add_argument("--url", help="override the release asset URL")
    pack = sub.add_parser("pack")
    pack.add_argument("--out", required=True)
    args = parser.parse_args(argv)
    try:
        return {"verify": cmd_verify, "fetch": cmd_fetch, "pack": cmd_pack}[args.command](args)
    except BundleError as exc:
        print(f"mls_jni_bundle: ERROR: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
