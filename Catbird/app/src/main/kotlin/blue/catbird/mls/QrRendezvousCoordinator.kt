package blue.catbird.mls

import android.os.Build
import blue.catbird.BuildConfig
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.DelegatedQrLoginOutcome
import blue.catbird.petrel.auth.oauth.EphemeralDpopKey
import blue.catbird.petrel.auth.oauth.OAuthClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Parsed QR code scanned or pasted on an existing trusted device.
 */
sealed interface ScannedQrPayload {
    /** P2 unified QR rendezvous payload (`{"v":1,"r":"https://.../rendezvous/<id>","k":"..."}`). */
    data class P2Rendezvous(
        val rawJson: String,
        val payload: QrRendezvousQrPayload,
    ) : ScannedQrPayload

    /** Baseline A1 pairing URI (`catbird-pair://v1?s=<32hex>&c=<6digits>` or raw hex). */
    data class BaselineOtcPairing(
        val parsed: PairingPayloadCodec.ParsedPayload,
    ) : ScannedQrPayload
}

/**
 * Live state for a New Device running P2 QR-assisted sign-in / linking.
 */
sealed interface InitiatorQrState {
    data object Idle : InitiatorQrState

    data object CreatingChannel : InitiatorQrState

    data class ShowingQr(
        val qrJson: String,
        val channelUrl: String,
        val expiresInSeconds: Long,
    ) : InitiatorQrState

    data class ShowingCheckCode(
        val checkCode: String,
        val channelUrl: String,
    ) : InitiatorQrState

    data object CompletingLogin : InitiatorQrState

    data class DelegatedLoginComplete(
        val did: String,
        val appliedPartridgeHandoff: Boolean,
    ) : InitiatorQrState

    data class FallbackToStandardOAuth(
        val did: String,
    ) : InitiatorQrState

    data class Failed(
        val message: String,
    ) : InitiatorQrState
}

/**
 * Intermediate responder state after scanning the New Device's QR code and writing
 * stage-2 (`kem_accept`, zero secrets). Secrets are released ONLY after the user passes
 * Android `BiometricPrompt` AND confirms the 2-digit transcript check code.
 */
data class PendingQrApprovalSession(
    val channelUrl: String,
    val deviceLabel: String,
    val requestedJkt: String,
    val expectedCheckCode: String,
    internal val responder: QrRendezvousResponderHandle,
)

/**
 * Result of approving a New Device over P2 QR rendezvous.
 */
data class QrApprovalOutcome(
    val delegatedOAuth: Boolean,
    val includedPartridgeHandoff: Boolean,
    val targetDid: String,
)

/**
 * Orchestrates P2 Unified QR-Assisted Login & Linking on Android (`Draft Spec §3–§4`):
 *
 * - **New Device (Initiator)**: generates an ephemeral P-256 DPoP keypair (`EphemeralDpopKey`)
 *   and hybrid `ML-KEM-768 + X25519` offer (`QrRendezvousInitiatorHandle`), publishes stage 1
 *   to the untrusted stateless rendezvous relay, displays the QR code, displays the derived
 *   2-digit transcript check code on stage 2, and redeems either:
 *   - 1-scan AS device delegation (`atproto_device_delegation_endpoint`) + Partridge E2EE handoff, OR
 *   - standard OAuth prefilled with the account DID + deferred Partridge handoff when the PDS/AS
 *     does not advertise device delegation.
 * - **Existing Device (Responder)**: parses either P2 rendezvous JSON or baseline A1
 *   `catbird-pair://v1?s=&c=` URIs; for P2, verifies QR offer digest `k`, posts stage-2
 *   `kem_accept` (zero secrets), requires **biometric/device credential AND matching 2-digit
 *   check code**, probes `.well-known/oauth-authorization-server` via Petrel, seals the encrypted
 *   handoff bundle, and posts stage 3 (or aborts + `DELETE`s the channel on mismatch/cancel).
 */
