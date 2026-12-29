#!/usr/bin/env python3
"""Verify cryptographic signatures on Android release APK and AAB artifacts.

Checks both binaries in a single invocation and fails closed on any error:

1. Verifies the APK with ``apksigner verify --verbose --print-certs
   --min-sdk-version <N>`` (default ``26``, matching ``libs.versions.toml``)
   and extracts the signer certificate SHA-256 digest.
2. Verifies the AAB with ``jarsigner -verify -strict -verbose -certs``
   (failing on unsigned entries, signer errors, or unexpected verification
   warnings) and extracts the signer certificate SHA-256 digest via
   ``keytool -printcert -jarfile``.
3. Confirms the APK and AAB were signed by the exact same certificate.
4. Optionally confirms both match a signing keystore certificate
   (``--keystore`` + ``--key-alias`` + ``--storepass-env``) and/or an explicit
   ``--expected-sha256`` fingerprint.

Keystore passwords are read strictly from an environment variable
(``-storepass:env``) and are never printed to stdout or stderr.
"""

from __future__ import annotations

import argparse
from dataclasses import dataclass
import os
from pathlib import Path
import re
import secrets
import shutil
import subprocess
import sys
import tempfile

DEFAULT_MIN_SDK_VERSION = 26
DEFAULT_STOREPASS_ENV = "CATBIRD_RELEASE_STORE_PASSWORD"

_HEX_64_RE = re.compile(r"^[0-9a-f]{64}$")
_APKSIGNER_SHA256_RE = re.compile(
    # Build Tools 37 prints the APK signature scheme in place of a signer number.
    r"^\s*(?:Signer\s+#\d+|V\d+\.\d+\s+Signer:)\s+certificate\s+SHA-256\s+digest:\s*([0-9a-fA-F:]+)\s*$"
)
_KEYTOOL_SHA256_RE = re.compile(r"^\s*SHA256:\s*([0-9a-fA-F:]+)\s*$")
_PEM_BLOCK_RE = re.compile(
    r"-----BEGIN CERTIFICATE-----.*?-----END CERTIFICATE-----",
    re.DOTALL,
)

# Informational notices that JDK jarsigner emits for valid self-signed Android
# release/dry-run bundles (AGP/bundletool preserves POSIX permissions on Linux
# native libs, does not embed a TSA timestamp, and dry-run uses a 2-day cert).
_BENIGN_JARSIGNER_WARNING_PREFIXES = (
    "POSIX file permission and/or symlink attributes detected.",
    "This jar contains signatures that do not include a timestamp.",
    "This jar contains entries whose signer certificate will expire within six months.",
)


class VerificationError(RuntimeError):
    """Raised when signature verification fails or cannot be completed."""


@dataclass(frozen=True)
class VerificationResult:
    apk_sha256: str
    aab_sha256: str
    keystore_sha256: str | None = None
    expected_sha256: str | None = None


def normalize_sha256(raw: str) -> str:
    """Normalize a hex or colon-separated SHA-256 digest to 64 lowercase hex chars."""
    cleaned = raw.strip().replace(":", "").replace(" ", "").lower()
    if not _HEX_64_RE.fullmatch(cleaned):
        raise VerificationError(
            f"invalid SHA-256 fingerprint {raw!r}: expected 64 hexadecimal characters"
        )
    return cleaned


def _scrub_secrets(text: str, secrets_to_scrub: tuple[str, ...]) -> str:
    scrubbed = text
    for secret in secrets_to_scrub:
        if secret:
            scrubbed = scrubbed.replace(secret, "[REDACTED]")
    return scrubbed


def _version_sort_key(name: str) -> tuple[int, ...]:
    nums = re.findall(r"\d+", name)
    return tuple(int(n) for n in nums) if nums else (0,)


def find_apksigner(explicit_path: str | None = None) -> str:
    """Locate the Android SDK ``apksigner`` executable or fail closed."""
    if explicit_path:
        path = Path(explicit_path)
        if path.is_file() and os.access(path, os.X_OK):
            return str(path)
        raise VerificationError(f"apksigner not found or not executable: {explicit_path}")

    env_override = os.environ.get("APKSIGNER")
    if env_override:
        path = Path(env_override)
        if path.is_file() and os.access(path, os.X_OK):
            return str(path)
        raise VerificationError(f"APKSIGNER not found or not executable: {env_override}")

    on_path = shutil.which("apksigner")
    if on_path:
        return on_path

    candidates: list[tuple[tuple[int, ...], str, Path]] = []
    for sdk_var in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        sdk_root = os.environ.get(sdk_var)
        if not sdk_root:
            continue
        build_tools = Path(sdk_root) / "build-tools"
        if not build_tools.is_dir():
            continue
        for entry in build_tools.iterdir():
            if not entry.is_dir():
                continue
            tool = entry / "apksigner"
            if tool.is_file() and os.access(tool, os.X_OK):
                candidates.append((_version_sort_key(entry.name), entry.name, tool))

    if candidates:
        candidates.sort(key=lambda item: (item[0], item[1]))
        return str(candidates[-1][2])

    raise VerificationError(
        "apksigner not found on PATH or under ANDROID_HOME/ANDROID_SDK_ROOT build-tools"
    )


