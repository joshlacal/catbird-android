#!/usr/bin/env python3
"""Derive the Android versionName / versionCode for a release build.

Tag builds (``--tag vX.Y.Z[-alpha.N|-beta.N|-rc.N]``) get a strictly monotonic
versionCode, so every prerelease of X.Y.Z sorts below X.Y.Z itself and above
everything from X.Y.(Z-1)::

    versionCode = (X * 10000 + Y * 100 + Z) * 1000 + channel
    channel     = 100 + N (alpha.N), 200 + N (beta.N), 300 + N (rc.N), 999 (final)

Bounds: 0 <= X <= 209, 0 <= Y, Z, N <= 99, and X.Y.Z != 0.0.0. The largest
code, v209.99.99, is 2,099,999,999: under Google Play's 2,100,000,000 ceiling
and Android's Int.MAX_VALUE. Any other prerelease label (``-dev.1``, ``-beta``
without a number, build metadata) is rejected rather than collapsed onto the
final code.

Manual builds (``--version-name`` + ``--version-code``) take an explicit code,
validated to the same 1..2,100,000,000 range.

Prints ``version_name=…``, ``version_code=…`` and ``is_prerelease=…`` lines for
``$GITHUB_OUTPUT``; exits non-zero with a message on invalid input.
"""

import argparse
import re
import sys

MAX_MAJOR = 209
PLAY_MAX_VERSION_CODE = 2_100_000_000
CHANNEL_BASE = {"alpha": 100, "beta": 200, "rc": 300}
FINAL_CHANNEL = 999

TAG_RE = re.compile(r"v(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(?:-(alpha|beta|rc)\.(0|[1-9][0-9]*))?")
NAME_RE = re.compile(r"(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(-[0-9A-Za-z.-]+)?")


class VersionError(ValueError):
    pass


def from_tag(tag):
    """Return ``(version_name, version_code, is_prerelease)`` for a release tag."""
    m = TAG_RE.fullmatch(tag.strip())
    if not m:
        raise VersionError(
            f"tag {tag!r} must be vX.Y.Z or vX.Y.Z-alpha.N / -beta.N / -rc.N (no other suffixes)"
        )
    major, minor, patch = (int(m.group(i)) for i in (1, 2, 3))
    label, number = m.group(4), m.group(5)
    if major > MAX_MAJOR or minor > 99 or patch > 99:
        raise VersionError(f"tag {tag!r} needs major <= {MAX_MAJOR} and minor, patch <= 99")
    if (major, minor, patch) == (0, 0, 0):
        raise VersionError("tag v0.0.0 is not a releasable version")
    if label is None:
        channel = FINAL_CHANNEL
    else:
        n = int(number)
        if n > 99:
            raise VersionError(f"tag {tag!r} prerelease number must be <= 99")
        channel = CHANNEL_BASE[label] + n
    code = (major * 10000 + minor * 100 + patch) * 1000 + channel
    return tag.strip()[1:], code, label is not None


def from_inputs(version_name, version_code):
    """Validate an explicit manual name/code pair."""
    name = version_name.strip()
    if name.startswith("v"):
        name = name[1:]
    m = NAME_RE.fullmatch(name)
    if not m:
        raise VersionError(f"version_name {version_name!r} must be SemVer X.Y.Z[-prerelease]")
    raw = version_code.strip()
    if not raw.isdigit():
        raise VersionError(f"version_code {version_code!r} must be a positive integer")
    code = int(raw)
    if not 1 <= code <= PLAY_MAX_VERSION_CODE:
        raise VersionError(f"version_code {code} must be in 1..{PLAY_MAX_VERSION_CODE}")
    return name, code, m.group(4) is not None


def main(argv=None):
    parser = argparse.ArgumentParser(description="Derive Android release version metadata.")
    parser.add_argument("--tag", help="release tag, e.g. v1.2.3 or v1.2.3-rc.1")
    parser.add_argument("--version-name")
    parser.add_argument("--version-code")
    args = parser.parse_args(argv)
    try:
        if args.tag is not None:
            if args.version_name is not None or args.version_code is not None:
                raise VersionError("pass either --tag or --version-name/--version-code, not both")
            name, code, pre = from_tag(args.tag)
        elif args.version_name is not None and args.version_code is not None:
            name, code, pre = from_inputs(args.version_name, args.version_code)
        else:
            raise VersionError("pass --tag, or both --version-name and --version-code")
    except VersionError as exc:
        print(f"derive_release_version: {exc}", file=sys.stderr)
        return 1
    print(f"version_name={name}")
    print(f"version_code={code}")
    print(f"is_prerelease={'true' if pre else 'false'}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