@Singleton
class QrRendezvousCoordinator internal constructor(
    private val sdkManager: MlsSdkManager,
    private val authRepository: AuthRepository,
    private val relayClient: RendezvousRelayTransport,
) {
    @Inject
    constructor(
        sdkManager: MlsSdkManager,
        authRepository: AuthRepository,
        relayClient: OkHttpRendezvousRelayClient,
    ) : this(
        sdkManager = sdkManager,
        authRepository = authRepository,
        relayClient = relayClient as RendezvousRelayTransport,
    )

    companion object {
        private const val PROTOCOL_VERSION: UByte = 1u
        private const val DEFAULT_POLL_INTERVAL_MS: Long = 1_500L
        private const val MAX_POLL_DURATION_MS: Long = 180_000L

        fun defaultAndroidDeviceLabel(): String {
            val manufacturer = Build.MANUFACTURER?.trim().orEmpty()
            val model = Build.MODEL?.trim().orEmpty()
            val raw =
                when {
                    model.isBlank() -> "Android Device"
                    manufacturer.isBlank() -> model
                    model.startsWith(manufacturer, ignoreCase = true) -> model
                    else -> "$manufacturer $model"
                }
            return "$raw (Android)".take(96)
        }

        fun normalizeCheckCode(raw: String): String = raw.filter { it.isDigit() }.take(2)
    }

    /**
     * Classifies a scanned or pasted QR string as either a P2 hybrid PQ rendezvous payload
     * or a baseline A1 `catbird-pair://v1?s=&c=` pairing URI.
     */
    fun parseScannedQr(raw: String?): ScannedQrPayload? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null

        if (trimmed.startsWith("catbird-pair://", ignoreCase = true)) {
            val parsed = PairingPayloadCodec.decode(trimmed) ?: return null
            return ScannedQrPayload.BaselineOtcPairing(parsed)
        }

        if (trimmed.startsWith("{")) {
            val parsed = runCatching { sdkManager.parseQrRendezvous(trimmed) }.getOrNull()
            if (parsed != null) {
                return ScannedQrPayload.P2Rendezvous(rawJson = trimmed, payload = parsed)
            }
        }

        val fallback = PairingPayloadCodec.decode(trimmed)
        if (fallback != null) {
            return ScannedQrPayload.BaselineOtcPairing(fallback)
        }
        return null
    }

    /**
     * Runs the full New Device (pre-login) P2 QR rendezvous session until delegated login
     * completes, standard OAuth fallback is triggered, or the channel expires / is cancelled.
     */
    suspend fun runInitiatorSession(
        relayBaseUrl: String = BuildConfig.CATBIRD_HOME_DS_URL,
        deviceLabel: String = defaultAndroidDeviceLabel(),
        clientId: String = BuildConfig.CATBIRD_OAUTH_CLIENT_ID,
        pollIntervalMs: Long = DEFAULT_POLL_INTERVAL_MS,
        maxPollDurationMs: Long = MAX_POLL_DURATION_MS,
        oauthClientOverride: OAuthClient? = null,
        onState: (InitiatorQrState) -> Unit,
    ) {
        var channelUrl: String? = null
        var ephemeralKey: EphemeralDpopKey? = null
        try {
            onState(InitiatorQrState.CreatingChannel)
            val key = EphemeralDpopKey.generate()
            ephemeralKey = key
            val initiator =
                sdkManager.startQrRendezvousInitiator(
                    jktNew = key.jkt,
                    clientId = clientId,
                    deviceLabel = deviceLabel,
                )
            val offerBytes = initiator.offerBytes()
            val created = relayClient.createChannel(relayBaseUrl, offerBytes)
            channelUrl = created.channelUrl
            val qrJson = initiator.qrPayloadJson(created.channelUrl)
            onState(
                InitiatorQrState.ShowingQr(
                    qrJson = qrJson,
                    channelUrl = created.channelUrl,
                    expiresInSeconds = created.expiresInSeconds,
                ),
            )

            val deadlineMs = System.currentTimeMillis() + maxPollDurationMs
            // Stage 2: wait for Existing Device's `kem_accept` (ETag advances from "1" -> "2")
            val stage2Payload =
                pollUntilPayload(
                    channelUrl = created.channelUrl,
                    lastEtag = created.etag,
                    pollIntervalMs = pollIntervalMs,
                    deadlineMs = deadlineMs,
                ) ?: run {
                    onState(InitiatorQrState.Failed("QR sign-in expired or was cancelled on the other device."))
                    return
                }

            val checkCode = initiator.acceptKemReply(stage2Payload.bytes)
            onState(
                InitiatorQrState.ShowingCheckCode(
                    checkCode = checkCode,
                    channelUrl = created.channelUrl,
                ),
            )

            // Stage 3: wait for Existing Device's encrypted `handoff_bundle` (ETag advances from "2" -> "3")
            val stage3Payload =
                pollUntilPayload(
                    channelUrl = created.channelUrl,
                    lastEtag = stage2Payload.etag,
                    pollIntervalMs = pollIntervalMs,
                    deadlineMs = deadlineMs,
                ) ?: run {
                    onState(InitiatorQrState.Failed("Sign-in approval was cancelled or timed out."))
                    return
                }

            onState(InitiatorQrState.CompletingLogin)
            val bundle = initiator.finishHandoff(stage3Payload.bytes)
            // Destroy channel immediately after reading the single-use handoff frame
            relayClient.deleteChannel(created.channelUrl)
            channelUrl = null

            val outcome =
                authRepository
                    .completeDelegatedQrLogin(
                        bundle = bundle,
                        ephemeralKey = key,
                        oauthClientOverride = oauthClientOverride,
                    ).getOrThrow()

            when (outcome) {
                is DelegatedQrLoginOutcome.Authenticated ->
                    onState(
                        InitiatorQrState.DelegatedLoginComplete(
                            did = outcome.did,
                            appliedPartridgeHandoff = outcome.appliedPartridgeHandoff,
                        ),
                    )
                is DelegatedQrLoginOutcome.RequiresStandardOAuthFallback ->
                    onState(
                        InitiatorQrState.FallbackToStandardOAuth(
                            did = outcome.did,
                        ),
                    )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Timber.w("QR rendezvous initiator failed: %s", e.javaClass.simpleName)
            onState(
                InitiatorQrState.Failed(
                    e.message?.takeIf { it.isNotBlank() }
                        ?: "Could not complete QR sign-in. Try again or sign in with your handle.",
                ),
            )
        } finally {
            channelUrl?.let { url ->
                runCatching { relayClient.deleteChannel(url) }
            }
            ephemeralKey = null
        }
    }

    /**
     * Existing Device step 1: validates the scanned P2 QR payload, downloads stage-1 `offer`,
     * verifies commitment `k`, and writes stage-2 `kem_accept` (ZERO secrets!) so the New Device
     * can display the 2-digit check code for confirmation.
     */
    suspend fun prepareResponderApproval(qrJson: String): Result<PendingQrApprovalSession> =
        runCatching {
            val payload = sdkManager.parseQrRendezvous(qrJson)
            val stage1 =
                when (val poll = relayClient.getChannel(payload.r, ifNoneMatch = null)) {
                    is RendezvousPollResult.Payload -> poll
                    RendezvousPollResult.NotFound ->
                        throw IllegalStateException("This QR code has expired or was already used.")
                    RendezvousPollResult.NotModified ->
                        throw IllegalStateException("Unexpected relay response while fetching QR offer.")
                }

            val responder = sdkManager.acceptQrRendezvousOffer(qrJson, stage1.bytes)
            val kemAcceptBytes = responder.kemAcceptBytes()
            relayClient.updateChannel(
                channelUrl = payload.r,
                payloadBytes = kemAcceptBytes,
                ifMatch = stage1.etag,
            )

            PendingQrApprovalSession(
                channelUrl = payload.r,
                deviceLabel = responder.deviceLabel()?.takeIf { it.isNotBlank() } ?: "New Catbird Device",
                requestedJkt = responder.requestedJkt(),
                expectedCheckCode = responder.checkCode(),
                responder = responder,
            )
        }

    /**
     * Existing Device step 2: MUST be called ONLY after Android `BiometricPrompt` succeeds AND
     * the user enters the 2-digit check code displayed on the New Device.
     *
     * On biometric failure or check-code mismatch, immediately aborts and `DELETE`s the relay
     * channel without ever requesting OAuth delegation or releasing any Partridge secret.
     */
    suspend fun confirmResponderApproval(
        session: PendingQrApprovalSession,
        enteredCheckCode: String,
        biometricVerified: Boolean,
        appHandoffProvider: (suspend (did: String) -> PartridgeAppHandoff?)? = null,
    ): Result<QrApprovalOutcome> =
        runCatching {
            if (!biometricVerified) {
                relayClient.deleteChannel(session.channelUrl)
                throw SecurityException("Biometric or device screen-lock verification is required to approve a new device.")
            }

            val normalizedEntered = normalizeCheckCode(enteredCheckCode)
            val codesMatch =
                normalizedEntered.length == 2 &&
                    java.security.MessageDigest.isEqual(
                        normalizedEntered.toByteArray(Charsets.UTF_8),
                        session.expectedCheckCode.toByteArray(Charsets.UTF_8),
                    )
            if (!codesMatch) {
                relayClient.deleteChannel(session.channelUrl)
                throw IllegalArgumentException(
                    "Check code did not match. Sign-in was aborted to protect your account.",
                )
            }

            val activeDid =
                authRepository.currentAuthenticatedDidOrNull()
                    ?: sdkManager.currentDidOrNull()
                    ?: throw IllegalStateException("Sign in to your account before approving a new device.")

            // Probe AS device-delegation support (via Petrel `.well-known/oauth-authorization-server`).
            // Returns `null` cleanly when the user's PDS/AS does not advertise delegation.
            val delegation =
                authRepository
                    .requestDeviceDelegationForQr(
                        jktNew = session.requestedJkt,
                        deviceLabel = session.deviceLabel,
                        clientId = BuildConfig.CATBIRD_OAUTH_CLIENT_ID,
                        requestedScopes = AuthRepository.buildUpfrontOAuthScopeString(),
                    ).getOrNull()

            val partridgeHandoff = appHandoffProvider?.invoke(activeDid)

            val bundle =
                RendezvousHandoffBundle(
                    v = PROTOCOL_VERSION,
                    did = MlsSdkManager.stripDidFragment(activeDid),
                    issuer = delegation?.issuer,
                    tokenEndpoint = delegation?.token_endpoint,
                    delegatedAuthCode = delegation?.code,
                    scope = delegation?.scope,
                    appHandoff = partridgeHandoff,
                )

            val frameBytes = session.responder.sealConfirmedHandoff(normalizedEntered, bundle)
            relayClient.updateChannel(
                channelUrl = session.channelUrl,
                payloadBytes = frameBytes,
                ifMatch = "\"2\"",
            )

            QrApprovalOutcome(
                delegatedOAuth = delegation != null,
                includedPartridgeHandoff = partridgeHandoff != null,
                targetDid = bundle.did,
            )
        }.onFailure { err ->
            if (err !is CancellationException) {
                runCatching { relayClient.deleteChannel(session.channelUrl) }
            }
        }

    /**
     * Cancels an in-progress approval session and deletes the ephemeral relay channel immediately.
     */
    suspend fun abortResponderApproval(session: PendingQrApprovalSession) {
        runCatching { relayClient.deleteChannel(session.channelUrl) }
    }

    private suspend fun pollUntilPayload(
        channelUrl: String,
        lastEtag: String,
        pollIntervalMs: Long,
        deadlineMs: Long,
    ): RendezvousPollResult.Payload? {
        while (System.currentTimeMillis() < deadlineMs) {
            when (val result = relayClient.getChannel(channelUrl, ifNoneMatch = lastEtag)) {
                is RendezvousPollResult.Payload -> {
                    if (result.etag != lastEtag) {
                        return result
                    }
                }
                RendezvousPollResult.NotFound -> return null
                RendezvousPollResult.NotModified -> Unit
            }
            val remaining = deadlineMs - System.currentTimeMillis()
            if (remaining <= 0L) return null
            delay(minOf(pollIntervalMs, remaining))
        }
        return null
    }
}