def find_jdk_tool(tool_name: str, explicit_path: str | None = None) -> str:
    """Locate a JDK CLI tool (``jarsigner`` or ``keytool``) or fail closed."""
    if explicit_path:
        path = Path(explicit_path)
        if path.is_file() and os.access(path, os.X_OK):
            return str(path)
        raise VerificationError(f"{tool_name} not found or not executable: {explicit_path}")

    on_path = shutil.which(tool_name)
    if on_path:
        return on_path

    java_home = os.environ.get("JAVA_HOME")
    if java_home:
        candidate = Path(java_home) / "bin" / tool_name
        if candidate.is_file() and os.access(candidate, os.X_OK):
            return str(candidate)

    raise VerificationError(f"{tool_name} not found on PATH or under JAVA_HOME/bin")


def _run_tool(
    cmd: list[str],
    *,
    env: dict[str, str] | None = None,
    secrets_to_scrub: tuple[str, ...] = (),
) -> subprocess.CompletedProcess[str]:
    run_env = os.environ.copy() if env is None else env.copy()
    run_env.setdefault("LC_ALL", "C")
    run_env.setdefault("LANG", "C")
    try:
        return subprocess.run(
            cmd,
            env=run_env,
            capture_output=True,
            text=True,
            check=False,
        )
    except FileNotFoundError as exc:
        raise VerificationError(f"required tool not found: {cmd[0]}") from exc
    except OSError as exc:
        msg = _scrub_secrets(str(exc), secrets_to_scrub)
        raise VerificationError(f"failed to execute {cmd[0]}: {msg}") from exc


def _format_failure_details(
    proc: subprocess.CompletedProcess[str],
    secrets_to_scrub: tuple[str, ...] = (),
) -> str:
    combined = "\n".join(part for part in (proc.stdout.strip(), proc.stderr.strip()) if part)
    scrubbed = _scrub_secrets(combined, secrets_to_scrub)
    return scrubbed if scrubbed else f"exit code {proc.returncode}"


def parse_apksigner_sha256(output: str) -> str:
    """Validate ``apksigner verify --verbose --print-certs`` stdout and extract SHA-256."""
    lines = [line.strip() for line in output.splitlines()]
    if "Verifies" not in lines:
        raise VerificationError("apksigner verify output did not confirm 'Verifies'")

    digests: list[str] = []
    for line in output.splitlines():
        match = _APKSIGNER_SHA256_RE.match(line)
        if match:
            digests.append(normalize_sha256(match.group(1)))

    if not digests:
        raise VerificationError("apksigner verify output did not contain a certificate SHA-256 digest")

    unique = list(dict.fromkeys(digests))
    if len(unique) != 1:
        raise VerificationError(
            f"apksigner reported multiple distinct signer certificates: {', '.join(unique)}"
        )
    return unique[0]


def verify_apk(apk_path: Path, apksigner: str, min_sdk_version: int) -> str:
    """Verify an APK with ``apksigner`` and return its signer certificate SHA-256."""
    cmd = [
        apksigner,
        "verify",
        "--verbose",
        "--print-certs",
        "--min-sdk-version",
        str(min_sdk_version),
        str(apk_path),
    ]
    proc = _run_tool(cmd)
    if proc.returncode != 0:
        details = _format_failure_details(proc)
        raise VerificationError(
            f"APK signature verification failed (exit {proc.returncode}): {details}"
        )
    return parse_apksigner_sha256(proc.stdout)


