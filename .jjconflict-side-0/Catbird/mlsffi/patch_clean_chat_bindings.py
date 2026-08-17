#!/usr/bin/env python3
"""Apply the bounded Android compatibility fix to generated Clean Chat bindings.

The Rust generator owns the input.  This pass is deliberately fail-closed so a
generator layout change cannot silently produce a partially patched ABI/API.
"""

from pathlib import Path
import sys


CLASS_HEAD = "sealed class CleanChatTransportFfiException: kotlin.Exception() {"
CLASS_TAIL = "\n\n    companion object ErrorHandler"
CONVERTER_HEAD = "public object FfiConverterTypeCleanChatTransportFfiError"
CONVERTER_TAIL = "\npublic object "
TOKEN_RAW = "`message`"
TOKEN_PATCHED = "`errorMessage`"


def _one_block(text: str, head: str, tail: str, label: str) -> tuple[int, int, str]:
    if text.count(head) != 1:
        raise ValueError(f"expected exactly one {label} marker")
    start = text.index(head)
    try:
        end = text.index(tail, start)
    except ValueError as exc:
        raise ValueError(f"missing {label} tail marker") from exc
    if end <= start:
        raise ValueError(f"invalid {label} marker ordering")
    return start, end, text[start:end]


def _validate_raw_class(block: str) -> None:
    if block.count(TOKEN_RAW) != 2 or block.count(TOKEN_PATCHED) != 0:
        raise ValueError("unexpected raw CleanChat exception token counts")
    expected = (
        "val `message`: kotlin.String",
        "override val message",
        'get() = "message=${ `message` }"',
    )
    if any(fragment not in block for fragment in expected):
        raise ValueError("unknown raw CleanChat exception layout")


def _validate_patched_class(block: str) -> None:
    if block.count(TOKEN_RAW) != 0 or block.count(TOKEN_PATCHED) != 2:
        raise ValueError("unexpected patched CleanChat exception token counts")
    expected = (
        "val `errorMessage`: kotlin.String",
        "override val message",
        'get() = "message=${ `errorMessage` }"',
    )
    if any(fragment not in block for fragment in expected):
        raise ValueError("unknown patched CleanChat exception layout")


def _validate_raw_converter(block: str) -> None:
    if block.count(TOKEN_RAW) != 2 or block.count(TOKEN_PATCHED) != 0:
        raise ValueError("unexpected raw CleanChat converter token counts")
    expected = (
        "FfiConverterString.allocationSize(value.`message`)",
        "FfiConverterString.write(value.`message`, buf)",
    )
    if any(fragment not in block for fragment in expected):
        raise ValueError("unknown raw CleanChat converter layout")


def _validate_patched_converter(block: str) -> None:
    if block.count(TOKEN_RAW) != 0 or block.count(TOKEN_PATCHED) != 2:
        raise ValueError("unexpected patched CleanChat converter token counts")
    expected = (
        "FfiConverterString.allocationSize(value.`errorMessage`)",
        "FfiConverterString.write(value.`errorMessage`, buf)",
    )
    if any(fragment not in block for fragment in expected):
        raise ValueError("unknown patched CleanChat converter layout")


def patch_text(text: str) -> str:
    class_start, class_end, class_block = _one_block(
        text, CLASS_HEAD, CLASS_TAIL, "CleanChat exception"
    )
    converter_start, converter_end, converter_block = _one_block(
        text, CONVERTER_HEAD, CONVERTER_TAIL, "CleanChat converter"
    )

    class_raw = class_block.count(TOKEN_RAW) == 2 and class_block.count(TOKEN_PATCHED) == 0
    class_patched = class_block.count(TOKEN_RAW) == 0 and class_block.count(TOKEN_PATCHED) == 2
    converter_raw = converter_block.count(TOKEN_RAW) == 2 and converter_block.count(TOKEN_PATCHED) == 0
    converter_patched = converter_block.count(TOKEN_RAW) == 0 and converter_block.count(TOKEN_PATCHED) == 2

    if class_raw:
        _validate_raw_class(class_block)
    elif class_patched:
        _validate_patched_class(class_block)
    else:
        raise ValueError("mixed, partial, or unknown CleanChat exception layout")

    if converter_raw:
        _validate_raw_converter(converter_block)
    elif converter_patched:
        _validate_patched_converter(converter_block)
    else:
        raise ValueError("mixed, partial, or unknown CleanChat converter layout")

    if class_patched and converter_patched:
        return text

    if not (class_raw and converter_raw):
        raise ValueError("refusing mixed raw/patched CleanChat blocks")

    patched_class = class_block.replace(TOKEN_RAW, TOKEN_PATCHED)
    patched_converter = converter_block.replace(TOKEN_RAW, TOKEN_PATCHED)
    return (
        text[:class_start]
        + patched_class
        + text[class_end:converter_start]
        + patched_converter
        + text[converter_end:]
    )


def main() -> None:
    if len(sys.argv) != 2:
        raise SystemExit(f"usage: {sys.argv[0]} GENERATED_KOTLIN")
    path = Path(sys.argv[1])
    original = path.read_text()
    updated = patch_text(original)
    if updated != original:
        path.write_text(updated)


if __name__ == "__main__":
    main()
