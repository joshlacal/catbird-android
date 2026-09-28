package blue.catbird.mls

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class CanonicalChatBindingUnavailableTest {

    @Test
    fun blobUploadFailsClosedUntilRustProvidesSignedRequest() = runTest {
        val error = runCatching {
            UnavailableCanonicalBlobUploader().upload(
                CanonicalBlobUploadRequest(
                    conversationId = "conversation-1",
                    ciphertext = byteArrayOf(1, 2),
                    ciphertextSha256Hex = "00".repeat(32),
                    ciphertextSize = 2,
                ),
            )
        }.exceptionOrNull()

        assertEquals(CanonicalChatBindingUnavailableException::class, error!!::class)
        assertEquals("blobUpload", (error as CanonicalChatBindingUnavailableException).operation)
    }
}
