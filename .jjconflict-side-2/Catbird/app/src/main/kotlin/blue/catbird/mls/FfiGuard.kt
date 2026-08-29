package blue.catbird.mls

import timber.log.Timber

/**
 * Exception thrown when an FFI call encounters a Rust panic or binding failure.
 */
class MlsFfiPanicException(val tag: String, cause: Throwable) : RuntimeException("MLS FFI Panic in $tag", cause)

/**
 * Wraps a synchronous FFI call, catching InternalException and UnsatisfiedLinkError,
 * logging them with Timber under the tag "MLSFFI-PANIC", and wrapping them in MlsFfiPanicException.
 */
inline fun <T> guardFfi(tag: String, block: () -> T): T {
    return try {
        block()
    } catch (e: InternalException) {
        Timber.tag("MLSFFI-PANIC").e(e, "Rust panic or internal error detected in %s", tag)
        throw MlsFfiPanicException(tag, e)
    } catch (e: UnsatisfiedLinkError) {
        Timber.tag("MLSFFI-PANIC").e(e, "UnsatisfiedLinkError in FFI call %s", tag)
        throw MlsFfiPanicException(tag, e)
    }
}

// NOTE: no suspend overload — an identically-named suspend variant is ambiguous
// at every suspend call site, and the inline non-suspend version is callable
// from suspend contexts anyway (FFI bridge calls are blocking).