def parse_keytool_cert_sha256(output: str, source_label: str) -> str:
    """Extract the leaf signer certificate SHA-256 digest from ``keytool`` output."""
    if "not a signed jar file" in output.lower():
        raise VerificationError(f"{source_label} is not a signed JAR/AAB archive")

    # Prefer the leaf certificate (Certificate #1 / Certificate[1]) for each signer
    # so certificate chains don't confuse signer vs CA fingerprints.
    digests: list[str] = []
    in_non_leaf_cert = False
    for line in output.splitlines():
        stripped = line.strip()
        if re.match(r"^Certificate\s*(?:#|\[)(\d+)", stripped):
            cert_num = int(re.match(r"^Certificate\s*(?:#|\[)(\d+)", stripped).group(1))
            in_non_leaf_cert = cert_num != 1
            continue
        if in_non_leaf_cert:
            continue
        match = _KEYTOOL_SHA256_RE.match(line)
        if match:
            digests.append(normalize_sha256(match.group(1)))

    if not digests:
        raise VerificationError(f"could not extract SHA-256 certificate fingerprint from {source_label}")

    unique = list(dict.fromkeys(digests))
    if len(unique) != 1:
        raise VerificationError(
            f"{source_label} contains multiple distinct signer certificates: {', '.join(unique)}"
        )
    return unique[0]


def validate_jarsigner_output(output: str) -> None:
    """Validate ``jarsigner -verify -strict -verbose -certs`` stdout, failing closed."""
    lower = output.lower()
    if "jar is unsigned" in lower:
        raise VerificationError("AAB archive is unsigned")
    if "unsigned entries" in lower:
        raise VerificationError("AAB archive contains unsigned entries")

    lines = output.splitlines()
    stripped_lines = [line.strip() for line in lines]

    if "jar verified." not in stripped_lines:
        raise VerificationError("jarsigner did not report 'jar verified.'")

    # Fail closed on any Error: section or any non-benign Warning: line.
    section: str | None = None
    errors: list[str] = []
    unexpected_warnings: list[str] = []

    for line in lines:
        stripped = line.strip()
        if not stripped:
            section = None
            continue
        if stripped == "Error:":
            section = "error"
            continue
        if stripped == "Warning:":
            section = "warning"
            continue
        if section == "error":
            errors.append(stripped)
        elif section == "warning":
            if not any(stripped.startswith(prefix) for prefix in _BENIGN_JARSIGNER_WARNING_PREFIXES):
                unexpected_warnings.append(stripped)

    if errors:
        raise VerificationError(f"jarsigner reported verification errors: {'; '.join(errors)}")
    if unexpected_warnings:
        raise VerificationError(
            f"jarsigner reported verification warnings: {'; '.join(unexpected_warnings)}"
        )


def _extract_aab_sha256(aab_path: Path, keytool: str) -> str:
    proc = _run_tool([keytool, "-printcert", "-jarfile", str(aab_path)])
    if proc.returncode != 0:
        details = _format_failure_details(proc)
        raise VerificationError(
            f"failed to read AAB signing certificate (exit {proc.returncode}): {details}"
        )
    return parse_keytool_cert_sha256(proc.stdout, f"AAB ({aab_path.name})")


def _build_temp_truststore_from_aab(
    aab_path: Path,
    keytool: str,
    temp_dir: Path,
    storepass_env: str,
    env: dict[str, str],
    secrets_to_scrub: tuple[str, ...],
) -> Path:
    proc = _run_tool([keytool, "-printcert", "-rfc", "-jarfile", str(aab_path)])
    if proc.returncode != 0:
        details = _format_failure_details(proc, secrets_to_scrub)
        raise VerificationError(
            f"failed to extract AAB certificate PEM (exit {proc.returncode}): {details}"
        )

    pem_blocks = _PEM_BLOCK_RE.findall(proc.stdout)
    if not pem_blocks:
        raise VerificationError(f"AAB ({aab_path.name}) does not contain a signer certificate")

    truststore_path = temp_dir / "aab-truststore.p12"
    for idx, pem in enumerate(pem_blocks, start=1):
        pem_file = temp_dir / f"signer-{idx}.pem"
        pem_file.write_text(pem + "\n", encoding="utf-8")
        imp = _run_tool(
            [
                keytool,
                "-importcert",
                "-noprompt",
                "-trustcacerts",
                "-storetype",
                "PKCS12",
                "-keystore",
                str(truststore_path),
                "-storepass:env",
                storepass_env,
                "-alias",
                f"signer-{idx}",
                "-file",
                str(pem_file),
            ],
            env=env,
            secrets_to_scrub=secrets_to_scrub,
        )
        if imp.returncode != 0:
            details = _format_failure_details(imp, secrets_to_scrub)
            raise VerificationError(
                f"failed to prepare temporary AAB truststore (exit {imp.returncode}): {details}"
            )
    return truststore_path


