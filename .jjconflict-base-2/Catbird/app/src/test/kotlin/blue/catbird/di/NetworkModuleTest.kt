package blue.catbird.di

import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkModuleTest {
    @Test
    fun `gateway uses the exact registered OAuth callback URL`() {
        assertEquals(
            "https://catbird.blue/oauth/callback",
            NetworkModule.GATEWAY_OAUTH_CALLBACK_URL,
        )
    }
}
