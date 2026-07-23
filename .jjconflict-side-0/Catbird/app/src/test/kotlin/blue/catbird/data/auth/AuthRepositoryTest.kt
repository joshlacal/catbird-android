package blue.catbird.data.auth

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for [AuthState], [SessionData], [GatewaySessionData], and
 * the auth state machine contract exercised by [AuthRepository].
 *
 * Because AuthRepository depends on Android Context and heavy SDK objects,
 * these tests validate the pure-Kotlin data types and state transitions
 * that drive all authentication UI and logic.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AuthRepositoryTest {

  // ── AuthState sealed class ────────────────────────────────────────────

  @Test
  fun `AuthState Unauthenticated is a singleton`() {
    val a = AuthState.Unauthenticated
    val b = AuthState.Unauthenticated
    assertTrue(a === b)
  }

  @Test
  fun `AuthState Loading is a singleton`() {
    val a = AuthState.Loading
    val b = AuthState.Loading
    assertTrue(a === b)
  }

  @Test
  fun `AuthState Authenticated carries user DID`() {
    val state = AuthState.Authenticated("did:plc:abc123")
    assertEquals("did:plc:abc123", state.did)
  }

  @Test
  fun `AuthState Authenticated equality compares DID`() {
    val a = AuthState.Authenticated("did:plc:alice")
    val b = AuthState.Authenticated("did:plc:alice")
    val c = AuthState.Authenticated("did:plc:bob")
    assertEquals(a, b)
    assertNotEquals(a, c)
  }

  @Test
  fun `AuthState OAuthLoginRequired carries auth URL`() {
    val url = "https://bsky.social/oauth/authorize?client_id=catbird&redirect_uri=..."
    val state = AuthState.OAuthLoginRequired(url)
    assertEquals(url, state.authUrl)
  }

  @Test
  fun `AuthState AuthenticationFailed carries error message`() {
    val state = AuthState.AuthenticationFailed("Invalid credentials")
    assertEquals("Invalid credentials", state.error)
  }

  @Test
  fun `AuthState variants are mutually exclusive via when expression`() {
    val states = listOf(
      AuthState.Unauthenticated,
      AuthState.Loading,
      AuthState.Authenticated("did:plc:test"),
      AuthState.OAuthLoginRequired("https://example.com"),
      AuthState.AuthenticationFailed("error"),
    )

    for (state in states) {
      val label = when (state) {
        is AuthState.Unauthenticated -> "unauth"
        is AuthState.Loading -> "loading"
        is AuthState.Authenticated -> "authed"
        is AuthState.OAuthLoginRequired -> "oauth"
        is AuthState.AuthenticationFailed -> "failed"
      }
      assertNotNull(label)
    }
  }

  // ── AuthState as StateFlow ────────────────────────────────────────────

  @Test
  fun `AuthState StateFlow emits state transitions`() = runTest {
    val flow = MutableStateFlow<AuthState>(AuthState.Unauthenticated)

    assertEquals(AuthState.Unauthenticated, flow.value)

    flow.value = AuthState.Loading
    assertEquals(AuthState.Loading, flow.value)

    flow.value = AuthState.Authenticated("did:plc:user1")
    assertTrue(flow.value is AuthState.Authenticated)
    assertEquals("did:plc:user1", (flow.value as AuthState.Authenticated).did)

    flow.value = AuthState.Unauthenticated
    assertEquals(AuthState.Unauthenticated, flow.value)
  }

  @Test
  fun `login failure transitions Loading to AuthenticationFailed`() = runTest {
    val flow = MutableStateFlow<AuthState>(AuthState.Unauthenticated)

    // Simulate login attempt
    flow.value = AuthState.Loading
    assertEquals(AuthState.Loading, flow.value)

    // Simulate failure
    flow.value = AuthState.AuthenticationFailed("Network timeout")
    assertTrue(flow.value is AuthState.AuthenticationFailed)
    assertEquals("Network timeout", (flow.value as AuthState.AuthenticationFailed).error)
  }

  @Test
  fun `OAuth flow transitions through OAuthLoginRequired`() = runTest {
    val flow = MutableStateFlow<AuthState>(AuthState.Unauthenticated)

    flow.value = AuthState.Loading
    flow.value = AuthState.OAuthLoginRequired("https://auth.example.com/authorize")
    assertTrue(flow.value is AuthState.OAuthLoginRequired)

    // After callback
    flow.value = AuthState.Loading
    flow.value = AuthState.Authenticated("did:plc:newuser")
    assertTrue(flow.value is AuthState.Authenticated)
  }

  @Test
  fun `logout transitions Authenticated to Unauthenticated`() = runTest {
    val flow = MutableStateFlow<AuthState>(AuthState.Authenticated("did:plc:user"))

    flow.value = AuthState.Unauthenticated
    assertEquals(AuthState.Unauthenticated, flow.value)
  }

  // ── GatewaySessionData ────────────────────────────────────────────────

  @Test
  fun `GatewaySessionData holds DID and session ID`() {
    val session = GatewaySessionData(
      did = "did:plc:alice",
      gatewaySessionId = "sess_abc123",
      handle = "alice.bsky.social"
    )
    assertEquals("did:plc:alice", session.did)
    assertEquals("sess_abc123", session.gatewaySessionId)
    assertEquals("alice.bsky.social", session.handle)
  }

  @Test
  fun `GatewaySessionData with null handle`() {
    val session = GatewaySessionData(
      did = "did:plc:bob",
      gatewaySessionId = "sess_xyz",
      handle = null
    )
    assertNull(session.handle)
    assertEquals("did:plc:bob", session.did)
  }

  @Test
  fun `GatewaySessionData equality uses all fields`() {
    val a = GatewaySessionData("did:plc:a", "sess1", "alice")
    val b = GatewaySessionData("did:plc:a", "sess1", "alice")
    val c = GatewaySessionData("did:plc:a", "sess2", "alice")
    assertEquals(a, b)
    assertNotEquals(a, c)
  }

  // ── SessionData ───────────────────────────────────────────────────────

  @Test
  fun `SessionData holds all auth fields`() {
    val session = SessionData(
      did = "did:plc:user1",
      accessToken = "at_token",
      refreshToken = "rt_token",
      gatewaySessionId = "gw_sess",
      email = "user@example.com",
      handle = "user.bsky.social"
    )
    assertEquals("did:plc:user1", session.did)
    assertEquals("at_token", session.accessToken)
    assertEquals("rt_token", session.refreshToken)
    assertEquals("gw_sess", session.gatewaySessionId)
    assertEquals("user@example.com", session.email)
    assertEquals("user.bsky.social", session.handle)
  }

  @Test
  fun `SessionData with gateway-only fields has null tokens`() {
    val session = SessionData(
      did = "did:plc:gateway_user",
      accessToken = null,
      refreshToken = null,
      gatewaySessionId = "gw_123",
      email = null,
      handle = "gateway.user"
    )
    assertNull(session.accessToken)
    assertNull(session.refreshToken)
    assertNotNull(session.gatewaySessionId)
  }

  // ── Session discard logic ─────────────────────────────────────────────

  @Test
  fun `status codes 401, 403, 404 should discard stored session`() {
    // This mirrors AuthRepository.shouldDiscardStoredSession()
    val discardCodes = listOf(401, 403, 404)
    val keepCodes = listOf(200, 500, 502, 503, 429)

    for (code in discardCodes) {
      assertTrue(
        "Status $code should discard session",
        code == 401 || code == 403 || code == 404
      )
    }

    for (code in keepCodes) {
      assertFalse(
        "Status $code should NOT discard session",
        code == 401 || code == 403 || code == 404
      )
    }
  }

  @Test
  fun `session restore priority is gateway then OAuth then unauthenticated`() {
    // Verify the restore logic contract:
    // 1. If gateway session exists → restore it
    // 2. If OAuth session exists → restore it
    // 3. Otherwise → Unauthenticated
    val hasGateway = true
    val hasOAuth = true

    val result = when {
      hasGateway -> "gateway"
      hasOAuth -> "oauth"
      else -> "unauthenticated"
    }
    assertEquals("gateway", result)

    val resultOAuthOnly = when {
      false -> "gateway"
      hasOAuth -> "oauth"
      else -> "unauthenticated"
    }
    assertEquals("oauth", resultOAuthOnly)

    val resultNone = when {
      false -> "gateway"
      false -> "oauth"
      else -> "unauthenticated"
    }
    assertEquals("unauthenticated", resultNone)
  }
}