def verify_aab(
    aab_path: Path,
    jarsigner: str,
    keytool: str,
    *,
    keystore_path: Path | None = None,
    key_alias: str | None = None,
    storepass_env: str | None = None,
    secrets_to_scrub: tuple[str, ...] = (),
) -> str:
    """Verify an AAB with ``jarsigner -verify -strict -verbose -certs`` and return SHA-256."""
    aab_sha256 = _extract_aab_sha256(aab_path, keytool)

    if keystore_path is not None:
        assert key_alias is not None and storepass_env is not None
        cmd = [
            jarsigner,
            "-verify",
            "-strict",
            "-verbose",
            "-certs",
            "-keystore",
            str(keystore_path),
            "-storepass:env",
            storepass_env,
            str(aab_path),
            key_alias,
        ]
        proc = _run_tool(cmd, secrets_to_scrub=secrets_to_scrub)
    else:
        with tempfile.TemporaryDirectory(prefix="catbird-aab-verify-") as td:
            tmp_env_var = "CATBIRD_VERIFY_TMP_TRUSTPASS"
            tmp_pass = secrets.token_hex(24)
            run_env = os.environ.copy()
            run_env[tmp_env_var] = tmp_pass
            scrub = secrets_to_scrub + (tmp_pass,)
            truststore_path = _build_temp_truststore_from_aab(
                aab_path,
                keytool,
                Path(td),
                tmp_env_var,
                run_env,
                scrub,
            )
            cmd = [
                jarsigner,
                "-verify",
                "-strict",
                "-verbose",
                "-certs",
                "-keystore",
                str(truststore_path),
                "-storepass:env",
                tmp_env_var,
                str(aab_path),
            ]
            proc = _run_tool(cmd, env=run_env, secrets_to_scrub=scrub)

    if proc.returncode != 0:
        details = _format_failure_details(proc, secrets_to_scrub)
        raise VerificationError(
            f"AAB signature verification failed (exit {proc.returncode}): {details}"
        )

    validate_jarsigner_output(proc.stdout)
    return aab_sha256


def read_keystore_sha256(
    keystore_path: Path,
    key_alias: str,
    storepass_env: str,
    keytool: str,
    secrets_to_scrub: tuple[str, ...] = (),
) -> str:
    """Extract the leaf certificate SHA-256 fingerprint for ``key_alias`` in ``keystore_path``."""
    cmd = [
        keytool,
        "-list",
        "-v",
        "-keystore",
        str(keystore_path),
        "-alias",
        key_alias,
        "-storepass:env",
        storepass_env,
    ]
    proc = _run_tool(cmd, secrets_to_scrub=secrets_to_scrub)
    if proc.returncode != 0:
        details = _format_failure_details(proc, secrets_to_scrub)
        raise VerificationError(
            f"failed to inspect keystore certificate (exit {proc.returncode}): {details}"
        )
    return parse_keytool_cert_sha256(proc.stdout, f"keystore ({keystore_path.name})")


