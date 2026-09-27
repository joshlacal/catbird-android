package blue.catbird.mls

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * C35 Clause 1 — Android loaded JNI binding & native contract tests.
 *
 * Executes real UniFFI calls into libcatbird_mls.so to check native storage
 * capabilities and rejection of invalid identifiers across the JNI boundary.
 */
@RunWith(AndroidJUnit4::class)
class C35AndroidBindingIdentityTest {

    @Test
    fun testUniffiNativeBuildInfoAndCapabilitiesContract() {
        // Verify native SQLCipher pragma parameters and capabilities version contract
        val buildInfo = getFfiBuildInfo()
        assertTrue(
            "getFfiBuildInfo must verify native SQLCipher pragma contract, got: $buildInfo",
            buildInfo.contains("SQLCipher: plaintext_header=32, kdf_iter=256000, page_size=4096")
        )

        val capVersion = securityStorageCapabilitiesVersion().toInt()
        assertEquals(
            "securityStorageCapabilitiesVersion returned from native library must equal 3",
            3,
            capVersion
        )
    }

    @Test
    fun testNativeContractValidationRejection() {
        // 1. Valid conversation identifier passes native parsing without error
        val validConversationId = "018f3f6a-7b2c-4d91-8a5e-0f123456789a"
        chatV2ValidateIdentifier(ChatV2IdentifierKind.CONVERSATION_ID, validConversationId)

        // 2. Consumer-visible rejection: invalid identifier must be rejected by native Rust validation gate
        val invalidConversationId = "not-a-valid-uuid-format"
        try {
            chatV2ValidateIdentifier(ChatV2IdentifierKind.CONVERSATION_ID, invalidConversationId)
            fail("chatV2ValidateIdentifier must fail closed when passed an invalid conversation ID")
        } catch (e: ChatV2ValidationException) {
            // Proven: real native validation rejection crossed the JNI boundary
            assertNotNull("Rejection exception must provide diagnostic detail", e.message)
        }
    }
}
