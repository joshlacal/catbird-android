package blue.catbird.workers

import blue.catbird.data.auth.AuthState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BskyPushTokenSyncWorkerTest {

    @Test
    fun `registers for the signed-in account`() {
        assertEquals(
            "did:plc:alice",
            BskyPushTokenSyncWorker.registrationTarget(AuthState.Authenticated("did:plc:alice")),
        )
    }

    @Test
    fun `no registration while signed out, even with a saved account selected`() {
        // The session store's selection is not consulted at all: only the published sign-in
        // state decides, so a saved account left selected behind the sign-in screen gets no pushes.
        assertNull(BskyPushTokenSyncWorker.registrationTarget(AuthState.Unauthenticated))
        assertNull(BskyPushTokenSyncWorker.registrationTarget(AuthState.Loading))
        assertNull(BskyPushTokenSyncWorker.registrationTarget(AuthState.AuthenticationFailed("nope")))
        assertNull(BskyPushTokenSyncWorker.registrationTarget(AuthState.OAuthLoginRequired("https://example.test")))
    }
}