def verify_release_signatures(
    *,
    apk_path: Path,
    aab_path: Path,
    min_sdk_version: int = DEFAULT_MIN_SDK_VERSION,
    expected_sha256: str | None = None,
    keystore_path: Path | None = None,
    key_alias: str | None = None,
    storepass_env: str = DEFAULT_STOREPASS_ENV,
    apksigner_path: str | None = None,
    jarsigner_path: str | None = None,
    keytool_path: str | None = None,
) -> VerificationResult:
    """Run end-to-end release signature verification on an APK and AAB pair."""
    if min_sdk_version < 1:
        raise VerificationError(f"--min-sdk-version must be >= 1, got {min_sdk_version}")
    if not apk_path.is_file():
        raise VerificationError(f"APK file not found: {apk_path}")
    if not aab_path.is_file():
        raise VerificationError(f"AAB file not found: {aab_path}")

    normalized_expected: str | None = None
    if expected_sha256 is not None:
        normalized_expected = normalize_sha256(expected_sha256)

    secrets_to_scrub: tuple[str, ...] = ()
    if keystore_path is not None:
        if not keystore_path.is_file():
            raise VerificationError(f"keystore file not found: {keystore_path}")
        if not key_alias:
            raise VerificationError("--key-alias is required when --keystore is specified")
        storepass = os.environ.get(storepass_env, "")
        if not storepass:
            raise VerificationError(
                f"environment variable {storepass_env!r} must be set when --keystore is specified"
            )
        secrets_to_scrub = (storepass,)
    elif key_alias is not None:
        raise VerificationError("--key-alias requires --keystore")

    apksigner = find_apksigner(apksigner_path)
    jarsigner = find_jdk_tool("jarsigner", jarsigner_path)
    keytool = find_jdk_tool("keytool", keytool_path)

    apk_sha256 = verify_apk(apk_path, apksigner, min_sdk_version)
    aab_sha256 = verify_aab(
        aab_path,
        jarsigner,
        keytool,
        keystore_path=keystore_path,
        key_alias=key_alias,
        storepass_env=storepass_env if keystore_path is not None else None,
        secrets_to_scrub=secrets_to_scrub,
    )

    if apk_sha256 != aab_sha256:
        raise VerificationError(
            "APK and AAB signing certificate SHA-256 fingerprints do not match: "
            f"APK={apk_sha256} vs AAB={aab_sha256}"
        )

    keystore_sha256: str | None = None
    if keystore_path is not None:
        assert key_alias is not None
        keystore_sha256 = read_keystore_sha256(
            keystore_path,
            key_alias,
            storepass_env,
            keytool,
            secrets_to_scrub=secrets_to_scrub,
        )
        if apk_sha256 != keystore_sha256:
            raise VerificationError(
                "artifact signing certificate SHA-256 does not match keystore: "
                f"artifacts={apk_sha256} vs keystore={keystore_sha256}"
            )

    if normalized_expected is not None and apk_sha256 != normalized_expected:
        raise VerificationError(
            "artifact signing certificate SHA-256 does not match expected fingerprint: "
            f"artifacts={apk_sha256} vs expected={normalized_expected}"
        )

    return VerificationResult(
        apk_sha256=apk_sha256,
        aab_sha256=aab_sha256,
        keystore_sha256=keystore_sha256,
        expected_sha256=normalized_expected,
    )


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="Verify cryptographic signatures of release APK and AAB artifacts."
    )
    parser.add_argument("--apk", required=True, help="Path to the release APK file")
    parser.add_argument("--aab", required=True, help="Path to the release AAB file")
    parser.add_argument(
        "--min-sdk-version",
        type=int,
        default=DEFAULT_MIN_SDK_VERSION,
        help=f"Minimum Android SDK version for apksigner verify (default: {DEFAULT_MIN_SDK_VERSION})",
    )
    parser.add_argument(
        "--expected-sha256",
        help="Optional expected signing certificate SHA-256 fingerprint (hex or colon-separated)",
    )
    parser.add_argument(
        "--keystore",
        help="Optional path to signing keystore to verify against",
    )
    parser.add_argument(
        "--key-alias",
        help="Key alias inside --keystore (required when --keystore is passed)",
    )
    parser.add_argument(
        "--storepass-env",
        default=DEFAULT_STOREPASS_ENV,
        help=f"Environment variable holding the keystore password (default: {DEFAULT_STOREPASS_ENV})",
    )
    parser.add_argument(
        "--github-output",
        help="Optional $GITHUB_OUTPUT file path to append signing_cert_sha256=<digest>",
    )
    parser.add_argument("--apksigner", help="Optional explicit path to apksigner")
    parser.add_argument("--jarsigner", help="Optional explicit path to jarsigner")
    parser.add_argument("--keytool", help="Optional explicit path to keytool")
    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    try:
        result = verify_release_signatures(
            apk_path=Path(args.apk),
            aab_path=Path(args.aab),
            min_sdk_version=args.min_sdk_version,
            expected_sha256=args.expected_sha256,
            keystore_path=Path(args.keystore) if args.keystore else None,
            key_alias=args.key_alias,
            storepass_env=args.storepass_env,
            apksigner_path=args.apksigner,
            jarsigner_path=args.jarsigner,
            keytool_path=args.keytool,
        )
    except VerificationError as exc:
        print(f"verify_release_signatures: {exc}", file=sys.stderr)
        return 1

    print(f"APK SHA-256: {result.apk_sha256}")
    print(f"AAB SHA-256: {result.aab_sha256}")
    if result.keystore_sha256 is not None:
        print(f"Keystore SHA-256: {result.keystore_sha256}")
    if result.expected_sha256 is not None:
        print(f"Expected SHA-256: {result.expected_sha256}")
    print(f"Signature verification passed (min-sdk-version={args.min_sdk_version}).")

    if args.github_output:
        with open(args.github_output, "a", encoding="utf-8") as fh:
            fh.write(f"signing_cert_sha256={result.apk_sha256}\n")

    return 0


if __name__ == "__main__":
    sys.exit(main())
