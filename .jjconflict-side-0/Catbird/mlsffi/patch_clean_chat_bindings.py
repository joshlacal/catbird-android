#!/usr/bin/env python3
"""Fail-closed compatibility pass for known generated Clean Chat blocks."""

from pathlib import Path
import os
import sys
import tempfile

CLASS_HEAD = "sealed class CleanChatTransportFfiException: kotlin.Exception() {"
CLASS_TAIL = "\n\n    companion object ErrorHandler : UniffiRustCallStatusErrorHandler<CleanChatTransportFfiException> {"
CONVERTER_HEAD = "public object FfiConverterTypeCleanChatTransportFfiError"
CONVERTER_TAIL = "\n\n\n\n\nenum class DecryptContentType {"


def _class_template(field: str, label: str = "message") -> str:
    return f'''sealed class CleanChatTransportFfiException: kotlin.Exception() {{
    
    class InvalidRequest(
        
        val `{field}`: kotlin.String
        ) : CleanChatTransportFfiException() {{
        override val message
            get() = "{label}=${{ `{field}` }}"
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
    if CLASS_HEAD not in text and CONVERTER_HEAD not in text:
        return text
    class_start, class_end, class_block = _one_block(text, CLASS_HEAD, CLASS_TAIL, "CleanChat exception")
    if text.count(CONVERTER_HEAD) != 1:
        raise ValueError("expected exactly one CleanChat converter block")
    converter_start = text.index(CONVERTER_HEAD)
    close_marker = "\n\n}\n"
    close_pos = text.find(close_marker, converter_start)
    if close_pos == -1:
        raise ValueError("missing closing brace for CleanChat converter")
    converter_end = close_pos + len("\n\n}")
    converter_block = text[converter_start:converter_end]
    raw_class = _class_template("message")
    safe_classes = (_class_template("errorMessage"), _class_template("detail", "detail"))
    raw_converter = _converter_template("message")
    safe_converters = (_converter_template("errorMessage"), _converter_template("detail"))
    def lines(block):
        return [line.strip() for line in block.splitlines() if line.strip()]
    for safe_cls, safe_conv in zip(safe_classes, safe_converters):
        if lines(class_block) == lines(safe_cls) and lines(converter_block) == lines(safe_conv):
            return text
    if lines(class_block) != lines(raw_class) or lines(converter_block) != lines(raw_converter):
        raise ValueError("unknown, partial, mixed, or reordered CleanChat layout")
    return text[:class_start] + class_block.replace("`message`", "`errorMessage`") + text[class_end:converter_start] + converter_block.replace("`message`", "`errorMessage`") + text[converter_end:]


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
