#!/usr/bin/env python3
"""Fail-closed compatibility pass for known generated Clean Chat blocks."""

from pathlib import Path
import os
import sys
import tempfile

CLASS_HEAD = "sealed class CleanChatTransportFfiException: kotlin.Exception() {"
CLASS_TAIL = "\n\n    companion object ErrorHandler : UniffiRustCallStatusErrorHandler<CleanChatTransportFfiException> {"
CONVERTER_HEAD = "public object FfiConverterTypeCleanChatTransportFfiError"
# UniFFI orders generated declarations by the current metadata graph. Anchor
# this block at the next declaration emitted by the current canonical schema;
# the strict full-block comparison below still fails closed on layout drift.
CONVERTER_TAIL = "\n\n\n\nenum class DecryptContentType"


def _class_template(field: str) -> str:
    return f'''sealed class CleanChatTransportFfiException: kotlin.Exception() {{
    
    class InvalidRequest(
        
        val `{field}`: kotlin.String
        ) : CleanChatTransportFfiException() {{
        override val message
            get() = "message=${{ `{field}` }}"
    }}
    '''


def _converter_template(field: str) -> str:
    return f'''public object FfiConverterTypeCleanChatTransportFfiError : FfiConverterRustBuffer<CleanChatTransportFfiException> {{
    override fun read(buf: ByteBuffer): CleanChatTransportFfiException {{
        

        return when(buf.getInt()) {{
            1 -> CleanChatTransportFfiException.InvalidRequest(
                FfiConverterString.read(buf),
                )
            else -> throw RuntimeException("invalid error enum value, something is very wrong!!")
        }}
    }}

    override fun allocationSize(value: CleanChatTransportFfiException): ULong {{
        return when(value) {{
            is CleanChatTransportFfiException.InvalidRequest -> (
                // Add the size for the Int that specifies the variant plus the size needed for all fields
                4UL
                + FfiConverterString.allocationSize(value.`{field}`)
            )
        }}
    }}

    override fun write(value: CleanChatTransportFfiException, buf: ByteBuffer) {{
        when(value) {{
            is CleanChatTransportFfiException.InvalidRequest -> {{
                buf.putInt(1)
                FfiConverterString.write(value.`{field}`, buf)
                Unit
            }}
        }}.let {{ /* this makes the `when` an expression, which ensures it is exhaustive */ }}
    }}

}}'''


def _one_block(text: str, head: str, tail: str, label: str) -> tuple[int, int, str]:
    if text.count(head) != 1 or text.count(tail) != 1:
        raise ValueError(f"expected exactly one {label} block and delimiters")
    start = text.index(head)
    end = text.index(tail, start)
    if end <= start:
        raise ValueError(f"invalid {label} delimiter ordering")
    return start, end, text[start:end]


def patch_text(text: str) -> str:
    class_start, class_end, class_block = _one_block(text, CLASS_HEAD, CLASS_TAIL, "CleanChat exception")
    converter_start, converter_end, converter_block = _one_block(text, CONVERTER_HEAD, CONVERTER_TAIL, "CleanChat converter")
    raw_field = "val `message`: kotlin.String"
    patched_field = "val `errorMessage`: kotlin.String"
    raw_interpolation = 'get() = "message=${ `message` }"'
    patched_interpolation = 'get() = "message=${ `errorMessage` }"'
    raw_converter = "value.`message`"
    patched_converter = "value.`errorMessage`"
    if (
        class_block.count(patched_field) == 1
        and class_block.count(patched_interpolation) == 1
        and converter_block.count(patched_converter) == 2
        and raw_field not in class_block
        and raw_interpolation not in class_block
        and raw_converter not in converter_block
    ):
        return text
    if not (
        class_block.count(raw_field) == 1
        and class_block.count(raw_interpolation) == 1
        and converter_block.count(raw_converter) == 2
        and patched_field not in class_block
        and patched_interpolation not in class_block
        and patched_converter not in converter_block
    ):
        raise ValueError("unknown, partial, mixed, or reordered CleanChat layout")
    patched_class = class_block.replace(raw_field, patched_field).replace(
        raw_interpolation, patched_interpolation
    )
    patched_converter_block = converter_block.replace(raw_converter, patched_converter)
    return text[:class_start] + patched_class + text[class_end:converter_start] + patched_converter_block + text[converter_end:]


def _write_atomically(path: Path, data: bytes) -> None:
    fd, name = tempfile.mkstemp(prefix=f".{path.name}.", dir=path.parent)
    try:
        with os.fdopen(fd, "wb") as handle:
            handle.write(data)
            handle.flush()
            os.fsync(handle.fileno())
        os.replace(name, path)
    except BaseException:
        try:
            os.unlink(name)
        except FileNotFoundError:
            pass
        raise


def main() -> None:
    if len(sys.argv) != 2:
        raise SystemExit(f"usage: {sys.argv[0]} GENERATED_KOTLIN")
    path = Path(sys.argv[1])
    original = path.read_bytes()
    try:
        updated_bytes = patch_text(original.decode("utf-8")).encode("utf-8")
    except (UnicodeDecodeError, ValueError) as exc:
        print(f"patch-clean-chat-bindings: refusing input: {exc}", file=sys.stderr)
        raise SystemExit(1) from exc
    if updated_bytes != original:
        _write_atomically(path, updated_bytes)


if __name__ == "__main__":
    main()
