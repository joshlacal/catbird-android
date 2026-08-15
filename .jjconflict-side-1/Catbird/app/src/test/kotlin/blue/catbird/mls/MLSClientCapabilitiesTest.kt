package blue.catbird.mls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the SecurityStorageCapabilities record Android hands to the Rust
 * bridge constructor.
 *
 * COUNTERPART: catbird-mls `src/bridge_mappers.rs` —
 * `SECURITY_STORAGE_CAPABILITIES_VERSION` and
 * `validate_security_capabilities`. The Rust constant is `pub(crate)`, so it
 * is not exported through the UniFFI surface and nothing links these two
 * numbers at compile time. A stale value compiles and unit-tests clean, then
 * refuses to construct the orchestrator at app runtime with
 * `MissingSecurityCapability{capability: "contract_version"}`. When the Rust
 * constant moves, this test and MLSClient.kt must move with it.
 */
class MLSClientCapabilitiesTest {

    @Test
    fun `declared contract version matches the Rust gate`() {
        assertEquals(3, declaredSecurityStorageCapabilities().version.toInt())
    }

    @Test
    fun `every gated capability is declared true`() {
        val capabilities = declaredSecurityStorageCapabilities()
        // validate_security_capabilities rejects on the FIRST false flag, so
        // assert each one by name rather than a single boolean AND.
        assertTrue("resetState", capabilities.resetState)
        assertTrue("quarantine", capabilities.quarantine)
        assertTrue("pendingMessageProtection", capabilities.pendingMessageProtection)
        assertTrue("sequencerReceipts", capabilities.sequencerReceipts)
        assertTrue("recoveryBackoff", capabilities.recoveryBackoff)
        assertTrue("pendingDeletion", capabilities.pendingDeletion)
        assertTrue("authorizedDeviceResolution", capabilities.authorizedDeviceResolution)
    }
}
