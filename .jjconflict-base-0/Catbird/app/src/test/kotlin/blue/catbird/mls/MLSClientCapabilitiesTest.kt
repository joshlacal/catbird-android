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
 * `validate_security_capabilities`. The Rust constant is `pub(crate)`; a
 * test-guard accessor `security_storage_capabilities_version()` is exported
 * through UniFFI, but the JVM unit-test runtime cannot load the Android .so,
 * so nothing links these two numbers at compile time — the regen-time emitted
 * `CatbirdMlsContractVersion` constant is the JVM-visible mirror this test
 * reads. A stale value compiles and unit-tests clean, then
 * refuses to construct the orchestrator at app runtime with
 * `MissingSecurityCapability{capability: "contract_version"}`. When the Rust
 * constant moves, this test and MLSClient.kt must move with it.
 */
class MLSClientCapabilitiesTest {

    @Test
    fun `declared contract version matches the Rust gate`() {
        assertEquals(3, declaredSecurityStorageCapabilities().version.toInt())
    }

    /**
     * The drift guard that does not depend on anyone remembering to edit a
     * literal. CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION is emitted by
     * mlsffi/emit-contract-version.sh from catbird-mls src/bridge_mappers.rs
     * every time the bindings are regenerated, so the first unit-test run after
     * a regen that bumps the contract fails here — instead of the app shipping
     * and refusing to construct its orchestrator on device.
     *
     * MLSClient must keep declaring its own literal rather than reading this
     * constant: the declaration attests which contract the platform actually
     * implements, so auto-echoing the library's value would compare the library
     * to itself and disarm the gate.
     */
    @Test
    fun `declared contract version matches the regenerated catbird-mls constant`() {
        assertEquals(
            "MLSClient's declared capabilities version has drifted from the catbird-mls " +
                "contract the shipped bindings were generated from. Reconcile MLSClient.kt " +
                "with catbird-mls src/bridge_mappers.rs — and verify every capability is " +
                "still truthfully implemented before bumping the number.",
            CATBIRD_MLS_SECURITY_STORAGE_CAPABILITIES_VERSION,
            declaredSecurityStorageCapabilities().version.toInt(),
        )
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
