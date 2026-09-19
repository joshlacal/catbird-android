package blue.catbird.mls

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class FfiGuardTest {

    @Test
    fun guardFfiPassesThroughReturnValue() {
        val result = guardFfi("test-tag") {
            "success"
        }
        assertEquals("success", result)
    }

    @Test
    fun guardFfiRethrowsNormalExceptionsUnchanged() {
        try {
            guardFfi("test-tag") {
                throw IllegalStateException("Normal exception")
            }
            fail("Expected IllegalStateException to be thrown")
        } catch (e: IllegalStateException) {
            assertEquals("Normal exception", e.message)
        }
    }

    @Test
    fun guardFfiWrapsInternalException() {
        val cause = InternalException("Rust panic")
        try {
            guardFfi("test-tag") {
                throw cause
            }
            fail("Expected MlsFfiPanicException to be thrown")
        } catch (e: MlsFfiPanicException) {
            assertEquals("test-tag", e.tag)
            assertEquals(cause, e.cause)
        }
    }

    @Test
    fun guardFfiWrapsUnsatisfiedLinkError() {
        val cause = UnsatisfiedLinkError("link error")
        try {
            guardFfi("test-tag") {
                throw cause
            }
            fail("Expected MlsFfiPanicException to be thrown")
        } catch (e: MlsFfiPanicException) {
            assertEquals("test-tag", e.tag)
            assertEquals(cause, e.cause)
        }
    }

    @Test
    fun guardFfiSuspendPassesThroughReturnValue() = runTest {
        val result = guardFfi("test-suspend-tag") {
            "suspend-success"
        }
        assertEquals("suspend-success", result)
    }

    @Test
    fun guardFfiSuspendRethrowsNormalExceptionsUnchanged() = runTest {
        try {
            guardFfi("test-suspend-tag") {
                throw IllegalStateException("Normal exception")
            }
            fail("Expected IllegalStateException to be thrown")
        } catch (e: IllegalStateException) {
            assertEquals("Normal exception", e.message)
        }
    }

    @Test
    fun guardFfiSuspendWrapsInternalException() = runTest {
        val cause = InternalException("Rust panic")
        try {
            guardFfi("test-suspend-tag") {
                throw cause
            }
            fail("Expected MlsFfiPanicException to be thrown")
        } catch (e: MlsFfiPanicException) {
            assertEquals("test-suspend-tag", e.tag)
            assertEquals(cause, e.cause)
        }
    }

    @Test
    fun guardFfiSuspendWrapsUnsatisfiedLinkError() = runTest {
        val cause = UnsatisfiedLinkError("link error")
        try {
            guardFfi("test-suspend-tag") {
                throw cause
            }
            fail("Expected MlsFfiPanicException to be thrown")
        } catch (e: MlsFfiPanicException) {
            assertEquals("test-suspend-tag", e.tag)
            assertEquals(cause, e.cause)
        }
    }
}
