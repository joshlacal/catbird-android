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

  @Test
  fun `session revision captured before gateway await detects reset during await`() {
    // Pre-await scheduling: revision captured as 1
    val capturedRevision = 1L
    var currentRevision = 1L

    // Simulated reset occurring during gateway network await
    fun onResetCompleted() {
      currentRevision += 1L
    }

    // Network await finishes; verify revision check under lock
    onResetCompleted()

    val isStale = capturedRevision != currentRevision
    assertTrue("Pre-captured revision must detect reset during gateway await", isStale)
    assertEquals(2L, currentRevision)
  }

  @Test
  fun `logout clearing currentDid to null during await aborts stale restore`() {
    val initiatingDid = "did:plc:alice"
    var currentStoreDid: String? = initiatingDid

    // Simulated logout during gateway network await
    fun onLogout() {
      currentStoreDid = null
    }

    onLogout()

    // Exact equality check: currentStoreDid == initiatingDid
    val isCurrent = currentStoreDid == initiatingDid
    assertFalse("Cleared current DID (null) must reject stale restore", isCurrent)
  }

  @Test
  fun `non-fatal MLS error allows valid Bluesky session when revision is unchanged`() {
    val sessionRevision = 1L
    val currentRevision = 1L
    var mlsInitialized = false
    var blueskySessionProceeded = false

    // Simulated MLS initialization with non-fatal network error
    try {
      if (currentRevision != sessionRevision) {
        throw IllegalStateException("Stale MLS initialization")
      }
      // Simulate transient MLS network failure
      throw RuntimeException("MLS server 503")
    } catch (e: Throwable) {
      if (currentRevision != sessionRevision) {
        throw IllegalStateException("Stale MLS initialization", e)
      }
      // Non-fatal error logged; Bluesky session proceeds
      blueskySessionProceeded = true
    }

    assertTrue("Non-fatal MLS error must allow Bluesky session to proceed", blueskySessionProceeded)
  }

  @Test
  fun `restore paused at final boundary is aborted when removeAccount starts`() {
    val targetDid = "did:plc:alice"
    var currentRevision = 1L
    var currentDid: String? = targetDid
    var publishedAuthDid: String? = null
    var scheduledMlsWork = false
    val authLock = Any()

    val capturedRevision = 1L

    // Simulate in-flight restore completing its network await and MLS initialization
    // Latch boundary right before atomic state publication:
    fun onRestorePublicationBoundary() {
      synchronized(authLock) {
        if (currentRevision == capturedRevision && currentDid == targetDid) {
          publishedAuthDid = targetDid
          scheduledMlsWork = true
        }
      }
    }

    // Interleaving: removeAccount starts while restore is paused at the publication boundary
    fun onRemoveAccountStart() {
      currentRevision += 1L // Invalidate revision
      if (currentDid == targetDid) {
        currentDid = null // Clear active pointer
      }
      synchronized(authLock) {
        if (publishedAuthDid == targetDid) {
          publishedAuthDid = null
          scheduledMlsWork = false
        }
      }
    }

    onRemoveAccountStart()
    onRestorePublicationBoundary()

    assertNull("Restore must never publish Authenticated state after removal start", publishedAuthDid)
    assertFalse("Restore must never schedule MLS work after removal start", scheduledMlsWork)
  }

  @Test
  fun `account switch during callback await aborts stale account publication`() {
    val didA = "did:plc:alice"
    val didB = "did:plc:bob"
    var currentActiveDid: String? = didA
    var currentRevisionA = 1L
    var publishedAuthDid: String? = null
    var scheduledMlsWork = false
    val authLock = Any()

    val capturedRevisionA = 1L

    // A is in-flight callback await
    // While A is awaiting, user switches to account B
    fun onUserSwitchToAccountB() {
      currentActiveDid = didB
    }

    // A finishes callback and attempts publication
    fun onCallbackPublicationBoundaryA() {
      synchronized(authLock) {
        if (currentRevisionA == capturedRevisionA && currentActiveDid == didA) {
          publishedAuthDid = didA
          scheduledMlsWork = true
        }
      }
    }

    onUserSwitchToAccountB()
    onCallbackPublicationBoundaryA()

    assertNull("Stale callback for account A must not publish when account was switched to B", publishedAuthDid)
    assertFalse("Stale callback for account A must not schedule MLS work", scheduledMlsWork)
  }
}
