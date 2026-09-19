package blue.catbird.mls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MLSPlatformLayerThreadGuardTest {

    @Test
    fun `debug main thread guard throws`() {
        val error = assertThrows(IllegalStateException::class.java) {
            assertMlsCallbackNotMainThread(
                isDebugBuild = true,
                isMainThread = true,
            )
        }

        assertEquals("MLSPlatformLayer called on main thread", error.message)
    }

    @Test
    fun `release main thread guard does not throw`() {
        assertMlsCallbackNotMainThread(
            isDebugBuild = false,
            isMainThread = true,
        )
    }

    @Test
    fun `debug background thread guard does not throw`() {
        assertMlsCallbackNotMainThread(
            isDebugBuild = true,
            isMainThread = false,
        )
    }
}
