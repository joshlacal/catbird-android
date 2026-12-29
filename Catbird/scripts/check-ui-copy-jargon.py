#!/usr/bin/env python3
"""CI lint guard: fail if user-facing Android XML strings expose internal jargon.

Scans all XML string resources under Catbird/app/src/main/res/values*/ for
blocked internal codenames and raw cryptographic/protocol jargon, with an
explicit per-key allowlist for intentionally technical developer or DNS
diagnostic strings.

Uses Python 3 standard library only so it runs in CI with zero extra
dependencies.
"""

from __future__ import annotations

import argparse
import contextlib
import re
import sys
from dataclasses import dataclass
from pathlib import Path
from xml.parsers import expat

# Blocked internal codenames and raw crypto/protocol jargon patterns.
BLOCKED_TERMS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("Partridge", re.compile(r"Partridge", re.IGNORECASE)),
    ("MLS", re.compile(r"\bMLS\b", re.IGNORECASE)),
    ("Wrap Key", re.compile(r"\bWrap\s+Key\b", re.IGNORECASE)),
    ("Sealing…", re.compile(r"Sealing(?:…|\.\.\.)", re.IGNORECASE)),
    ("out-of-band", re.compile(r"\bout-of-band\b", re.IGNORECASE)),
    ("re-pin", re.compile(r"\bre-pin", re.IGNORECASE)),
    ("URL fragment", re.compile(r"\bURL\s+fragment\b", re.IGNORECASE)),
    ("key package", re.compile(r"\bkey\s+packages?\b", re.IGNORECASE)),
)

# Intentionally technical developer or DNS diagnostic keys exempt from jargon checks.
ALLOWLISTED_KEYS: frozenset[str] = frozenset(
    {
        "settings_detail_did",
        "settings_detail_host_atproto_value_did",
        "settings_detail_https_well_known_atproto_did",
        "archive_browser_diagnostic_data",
    }
)


@dataclass(frozen=True)
class Violation:
    path: Path
    line: int
    key: str
    term: str
    value: str


def default_res_dir() -> Path:
    return Path(__file__).resolve().parent.parent / "app" / "src" / "main" / "res"


def scan_xml_file(
    xml_path: Path,
    *,
    blocked_terms: tuple[tuple[str, re.Pattern[str]], ...] = BLOCKED_TERMS,
    allowlist: frozenset[str] = ALLOWLISTED_KEYS,
) -> list[Violation]:
    """Parse an Android XML resource file and return any jargon violations."""
    violations: list[Violation] = []
    container_key: str | None = None
    active_key: str | None = None
    active_line: int = 0
    active_depth: int = 0
    buffer: list[str] = []

    parser = expat.ParserCreate()

    def start_element(name: str, attrs: dict[str, str]) -> None:
        nonlocal container_key, active_key, active_line, active_depth, buffer
        if active_key is not None:
            active_depth += 1
            return

        if name == "string":
            key = attrs.get("name")
            if key:
                active_key = key
                active_line = parser.CurrentLineNumber
                active_depth = 1
                buffer = []
        elif name in ("plurals", "string-array"):
            container_key = attrs.get("name")
        elif name == "item" and container_key is not None:
            active_key = container_key
            active_line = parser.CurrentLineNumber
            active_depth = 1
            buffer = []

    def char_data(data: str) -> None:
        if active_key is not None:
            buffer.append(data)

    def end_element(name: str) -> None:
        nonlocal container_key, active_key, active_line, active_depth, buffer
        if active_key is not None:
            active_depth -= 1
            if active_depth == 0:
                text = "".join(buffer)
                if active_key not in allowlist:
                    for label, pattern in blocked_terms:
                        if pattern.search(text):
                            violations.append(
                                Violation(
                                    path=xml_path,
                                    line=active_line,
                                    key=active_key,
                                    term=label,
                                    value=text.strip(),
                                )
                            )
                active_key = None
                active_line = 0
                buffer = []
            return

        if name in ("plurals", "string-array"):
            container_key = None

    parser.StartElementHandler = start_element
    parser.CharacterDataHandler = char_data
    parser.EndElementHandler = end_element

    raw_bytes = xml_path.read_bytes()
    parser.Parse(raw_bytes, True)
    return violations


def scan_res_dir(
    res_dir: Path,
    *,
    blocked_terms: tuple[tuple[str, re.Pattern[str]], ...] = BLOCKED_TERMS,
    allowlist: frozenset[str] = ALLOWLISTED_KEYS,
) -> tuple[int, list[Violation]]:
    """Scan all values*/*.xml files under res_dir."""
    if not res_dir.is_dir():
        raise FileNotFoundError(f"Resource directory not found: {res_dir}")

    xml_files = sorted(
        p
        for values_dir in sorted(res_dir.glob("values*"))
        if values_dir.is_dir()
        for p in sorted(values_dir.glob("*.xml"))
        if p.is_file()
    )

    all_violations: list[Violation] = []
    for xml_file in xml_files:
        all_violations.extend(
            scan_xml_file(
                xml_file,
                blocked_terms=blocked_terms,
                allowlist=allowlist,
            )
        )
    return len(xml_files), all_violations


def format_violation(violation: Violation, base_dir: Path | None = None) -> str:
    display_path = violation.path
    if base_dir is not None:
        with contextlib.suppress(ValueError):
            display_path = violation.path.relative_to(base_dir)
    return (
        f"{display_path}:{violation.line}: "
        f"[{violation.key}] matched blocked term '{violation.term}'"
    )


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "Check Android XML string resources for internal codenames "
            "and raw crypto jargon."
        )
    )
    parser.add_argument(
        "--res-dir",
        type=Path,
        default=default_res_dir(),
        help="Path to the Android res/ directory containing values*/ XML files.",
    )
    args = parser.parse_args(argv)

    try:
        file_count, violations = scan_res_dir(args.res_dir)
    except (FileNotFoundError, expat.ExpatError) as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 2

    repo_root = Path(__file__).resolve().parent.parent.parent
    if violations:
        for violation in violations:
            print(format_violation(violation, base_dir=repo_root), file=sys.stderr)
        print(
            f"FAILED: found {len(violations)} UI copy jargon violation(s) "
            f"across {file_count} XML file(s).",
            file=sys.stderr,
        )
        return 1

    print(f"OK: scanned {file_count} XML file(s) with 0 UI copy jargon violations.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
