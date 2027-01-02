package blue.catbird.mls

import android.content.Context
import androidx.annotation.WorkerThread
import blue.catbird.data.auth.AndroidGatewaySessionStore
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.local.db.entity.MembershipEventEntity
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.data.local.db.entity.ReactionEntity
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.di.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import timber.log.Timber
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.Instant
import java.util.Date
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

enum class OwnDeviceLifecycleState {
    ACTIVE,
    DORMANT,
    PENDING_APPROVAL,
    PDS_ONLY,
    WITNESS_ANOMALY,
    REVOKED,
    UNKNOWN,
}

data class OwnDeviceSummary(
    val deviceId: String,
    val deviceName: String?,
    val status: OwnDeviceLifecycleState,
    val createdAt: String?,
    val lastActiveAt: String?,
    val dormantAt: String?,
    val isCurrentDevice: Boolean,
    val unrecognized: Boolean = false,
) {
    val canRevoke: Boolean
        get() = !isCurrentDevice && status != OwnDeviceLifecycleState.REVOKED && status != OwnDeviceLifecycleState.UNKNOWN

    val requiresSecurityAttention: Boolean
        get() =
            !isCurrentDevice &&
                (
                    unrecognized ||
                        status == OwnDeviceLifecycleState.PDS_ONLY ||
                        status == OwnDeviceLifecycleState.PENDING_APPROVAL ||
                        status == OwnDeviceLifecycleState.WITNESS_ANOMALY
                )
}

data class OwnDeviceSecurityAlert(
    val deviceId: String,
    val status: OwnDeviceLifecycleState,
    val deviceName: String? = null,
    val unrecognized: Boolean = true,
    val isWitnessAnomaly: Boolean = false,
    val detectedAtMs: Long = System.currentTimeMillis(),
)

@Serializable
data class ConversationSecurityNotice(
    val id: String,
    val conversationId: String,
    val systemMessageType: String,
    val text: String,
    val peerDid: String? = null,
    val deviceId: String? = null,
    val timestampMs: Long = System.currentTimeMillis(),
)

/** Explicit state for the optional firehose witness device-directory check (L32). */
enum class WitnessVerificationStatus(
    val label: String,
) {
    /** No witness endpoint is configured in this build or account. */
    NOT_CONFIGURED("not checked"),

    /** A witness endpoint is configured and used during device directory checks. */
    CONFIGURED("configured"),

    /** The witness reported a discrepancy between PDS and witness observations. */
    ANOMALY("anomaly detected"),
}

@Serializable
private data class PersistedSecurityNotices(
    val noticesByConversation: Map<String, List<ConversationSecurityNotice>> = emptyMap(),
    val pendingPeerKeyChangeDids: Set<String> = emptySet(),
)

private data class RegisteredPushGatewayMeta(
    val gatewayUrl: String,
    val appId: String,
    val pushKey: String,
)

data class MlsSessionEvidence(
    val accountPdsEndpoint: String?,
    val authenticatedApiEndpoint: String,
    val pdsSupportsSpaces: Boolean?,
    val grantedOauthScopes: List<String>?,
    val approvingMemberDid: String? = null,
)

data class PendingLabyrinthRecoveryNotice(
    val accountDid: String,
    val replacementRecoveryCode: String?,
    val rekeyedPasskeyCount: Int,
    val recoveryNeedsAttention: Boolean,
    val replacementRecoveryCodeDurablyStored: Boolean,
    val generation: ULong = 0uL,
) {
    val canAcknowledge: Boolean
        get() = generation > 0uL && replacementRecoveryCode != null && replacementRecoveryCodeDurablyStored
}

/**
 * Single clean-slate Android coordinator wrapping UniFFI [CatbirdMlsClient],
 * Spaces capability gating (`I15`), `ctl #2` default-off enforcement,
 * pre-cutover Room MLS artifact wiping (`I8`), `I9` background close/reopen,
 * FCM push gateway registration (`Spec §6.2`), and Labyrinth backup/restore.
 */
@Singleton
class MlsSdkManager private constructor(
    private val filesDir: File,
    private val databasesDir: File,
    private val keyStore: AndroidKeyStoreBridge,
    private val transportFactory: (accountDid: String?, homeDsEndpoint: String, manager: MlsSdkManager) -> AndroidPlatformTransport,
    private val mlsOptInReader: () -> Boolean,
    private val mlsOptInWriter: (Boolean) -> Unit,
    private val sessionDidProvider: () -> String?,
    private val incompleteWipeMarkers: IncompleteWipeMarkers,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val storedAccountCheck: (String) -> Boolean = { false },
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        keyStore: AndroidKeyStoreBridge,
        okHttpClient: OkHttpClient,
        settingsRepository: SettingsRepository,
        sessionManager: SessionManager,
        gatewaySessionStore: AndroidGatewaySessionStore,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
    ) : this(
        filesDir = context.applicationContext.filesDir,
        databasesDir =
            context.applicationContext.getDatabasePath("catbird_app.db").parentFile
                ?: File(context.applicationContext.applicationInfo.dataDir, "databases"),
        keyStore = keyStore,
        transportFactory = { owner, homeDs, mgr ->
            val pds = mgr.currentPdsEndpoint()
            val homeDid = mgr.currentHomeDsDid()
            AndroidPlatformTransport(
                okHttpClient = okHttpClient,
                authHeaderProvider = {
                    val session = sessionManager.getSession()?.takeIf { canonicalDidEquals(it.did, owner) }
                    val token =
                        owner?.let(gatewaySessionStore::peekSession)
                            ?: session?.gatewaySessionId ?: session?.accessToken
                    token?.takeIf { it.isNotBlank() }?.let { "Bearer $it" }
                },
                defaultHomeDsEndpoint = homeDs,
                accountDid = owner,
                accountPdsEndpoint = mgr.currentAccountPdsEndpoint(),
                cachePushReadToken = { token, expires -> if (owner != null) mgr.cachePushReadToken(owner, token, expires) },
                pdsEndpointProvider = { pds },
                homeDsDidProvider = { homeDid },
            )
        },
        mlsOptInReader = { settingsRepository.mlsChatEnabled },
        mlsOptInWriter = { enabled -> settingsRepository.mlsChatEnabled = enabled },
        sessionDidProvider = {
            gatewaySessionStore.peekSession(null)?.let { sessionManager.getSession()?.did }
                ?: sessionManager.getSession()?.did
        },
        incompleteWipeMarkers = IncompleteWipeStore(context),
        ioDispatcher = ioDispatcher,
        storedAccountCheck = { memberDid ->
            gatewaySessionStore.peekSession(memberDid) != null || sessionManager.hasStoredAccount(memberDid)
        },
    )

    // Ordered foreground/background SQLCipher open-close state gate (`I9`).
    // Always acquire [lifecycleGateLock] BEFORE [clientLock] (never the reverse).
    private val lifecycleGateLock = Any()
    private var isAppForegrounded: Boolean = false
    private var activeBackgroundLeases: Int = 0

    private val clientLock = Any()
    private var activeClient: CatbirdMlsClient? = null

    /**
     * The account [activeClient] was opened for; null when no client is open. Guarded by
     * [clientLock]. This is not [activeDid]: a client can be opened before any session hand-off
     * has named an account (a resume opens one for the stored session's account), and
     * [activeDid] can move to another account while the client is still the old one's. Anything
     * that acts on an account through the client checks this field, never [activeDid] alone.
     */
    private var activeClientDid: String? = null
    private var activeTransport: AndroidPlatformTransport? = null
    private val enrollmentLock = Any()
    private var enrolledClient: CatbirdMlsClient? = null
    private var activeDid: String? = null
    private var activeApprovingMemberDid: String? = null
    private var activeGrantedScopes: List<String> = emptyList()
    private var activeAccountPdsEndpoint: String? = null
    private var activePdsEndpoint: String = ""
    private var activeHomeDsDid: String = DEFAULT_HOME_DS_DID
    private var activeHomeDsEndpoint: String = DEFAULT_HOME_DS_ENDPOINT
    private var latestFcmToken: String? = null
    private var preCutoverWiped: Boolean = false

    // Per-account wipe fence, guarded by [clientLock]. [accountRevisions] and
    // [tombstonedAccounts] are keyed by [normalizeAccountDid] and live for the process.
    // [incompletePurges] is keyed by [accountDidHashHex] and backed by [incompleteWipeMarkers],
    // so files left behind under a destroyed key stay fenced across restarts until deleted.
    private val accountRevisions = mutableMapOf<String, Long>()
    private val tombstonedAccounts = mutableSetOf<String>()
    private val incompletePurges = mutableSetOf<String>().apply { addAll(incompleteWipeMarkers.all()) }

    // Accounts with a sign-out, removal or purge in progress, keyed by [normalizeAccountDid];
    // see [beginAccountTeardown]. A concurrent set of its own rather than state under
    // [clientLock], so that the teardown can mark its account while it holds its own state
    // lock, without waiting behind a client open or wipe.
    private val accountsInTeardown: MutableSet<String> =
        java.util.concurrent.ConcurrentHashMap
            .newKeySet()

    /** A close was asked for while the client's account was in teardown. Guarded by [clientLock]. */
    private var closeDeferredForTeardown: Boolean = false

    private val outboxDrainCoalescer = OutboxDrainCoalescer()
    private val outboxDrainExecutor =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "catbird-mls-outbox-drain").apply { isDaemon = true }
        }
    private val lifecycleActionExecutor =
        Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "catbird-mls-lifecycle").apply { isDaemon = true }
        }

    internal var retireDeviceHook: ((CatbirdMlsClient?, String) -> Unit)? = null
    internal var deleteAccountDataHook: ((CatbirdMlsClient?, String) -> Unit)? = null
    internal var openClientForDeleteOverride:
        ((CatbirdMlsClientConfig, PlatformKeyStore, PlatformTransport, PlatformChangeObserver) -> CatbirdMlsClient)? =
        null
    internal var openClientOverride:
        ((CatbirdMlsClientConfig, PlatformKeyStore, PlatformTransport, PlatformChangeObserver) -> CatbirdMlsClient)? =
        null
    internal var restorePasskeyPrfHook: ((CatbirdMlsClient?, ByteArray, ByteArray) -> LabyrinthBackupStatus)? = null
    internal var workspaceClientFactoryOverride: ((CatbirdMlsClient?) -> WorkspaceClientInterface)? = null
    internal var workspaceAdmissionTransportOverride: PlatformTransport? = null

    private val _sessionRoutingFlow = MutableStateFlow<MlsSessionRouting?>(null)
    val sessionRoutingFlow: StateFlow<MlsSessionRouting?> = _sessionRoutingFlow.asStateFlow()

    private val _workspacesFlow = MutableStateFlow<List<WorkspaceSummary>>(emptyList())
    val workspacesFlow: StateFlow<List<WorkspaceSummary>> = _workspacesFlow.asStateFlow()

    private val _joinedGroupsWithoutChannelsFlow = MutableStateFlow<List<JoinedGroupWithoutChannels>>(emptyList())
    val joinedGroupsWithoutChannelsFlow: StateFlow<List<JoinedGroupWithoutChannels>> =
        _joinedGroupsWithoutChannelsFlow.asStateFlow()

    private val _localBlockedDidsFlow = MutableStateFlow<Set<String>>(emptySet())
    val localBlockedDidsFlow: StateFlow<Set<String>> = _localBlockedDidsFlow.asStateFlow()

    private val _workspaceChannelIdsFlow = MutableStateFlow<Set<String>>(emptySet())
    val workspaceChannelIdsFlow: StateFlow<Set<String>> = _workspaceChannelIdsFlow.asStateFlow()

    private val _od1cEnforcementEnabledFlow = MutableStateFlow(false)
    val od1cEnforcementEnabledFlow: StateFlow<Boolean> = _od1cEnforcementEnabledFlow.asStateFlow()

    private val _channelAuthOutageByConversationFlow =
        MutableStateFlow<Map<String, ChannelAuthOutageState>>(emptyMap())
    val channelAuthOutageByConversationFlow: StateFlow<Map<String, ChannelAuthOutageState>> =
        _channelAuthOutageByConversationFlow.asStateFlow()

    private val _mlsEnabledFlow = MutableStateFlow(mlsOptInReader())
    val mlsEnabledFlow: StateFlow<Boolean> = _mlsEnabledFlow.asStateFlow()

    private val _spacesStatusFlow =
        MutableStateFlow(
            SpacesEligibilityStatus(
                eligible = false,
                blueskyDmsAvailable = true,
                reason = SpacesUnavailableReason.PdsDoesNotSupportSpaces,
                userMessage = "ATProto Spaces is required for encrypted MLS chat. Bluesky DMs remain active.",
            ),
        )
    val spacesStatusFlow: StateFlow<SpacesEligibilityStatus> = _spacesStatusFlow.asStateFlow()

    private val _conversationsFlow = MutableStateFlow<List<ConversationEntity>>(emptyList())
    val conversationsFlow: StateFlow<List<ConversationEntity>> = _conversationsFlow.asStateFlow()

    private val _requestsFlow = MutableStateFlow<List<RequestRow>>(emptyList())
    val requestsFlow: StateFlow<List<RequestRow>> = _requestsFlow.asStateFlow()

    private val _messagesByConvoFlow = MutableStateFlow<Map<String, List<MessageEntity>>>(emptyMap())

    // A terminal control can change message rows without emitting MessagesUpdated. Only live
    // collectors reload their own room when native announces a change to conversations.
    private val conversationChanges = MutableStateFlow(0L)
    private val messageReads = mutableMapOf<String, Any>()

    // Control rows are hidden from the message list but still count towards the read cursor.
    private val latestControlSeqByConvo = mutableMapOf<String, Long>()
    private val _membersByConvoFlow = MutableStateFlow<Map<String, List<MemberEntity>>>(emptyMap())
    private val _reactionsByConvoFlow = MutableStateFlow<Map<String, List<ReactionEntity>>>(emptyMap())
    private val reactionsIndexByConvo = mutableMapOf<String, LinkedHashMap<ReactionKey, ReactionEntity>>()
    private val _membershipEventsByConvoFlow =
        MutableStateFlow<Map<String, List<MembershipEventEntity>>>(emptyMap())

    private fun signedOutBackupStatus() =
        LabyrinthBackupStatus(
            backupEnabled = false,
            mailboxSpaceUri = "",
            hasRecoveryCode = false,
            hasPasskeyPrf = false,
            recoveryNeedsAttention = false,
            epochSeq = 0uL,
            activeDeviceIds = emptyList(),
            recoveryMethodStale = false,
            rotationExclusions = emptyList(),
            pendingDirectoryEpoch = null,
            directoryPublicationStalled = false,
            directoryPublicationRetryCount = 0uL,
            directoryPublicationError = null,
        )

    private val _labyrinthStatusFlow = MutableStateFlow(signedOutBackupStatus())
    val labyrinthStatusFlow: StateFlow<LabyrinthBackupStatus> = _labyrinthStatusFlow.asStateFlow()

    private val _pendingRecoveryNoticeFlow = MutableStateFlow<PendingLabyrinthRecoveryNotice?>(null)
    val pendingRecoveryNoticeFlow: StateFlow<PendingLabyrinthRecoveryNotice?> =
        _pendingRecoveryNoticeFlow.asStateFlow()

    private val _inviteLinkChangesFlow = MutableStateFlow(0L)
    val inviteLinkChangesFlow: StateFlow<Long> = _inviteLinkChangesFlow.asStateFlow()

    private val _ownDeviceInventoryFlow = MutableStateFlow<List<OwnDeviceSummary>>(emptyList())
    val ownDeviceInventoryFlow: StateFlow<List<OwnDeviceSummary>> = _ownDeviceInventoryFlow.asStateFlow()

    private val _ownDeviceSecurityAlertsFlow = MutableStateFlow<List<OwnDeviceSecurityAlert>>(emptyList())
    val ownDeviceSecurityAlertsFlow: StateFlow<List<OwnDeviceSecurityAlert>> = _ownDeviceSecurityAlertsFlow.asStateFlow()

    private val _conversationSecurityNoticesFlow =
        MutableStateFlow<Map<String, List<ConversationSecurityNotice>>>(emptyMap())
    val conversationSecurityNoticesFlow: StateFlow<Map<String, List<ConversationSecurityNotice>>> =
        _conversationSecurityNoticesFlow.asStateFlow()

    private val _peerRepinAlertsFlow = MutableStateFlow<Set<String>>(emptySet())
    val peerRepinAlertsFlow: StateFlow<Set<String>> = _peerRepinAlertsFlow.asStateFlow()

    private val _witnessAnomalyFlow = MutableStateFlow<String?>(null)
    val witnessAnomalyFlow: StateFlow<String?> = _witnessAnomalyFlow.asStateFlow()

    private val _witnessStatusFlow = MutableStateFlow(WitnessVerificationStatus.NOT_CONFIGURED)
    val witnessStatusFlow: StateFlow<WitnessVerificationStatus> = _witnessStatusFlow.asStateFlow()

    internal var defaultWitnessEndpointProvider: () -> String? = { null }

    private val securityNoticesLock = Any()
    private val pendingPeerKeyChangeDids = LinkedHashSet<String>()
    private val lastLeaveOutcomes = ConcurrentHashMap<String, LeaveConversationOutcome?>()
    private val registeredPushGatewayMeta = ConcurrentHashMap<String, RegisteredPushGatewayMeta>()

    @Volatile
    private var onBlockReconcileNeeded: (() -> Unit)? = null

    internal fun setOnBlockReconcileNeeded(callback: (() -> Unit)?) {
        onBlockReconcileNeeded = callback
    }

    fun lastLeaveOutcome(conversationId: String): LeaveConversationOutcome? = lastLeaveOutcomes[conversationId]

    internal val changeObserver =
        object : PlatformChangeObserver {
            override fun onChange(event: PlatformChangeEvent) {
                when (event) {
                    is PlatformChangeEvent.ConversationsUpdated,
                    is PlatformChangeEvent.Resumed,
                    -> {
                        conversationChanges.update { it + 1 }
                        refreshConversations()
                        refreshRequests()
                    }

                    is PlatformChangeEvent.RequestsUpdated -> refreshRequests()

                    is PlatformChangeEvent.MessagesUpdated -> {
                        refreshConversations()
                        getMessagesSnapshot(event.conversationId)
                    }

                    is PlatformChangeEvent.GroupMetadataUpdated -> {
                        refreshConversations()
                        refreshGroupMetadata(event.conversationId)
                    }

                    is PlatformChangeEvent.InviteLinksUpdated,
                    is PlatformChangeEvent.JoinRequestsUpdated,
                    -> {
                        val convoId =
                            when (event) {
                                is PlatformChangeEvent.InviteLinksUpdated -> event.conversationId
                                is PlatformChangeEvent.JoinRequestsUpdated -> event.conversationId
                                else -> ""
                            }
                        _inviteLinkChangesFlow.update { it + 1 }
                        refreshConversations()
                        getMembersSnapshot(convoId)
                    }

                    is PlatformChangeEvent.LabyrinthStatusChanged -> refreshLabyrinthStatus()

                    is PlatformChangeEvent.UnrecognizedOwnDeviceDetected ->
                        handleUnrecognizedOwnDeviceDetected(event)

                    is PlatformChangeEvent.UnexpectedOwnLeafAdded ->
                        handleUnexpectedOwnLeafAdded(event)

                    is PlatformChangeEvent.OwnDeviceAddedWithRecoveryCode ->
                        handleOwnDeviceAddedWithRecoveryCode(event)

                    is PlatformChangeEvent.PeerDeviceAdded ->
                        handlePeerDeviceAdded(event)

                    is PlatformChangeEvent.PeerIdentityKeyChanged ->
                        handlePeerIdentityKeyChanged(event)

                    is PlatformChangeEvent.SpacesEligibilityChanged,
                    is PlatformChangeEvent.Backgrounded,
                    -> Unit
                }
            }
        }

    private fun handleUnrecognizedOwnDeviceDetected(event: PlatformChangeEvent.UnrecognizedOwnDeviceDetected) {
        val parsedStatus = parseLifecycleStatus(event.status)
        val isWitness =
            parsedStatus == OwnDeviceLifecycleState.WITNESS_ANOMALY ||
                event.status.contains("witness", ignoreCase = true)
        recordOwnDeviceSecurityAlert(
            OwnDeviceSecurityAlert(
                deviceId = event.deviceId,
                status = if (isWitness) OwnDeviceLifecycleState.WITNESS_ANOMALY else parsedStatus,
                unrecognized = true,
                isWitnessAnomaly = isWitness,
            ),
        )
        if (isWitness) {
            _witnessStatusFlow.value = WitnessVerificationStatus.ANOMALY
            _witnessAnomalyFlow.value =
                "Transparency witness detected a device directory discrepancy " +
                "(${event.deviceId.takeLast(6)}). Review your devices."
        }
    }

    /**
     * This device added a new device to the account's encrypted chats because it held the
     * recovery code. The core reports each device once; it is listed for review, not as an
     * unrecognized device, since the recovery proof checked out.
     */
    private fun handleOwnDeviceAddedWithRecoveryCode(event: PlatformChangeEvent.OwnDeviceAddedWithRecoveryCode) {
        recordOwnDeviceSecurityAlert(
            OwnDeviceSecurityAlert(
                deviceId = event.deviceId,
                status = OwnDeviceLifecycleState.ACTIVE,
                unrecognized = false,
            ),
        )
    }

    private fun handleUnexpectedOwnLeafAdded(event: PlatformChangeEvent.UnexpectedOwnLeafAdded) {
        recordOwnDeviceSecurityAlert(
            OwnDeviceSecurityAlert(
                deviceId = event.deviceId,
                status = OwnDeviceLifecycleState.PDS_ONLY,
                unrecognized = true,
            ),
        )
        appendConversationSecurityNotice(
            ConversationSecurityNotice(
                id = "sec-own-leaf-${event.conversationId}-${event.deviceId}",
                conversationId = event.conversationId,
                systemMessageType = MLS_SECURITY_UNEXPECTED_OWN_LEAF,
                text = formatUnexpectedOwnLeafNotice(event.deviceId),
                deviceId = event.deviceId,
            ),
        )
    }

    private fun handlePeerDeviceAdded(event: PlatformChangeEvent.PeerDeviceAdded) {
        val canonicalPeer = stripDidFragment(event.peerDid)
        val memberName =
            getMemberSnapshot(event.conversationId, canonicalPeer)?.let {
                it.displayName ?: it.handle
            } ?: canonicalPeer.takeLast(12)
        appendConversationSecurityNotice(
            ConversationSecurityNotice(
                id = "sec-peer-dev-${event.conversationId}-$canonicalPeer-${event.deviceId}",
                conversationId = event.conversationId,
                systemMessageType = MLS_SECURITY_PEER_DEVICE_ADDED,
                text = formatPeerDeviceAddedNotice(memberName, event.deviceId),
                peerDid = canonicalPeer,
                deviceId = event.deviceId,
            ),
        )
    }

    private fun handlePeerIdentityKeyChanged(event: PlatformChangeEvent.PeerIdentityKeyChanged) {
        val canonicalPeer = stripDidFragment(event.peerDid)
        if (canonicalPeer.isEmpty()) return
        val normalizedPeer = canonicalPeer.lowercase()
        synchronized(securityNoticesLock) {
            pendingPeerKeyChangeDids += normalizedPeer
        }
        _peerRepinAlertsFlow.update { it + normalizedPeer }
        val matchingConvos =
            _membersByConvoFlow.value
                .filterValues { members ->
                    members.any { canonicalDidEquals(it.did, canonicalPeer) }
                }.keys
        for (convoId in matchingConvos) {
            val memberName =
                getMemberSnapshot(convoId, canonicalPeer)?.let {
                    it.displayName ?: it.handle
                } ?: canonicalPeer.takeLast(12)
            appendConversationSecurityNotice(
                ConversationSecurityNotice(
                    id = "sec-peer-key-$convoId-$canonicalPeer",
                    conversationId = convoId,
                    systemMessageType = MLS_SECURITY_PEER_IDENTITY_KEY_CHANGED,
                    text = formatPeerIdentityKeyChangedNotice(memberName),
                    peerDid = canonicalPeer,
                ),
            )
        }
        persistSecurityNoticesForActiveAccount()
    }

    internal fun dispatchChangeEventForTesting(event: PlatformChangeEvent) {
        changeObserver.onChange(event)
    }

    fun recordDeviceAddedPushAlert(deviceId: String) {
        val cleaned = deviceId.trim()
        if (cleaned.isEmpty()) return
        recordOwnDeviceSecurityAlert(
            OwnDeviceSecurityAlert(
                deviceId = cleaned,
                status = OwnDeviceLifecycleState.PENDING_APPROVAL,
                unrecognized = true,
            ),
        )
    }

    private fun parseLifecycleStatus(raw: String): OwnDeviceLifecycleState =
        when (raw.trim().lowercase()) {
            "active" -> OwnDeviceLifecycleState.ACTIVE
            "dormant" -> OwnDeviceLifecycleState.DORMANT
            "pending_approval", "pending" -> OwnDeviceLifecycleState.PENDING_APPROVAL
            "pds_only" -> OwnDeviceLifecycleState.PDS_ONLY
            "witness_only", "witness_anomaly" -> OwnDeviceLifecycleState.WITNESS_ANOMALY
            "revoked" -> OwnDeviceLifecycleState.REVOKED
            else -> OwnDeviceLifecycleState.UNKNOWN
        }

    private fun recordOwnDeviceSecurityAlert(alert: OwnDeviceSecurityAlert) {
        val normalizedId = alert.deviceId.trim().lowercase()
        if (normalizedId.isEmpty()) return
        _ownDeviceSecurityAlertsFlow.update { existing ->
            val filtered = existing.filterNot { it.deviceId.trim().lowercase() == normalizedId }
            filtered + alert
        }
    }

    private fun securityNoticesFileFor(did: String): File {
        val hash = accountDidHashHex(stripDidFragment(did))
        return File(File(filesDir, "catbird-mls"), "security-notices-$hash.json")
    }

    private fun securityNoticeOwnerDid(): String? =
        (synchronized(clientLock) { activeClientDid ?: activeDid } ?: sessionDidProvider())
            ?.let(::stripDidFragment)
            ?.takeIf { it.isNotBlank() }

    internal fun loadPersistedSecurityNotices(did: String) {
        val file = securityNoticesFileFor(did)
        val loaded =
            synchronized(securityNoticesLock) {
                if (!file.exists()) {
                    null
                } else {
                    runCatching {
                        payloadJsonSerializer.decodeFromString<PersistedSecurityNotices>(
                            file.readText(Charsets.UTF_8),
                        )
                    }.onFailure { Timber.w(it, "Failed to decode persisted security notices") }
                        .getOrNull()
                }
            }
        synchronized(securityNoticesLock) {
            pendingPeerKeyChangeDids.clear()
            if (loaded != null) {
                pendingPeerKeyChangeDids.addAll(loaded.pendingPeerKeyChangeDids)
                _conversationSecurityNoticesFlow.value = loaded.noticesByConversation
                _peerRepinAlertsFlow.update { it + loaded.pendingPeerKeyChangeDids }
            }
        }
    }

    private fun persistSecurityNoticesForActiveAccount() {
        val owner = securityNoticeOwnerDid() ?: return
        persistSecurityNotices(owner)
    }

    private fun persistSecurityNotices(did: String) {
        val snapshot =
            synchronized(securityNoticesLock) {
                PersistedSecurityNotices(
                    noticesByConversation = _conversationSecurityNoticesFlow.value,
                    pendingPeerKeyChangeDids = pendingPeerKeyChangeDids.toSet(),
                )
            }
        runCatching {
            val file = securityNoticesFileFor(did)
            file.parentFile?.mkdirs()
            val encoded = payloadJsonSerializer.encodeToString(snapshot)
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(encoded, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(encoded, Charsets.UTF_8)
                tmp.delete()
            }
        }.onFailure { Timber.w(it, "Failed to persist security notices") }
    }

    private fun materializePendingPeerKeyChangeNotices(
        conversationId: String,
        members: List<MemberEntity>,
    ) {
        val pendingPeers = synchronized(securityNoticesLock) { pendingPeerKeyChangeDids.toSet() }
        if (pendingPeers.isEmpty()) return
        for (member in members) {
            val canonicalPeer = stripDidFragment(member.did)
            if (canonicalPeer.lowercase() in pendingPeers) {
                val memberName = member.displayName ?: member.handle ?: canonicalPeer.takeLast(12)
                appendConversationSecurityNotice(
                    ConversationSecurityNotice(
                        id = "sec-peer-key-$conversationId-$canonicalPeer",
                        conversationId = conversationId,
                        systemMessageType = MLS_SECURITY_PEER_IDENTITY_KEY_CHANGED,
                        text = formatPeerIdentityKeyChangedNotice(memberName),
                        peerDid = canonicalPeer,
                    ),
                )
            }
        }
    }

    private fun appendConversationSecurityNotice(notice: ConversationSecurityNotice) {
        var added = false
        _conversationSecurityNoticesFlow.update { current ->
            val existing = current[notice.conversationId].orEmpty()
            if (existing.any { it.id == notice.id }) {
                current
            } else {
                added = true
                current + (notice.conversationId to (existing + notice))
            }
        }
        if (added) {
            persistSecurityNoticesForActiveAccount()
        }
    }

    fun acknowledgeConversationSecurityNotice(
        conversationId: String,
        noticeId: String,
    ) {
        var removedPeer: String? = null
        _conversationSecurityNoticesFlow.update { current ->
            val existing = current[conversationId].orEmpty()
            val target = existing.firstOrNull { it.id == noticeId }
            removedPeer = target?.peerDid?.let(::stripDidFragment)?.lowercase()
            val updated = existing.filterNot { it.id == noticeId }
            if (updated.isEmpty()) {
                current - conversationId
            } else {
                current + (conversationId to updated)
            }
        }
        val peer = removedPeer
        if (peer != null) {
            val stillPresent =
                _conversationSecurityNoticesFlow.value.values
                    .flatten()
                    .any {
                        it.systemMessageType == MLS_SECURITY_PEER_IDENTITY_KEY_CHANGED &&
                            it.peerDid?.let(::stripDidFragment)?.lowercase() == peer
                    }
            if (!stillPresent) {
                synchronized(securityNoticesLock) {
                    pendingPeerKeyChangeDids.remove(peer)
                }
            }
        }
        persistSecurityNoticesForActiveAccount()
    }

    fun acknowledgeAllConversationSecurityNotices(conversationId: String) {
        val removedPeers =
            _conversationSecurityNoticesFlow.value[conversationId]
                .orEmpty()
                .mapNotNull { it.peerDid?.let(::stripDidFragment)?.lowercase() }
                .toSet()
        _conversationSecurityNoticesFlow.update { current -> current - conversationId }
        if (removedPeers.isNotEmpty()) {
            val remainingPeers =
                _conversationSecurityNoticesFlow.value.values
                    .flatten()
                    .filter { it.systemMessageType == MLS_SECURITY_PEER_IDENTITY_KEY_CHANGED }
                    .mapNotNull { it.peerDid?.let(::stripDidFragment)?.lowercase() }
                    .toSet()
            synchronized(securityNoticesLock) {
                pendingPeerKeyChangeDids.removeAll(removedPeers - remainingPeers)
            }
        }
        persistSecurityNoticesForActiveAccount()
    }

    fun observeConversationSecurityNotices(conversationId: String): Flow<List<ConversationSecurityNotice>> =
        conversationSecurityNoticesFlow.map { it[conversationId].orEmpty() }

    fun observeOwnDeviceSecurityAlerts(): Flow<List<OwnDeviceSecurityAlert>> = ownDeviceSecurityAlertsFlow

    fun observeWitnessAnomaly(): Flow<String?> = witnessAnomalyFlow

    fun observeWitnessStatus(): Flow<WitnessVerificationStatus> = witnessStatusFlow

    fun observeOwnDeviceInventory(): Flow<List<OwnDeviceSummary>> = ownDeviceInventoryFlow

    fun observePeerRepinAlerts(): Flow<Set<String>> = peerRepinAlertsFlow

    fun isMlsChatEnabled(): Boolean = mlsOptInReader()

    fun setMlsChatEnabled(enabled: Boolean) {
        mlsOptInWriter(enabled)
        _mlsEnabledFlow.value = enabled
        if (!enabled) {
            // Chat pushes are off with chat: drop the sealed-wake key for this account.
            (synchronized(clientLock) { activeDid } ?: sessionDidProvider())
                ?.takeIf { it.isNotBlank() }
                ?.let { keyStore.deletePushWakeKey(accountDidHashHex(stripDidFragment(it))) }
            closeActiveClient()
        }
    }

    internal fun currentDidOrNull(): String? =
        (synchronized(clientLock) { activeDid } ?: sessionDidProvider())
            ?.let(::stripDidFragment)
            ?.takeIf { it.isNotBlank() }

    private fun currentAccountPdsEndpoint(): String? = synchronized(clientLock) { activeAccountPdsEndpoint }

    internal fun currentPdsEndpoint(): String = synchronized(clientLock) { activePdsEndpoint }

    internal fun currentHomeDsDid(): String = stripDidFragment(synchronized(clientLock) { activeHomeDsDid })

    internal fun currentActorDeviceIdOrNull(): String? {
        val did = currentDidOrNull() ?: return null
        return getOrCreateDeviceId(did)
    }

    fun peekCurrentDeviceId(did: String? = currentDidOrNull()): String? {
        val canonicalDid = did?.let(::stripDidFragment)?.takeIf { it.isNotBlank() } ?: return null
        val hash = accountDidHashHex(canonicalDid)
        val rawBytes = keyStore.loadSignatureKeypair("$hash:device_id") ?: return null
        val stored = rawBytes.toString(Charsets.UTF_8).trim()
        val candidate =
            if (stored.startsWith("android-", ignoreCase = true)) {
                stored.substring("android-".length)
            } else {
                stored
            }
        return runCatching { UUID.fromString(candidate).toString().lowercase() }.getOrNull()
    }

    fun storageRootPath(): String = File(filesDir, "catbird-mls").absolutePath

    fun pushFetchTransportOrNull(): PushFetchTransport? =
        synchronized(clientLock) {
            activeTransport ?: if (isMlsChatEnabled()) transportFactory(currentDidOrNull(), activeHomeDsEndpoint, this) else null
        }

    fun ensurePreCutoverWipeOnce() {
        synchronized(clientLock) {
            if (!preCutoverWiped) {
                wipePreCutoverAndroidArtifacts(filesDir = filesDir, databasesDir = databasesDir)
                preCutoverWiped = true
            }
        }
    }

    /**
     * The account's wipe revision. A caller that is about to resolve session evidence reads it
     * first and passes it to [onAccountSessionAvailable], which refuses the hand-off when the
     * account was fenced or wiped in between.
     */
    fun accountRevision(did: String): Long =
        synchronized(clientLock) {
            accountRevisions[normalizeAccountDid(did)] ?: 0L
        }

    /**
     * Fences [did] ahead of a sign-out, removal or purge: every revision read before this call
     * is now stale, and the account is tombstoned so no path opens (and so recreates) its
     * storage. An already open client stays open so the caller can still retire the device
     * over the network before [purgeAccountState]. Only a later [onAccountSessionAvailable]
     * carrying the new revision lifts the tombstone.
     */
    fun invalidateAccount(did: String): Long =
        synchronized(clientLock) {
            invalidateAccountLocked(normalizeAccountDid(did))
        }

    internal fun isAccountTombstoned(did: String): Boolean =
        synchronized(clientLock) {
            normalizeAccountDid(did) in tombstonedAccounts
        }

    private fun invalidateAccountLocked(accountKey: String): Long {
        if (accountKey.isEmpty()) return 0L
        tombstonedAccounts += accountKey
        val next = (accountRevisions[accountKey] ?: 0L) + 1L
        accountRevisions[accountKey] = next
        return next
    }

    /**
     * Applies session evidence resolved from the authenticated production session.
     * Missing endpoint, capability, or grant evidence is ineligible; no value is inferred.
     * Under `ctl #2`, callers pass unknown evidence without making MLS network calls while
     * chat is disabled.
     *
     * [expectedRevision] is the [accountRevision] the caller read when it bound itself to the
     * account. The hand-off is refused, and nothing changes, when the account was fenced or
     * wiped since, or when the account is tombstoned and the caller presents no revision.
     *
     * @return false when the hand-off was refused.
     */
    fun onAccountSessionAvailable(
        did: String,
        evidence: MlsSessionEvidence,
        expectedRevision: Long? = null,
    ): Boolean {
        ensurePreCutoverWipeOnce()
        val normalizedDid = stripDidFragment(did)
        synchronized(clientLock) {
            val accountKey = normalizeAccountDid(normalizedDid)
            val accountHash = accountDidHashHex(normalizedDid)
            if (expectedRevision != null && expectedRevision != (accountRevisions[accountKey] ?: 0L)) {
                Timber.w("Refused a stale MLS session hand-off: the account was wiped after the caller bound to it")
                return false
            }
            if (accountKey in tombstonedAccounts && expectedRevision == null) {
                Timber.w("Refused an MLS session hand-off for a wiped account without a fresh sign-in")
                return false
            }
            if (accountHash in incompletePurges) {
                // The earlier wipe destroyed the keys but left files. A new key cannot open
                // them, so finish the wipe before Rust is given the account again.
                if (deleteAccountStorageLocked(accountHash).isNotEmpty()) {
                    Timber.e("Refused an MLS session hand-off: files from an earlier wipe are still on disk")
                    _spacesStatusFlow.value =
                        unknownEligibility(
                            "Encrypted chat data from an earlier sign-out could not be cleared from this device, " +
                                "so encrypted chat is unavailable for this account. Clearing the app's storage " +
                                "removes it. Standard Bluesky DMs remain active.",
                        )
                    return false
                }
                incompletePurges -= accountHash
                incompleteWipeMarkers.remove(accountHash)
            }
            tombstonedAccounts -= accountKey
            val normalizedMemberDid =
                evidence.approvingMemberDid
                    ?.let(::normalizeAccountDid)
                    ?.takeIf { it.isNotBlank() }
            val expectedClientDid = normalizedMemberDid ?: normalizedDid
            if (activeDid != null && activeDid != normalizedDid && !canonicalDidEquals(activeClientDid, expectedClientDid)) {
                closeActiveClientLocked()
            }
            // A client opened for another account before any hand-off named one (see
            // [activeClientDid]) must not be adopted as this account's.
            if (activeClient != null && !canonicalDidEquals(activeClientDid, expectedClientDid)) {
                closeActiveClientLocked()
            }
            activeDid = normalizedDid
            activeApprovingMemberDid = normalizedMemberDid
            activeGrantedScopes = evidence.grantedOauthScopes.orEmpty().toList()
            activePdsEndpoint = evidence.authenticatedApiEndpoint.trim().trimEnd('/')
            activeAccountPdsEndpoint = evidence.accountPdsEndpoint?.trim()?.trimEnd('/')
            activeHomeDsDid = DEFAULT_HOME_DS_DID
            activeHomeDsEndpoint = DEFAULT_HOME_DS_ENDPOINT
        }
        val routing =
            runCatching {
                MlsWorkspaceBridge.resolveSessionRouting(normalizedDid, activeApprovingMemberDid)
            }.onFailure { err ->
                Timber.w(err, "Invalid MLS session identity routing for %s", normalizedDid)
            }.getOrNull()
        _sessionRoutingFlow.value = routing
        if (routing is MlsSessionRouting.RouteToApprovingMember) {
            Timber.i(
                "Group session %s detected; blocking group-DID MLS enrollment and routing to %s",
                routing.groupDid,
                routing.memberDid,
            )
            val memberAvailable = storedAccountCheck(routing.memberDid)
            if (!memberAvailable) {
                closeActiveClient()
                return true
            }
            if (isMlsChatEnabled() && _spacesStatusFlow.value.eligible) {
                openClientIfEligible(routing.memberDid)
            }
            return true
        }
        val scopes = evidence.grantedOauthScopes
        val missingScopes =
            scopes?.let { granted ->
                REQUIRED_SPACES_OAUTH_SCOPES.filterNot { required ->
                    scopeGranted(granted, required, normalizedDid)
                }
            }
        val eligibility =
            when {
                scopes == null ->
                    unknownEligibility(
                        "Could not verify this session's permissions. Check your connection and retry. Standard Bluesky DMs remain active.",
                    )
                !missingScopes.isNullOrEmpty() ->
                    SpacesEligibilityStatus(
                        eligible = false,
                        blueskyDmsAvailable = true,
                        reason = SpacesUnavailableReason.MissingOAuthScopes(missingScopes),
                        userMessage =
                            "Approve encrypted chat permissions for your account to finish setup. " +
                                "Standard Bluesky DMs remain active.",
                    )
                evidence.accountPdsEndpoint.isNullOrBlank() ->
                    unknownEligibility(
                        "Could not reach your account server. Check your connection and retry. Standard Bluesky DMs remain active.",
                    )
                evidence.pdsSupportsSpaces == null ->
                    unknownEligibility(
                        "Could not check encrypted chat support on your account server. Check your connection and retry. Standard Bluesky DMs remain active.",
                    )
                else ->
                    evaluateAccountSpacesEligibility(
                        accountDid = normalizedDid,
                        pdsEndpoint = evidence.accountPdsEndpoint,
                        pdsSupportsSpaces = evidence.pdsSupportsSpaces,
                        grantedOauthScopes = scopes,
                    )
            }
        _spacesStatusFlow.value = eligibility

        if (!isMlsChatEnabled() || !eligibility.eligible) {
            return true
        }

        openClientIfEligible(normalizedDid)
        return true
    }

    private fun unknownEligibility(message: String): SpacesEligibilityStatus =
        SpacesEligibilityStatus(
            eligible = false,
            blueskyDmsAvailable = true,
            reason = SpacesUnavailableReason.PdsDoesNotSupportSpaces,
            userMessage = message,
        )

    private fun openClientIfEligible(
        did: String,
        refreshState: Boolean = true,
    ): CatbirdMlsClient? {
        if (!isMlsChatEnabled() || !_spacesStatusFlow.value.eligible) return null

        val canonicalDid = stripDidFragment(did)
        val opened =
            synchronized(clientLock) {
                activeClient?.let { return it }
                if (!canOpenClientLocked(canonicalDid)) return null
                keyStore.storeAccountDid(canonicalDid)
                val storageDir = File(filesDir, "catbird-mls").apply { mkdirs() }
                val transport = transportFactory(canonicalDid, activeHomeDsEndpoint, this)
                val config =
                    CatbirdMlsClientConfig(
                        storageRoot = storageDir.absolutePath,
                        accountDid = canonicalDid,
                        deviceId = getOrCreateDeviceId(canonicalDid),
                        homeDsDid = stripDidFragment(activeHomeDsDid),
                        homeDsEndpoint = activeHomeDsEndpoint,
                        pdsEndpoint = activePdsEndpoint,
                    )
                runCatching {
                    val client =
                        openClientOverride?.invoke(config, keyStore, transport, changeObserver)
                            ?: CatbirdMlsClient.openForSession(
                                config = config,
                                approvingMemberDid = null,
                                keystore = keyStore,
                                transport = transport,
                                observer = changeObserver,
                            )
                    activeTransport = transport
                    activeClient = client
                    activeClientDid = canonicalDid
                    setOutboxDrainSuspended(false)
                    client
                }.onFailure { err ->
                    Timber.w(err, "CatbirdMlsClient.open unavailable or failed for %s", did)
                }.getOrNull()
            }
        if (opened != null) {
            onClientOpened(canonicalDid, opened, refreshState)
        }
        return opened
    }

    private fun canOpenClientLocked(canonicalDid: String): Boolean {
        val isGroupSession = activeApprovingMemberDid != null && canonicalDidEquals(canonicalDid, activeDid)
        if (isGroupSession) {
            Timber.w(
                "Refused to open CatbirdMlsClient under group DID %s; MLS must route to %s",
                canonicalDid,
                activeApprovingMemberDid,
            )
        }
        val isWiped =
            normalizeAccountDid(canonicalDid) in tombstonedAccounts ||
                accountDidHashHex(canonicalDid) in incompletePurges
        if (!isGroupSession && isWiped) {
            Timber.w("Not opening an MLS client for a wiped account")
        }
        return !isGroupSession && !isWiped
    }

    private fun onClientOpened(
        canonicalDid: String,
        opened: CatbirdMlsClient,
        refreshState: Boolean,
    ) {
        loadPersistedSecurityNotices(canonicalDid)
        applyDefaultWitnessEndpoint(opened)
        if (refreshState) {
            refreshStateFromSdk(conversationId = null)
        }
        refreshLabyrinthStatus()
        scheduleBackgroundOutboxDrain()
        runCatching { onBlockReconcileNeeded?.invoke() }
            .onFailure { Timber.w(it, "Startup block reconcile trigger failed") }
    }

    private fun applyDefaultWitnessEndpoint(client: CatbirdMlsClient) {
        val endpoint = defaultWitnessEndpointProvider()?.trim()?.takeIf { it.isNotEmpty() }
        runCatching { client.setWitnessEndpoint(endpoint) }
            .onFailure { Timber.w(it, "Failed to configure witness endpoint") }
        _witnessStatusFlow.value =
            if (endpoint != null) {
                WitnessVerificationStatus.CONFIGURED
            } else {
                WitnessVerificationStatus.NOT_CONFIGURED
            }
    }

    fun clientOrNull(): CatbirdMlsClient? = synchronized(clientLock) { activeClient }

    /** Bind a Circle verification to the actual open database as well as the selected account. */
    internal fun activeCircleClient(accountDid: String): CatbirdMlsClient? =
        synchronized(clientLock) {
            activeClient?.takeIf { canonicalDidEquals(activeClientDid, accountDid) && canonicalDidEquals(activeDid, accountDid) }
        }

    internal class BackgroundWorkLease internal constructor(
        private val manager: MlsSdkManager,
    ) : AutoCloseable {
        private val released = AtomicBoolean(false)

        override fun close() {
            if (released.compareAndSet(false, true)) {
                manager.releaseBackgroundWorkLease()
            }
        }
    }

    /**
     * Records whether the application process UI is currently foregrounded.
     * Guarded by [lifecycleGateLock] so background WorkManager completions can
     * never race with foreground startup and close an active SQLCipher database.
     */
    fun onAppForegroundChanged(foreground: Boolean) {
        synchronized(lifecycleGateLock) {
            isAppForegrounded = foreground
        }
    }

    internal fun isAppForegroundedForTesting(): Boolean = synchronized(lifecycleGateLock) { isAppForegrounded }

    internal fun activeBackgroundLeaseCountForTesting(): Int {
        return synchronized(lifecycleGateLock) { activeBackgroundLeases }
    }

    internal fun acquireBackgroundWorkLease(refreshStateOnResume: Boolean = false): BackgroundWorkLease? =
        synchronized(lifecycleGateLock) {
            if (!isMlsChatEnabled()) {
                null
            } else {
                activeBackgroundLeases += 1
                try {
                    resumeFromBackgroundLocked(refreshState = refreshStateOnResume, fromBackgroundWorker = true)
                    BackgroundWorkLease(this)
                } catch (err: Throwable) {
                    activeBackgroundLeases = (activeBackgroundLeases - 1).coerceAtLeast(0)
                    if (!isAppForegrounded && activeBackgroundLeases == 0) {
                        prepareForBackgroundLocked()
                    }
                    throw err
                }
            }
        }

    private fun releaseBackgroundWorkLease() {
        synchronized(lifecycleGateLock) {
            activeBackgroundLeases = (activeBackgroundLeases - 1).coerceAtLeast(0)
            if (!isAppForegrounded && activeBackgroundLeases == 0) {
                prepareForBackgroundLocked()
            } else {
                Timber.d(
                    "Retaining open MLS SQLCipher handle after background work (foreground=%s, activeLeases=%d)",
                    isAppForegrounded,
                    activeBackgroundLeases,
                )
            }
        }
    }

    /**
     * Executes background WorkManager MLS work under a reference-counted lease so
     * finishing workers never close the Rust SQLCipher database while the app is
     * foregrounded or while a sibling background worker is still running.
     */
    suspend fun <T> runBackgroundWork(
        refreshStateOnResume: Boolean = false,
        block: suspend () -> T,
    ): T? {
        val lease = acquireBackgroundWorkLease(refreshStateOnResume = refreshStateOnResume) ?: return null
        return try {
            block()
        } finally {
            lease.close()
        }
    }

    fun prepareForBackground() {
        synchronized(lifecycleGateLock) {
            if (isAppForegrounded) {
                Timber.d("Skipping prepareForBackground because app is foregrounded")
                return
            }
            if (activeBackgroundLeases > 0) {
                setOutboxDrainSuspended(true)
                Timber.d(
                    "Deferring prepareForBackground while %d background worker lease(s) are active",
                    activeBackgroundLeases,
                )
                return
            }
            prepareForBackgroundLocked()
        }
    }

    private fun prepareForBackgroundLocked() {
        setOutboxDrainSuspended(true)
        val client = synchronized(clientLock) { activeClient } ?: return
        runCatching { client.prepareForBackground() }
            .onFailure { Timber.w(it, "prepareForBackground failed") }
    }

    fun resumeFromBackground(refreshState: Boolean = true) {
        synchronized(lifecycleGateLock) {
            resumeFromBackgroundLocked(refreshState = refreshState, fromBackgroundWorker = false)
        }
    }

    private fun resumeFromBackgroundLocked(
        refreshState: Boolean,
        fromBackgroundWorker: Boolean,
    ) {
        if (!isMlsChatEnabled()) return
        val client = synchronized(clientLock) { activeClient }
        if (client != null) {
            val skipRedundantResume = fromBackgroundWorker && !refreshState && isAppForegrounded
            if (skipRedundantResume && !client.isHandleClosed()) {
                setOutboxDrainSuspended(false)
                return
            }
            runCatching { client.resumeFromBackground() }
                .onSuccess {
                    setOutboxDrainSuspended(false)
                    if (refreshState) {
                        refreshStateFromSdk(conversationId = null)
                    }
                    scheduleBackgroundOutboxDrain()
                }.onFailure { Timber.w(it, "resumeFromBackground failed") }
        } else {
            val did = activeDid ?: sessionDidProvider()
            if (!did.isNullOrBlank()) {
                if (openClientIfEligible(did, refreshState = refreshState) != null) {
                    scheduleBackgroundOutboxDrain()
                }
            }
        }
    }

    /**
     * Marks [did] as being signed out, removed or purged. Until [endAccountTeardown], a
     * [closeActiveClient] for this account's client is deferred instead of carried out.
     *
     * A teardown retires the account's device over the network through its open client, and
     * only then wipes it. The first thing it does, though, is publish "signed out", and the
     * app reacts to that by closing the client, on another thread. Without this hold that close
     * usually wins, and the device is never retired. Call this before publishing.
     *
     * Idempotent, and safe to call while holding other locks: it takes none.
     */
    fun beginAccountTeardown(did: String) {
        normalizeAccountDid(did).takeIf { it.isNotEmpty() }?.let { accountsInTeardown += it }
    }

    /**
     * Ends the hold [beginAccountTeardown] placed on [did] and carries out a close that was
     * deferred meanwhile. A teardown calls this in a `finally`. Without a matching begin it
     * does nothing.
     */
    fun endAccountTeardown(did: String) {
        val accountKey = normalizeAccountDid(did)
        if (accountKey.isEmpty()) return
        accountsInTeardown -= accountKey
        synchronized(clientLock) {
            if (closeDeferredForTeardown && !activeClientHeldForTeardownLocked()) {
                closeActiveClientLocked()
            }
        }
    }

    private fun activeClientHeldForTeardownLocked(): Boolean {
        if (activeClient == null) return false
        val owner = activeClientDid?.let(::normalizeAccountDid)?.takeIf { it.isNotEmpty() } ?: return false
        return owner in accountsInTeardown
    }

    /**
     * Closes the open client, unless its account is in teardown ([beginAccountTeardown]): then
     * the client is only quiesced, and it is closed when the teardown wipes the account or ends.
     */
    fun closeActiveClient() {
        synchronized(clientLock) {
            if (activeClientHeldForTeardownLocked()) {
                closeDeferredForTeardown = true
                setOutboxDrainSuspended(true)
                runCatching { activeTransport?.disconnectRealtimeStream() }
                return
            }
            closeActiveClientLocked()
        }
    }

    private fun closeActiveClientLocked() {
        closeDeferredForTeardown = false
        setOutboxDrainSuspended(true)
        runCatching { activeTransport?.disconnectRealtimeStream() }
        runCatching { activeClient?.prepareForBackground() }
        runCatching { activeClient?.close() }
        activeClient = null
        activeClientDid = null
        enrolledClient = null
        activeTransport = null
        _labyrinthStatusFlow.value = signedOutBackupStatus()
        _pendingRecoveryNoticeFlow.value = null
        _ownDeviceInventoryFlow.value = emptyList()
        _ownDeviceSecurityAlertsFlow.value = emptyList()
        _conversationSecurityNoticesFlow.value = emptyMap()
        _peerRepinAlertsFlow.value = emptySet()
        synchronized(securityNoticesLock) {
            pendingPeerKeyChangeDids.clear()
        }
        _witnessAnomalyFlow.value = null
        _witnessStatusFlow.value = WitnessVerificationStatus.NOT_CONFIGURED
        _conversationsFlow.value = emptyList()
        _requestsFlow.value = emptyList()
        _workspacesFlow.value = emptyList()
        _joinedGroupsWithoutChannelsFlow.value = emptyList()
        _workspaceChannelIdsFlow.value = emptySet()
        _od1cEnforcementEnabledFlow.value = false
        _channelAuthOutageByConversationFlow.value = emptyMap()
        _localBlockedDidsFlow.value = emptySet()
        messageReads.clear()
        latestControlSeqByConvo.clear()
        _messagesByConvoFlow.value = emptyMap()
        reactionsIndexByConvo.clear()
        _reactionsByConvoFlow.value = emptyMap()
        conversationChanges.update { it + 1 }
    }

    /**
     * Non-destructive sign-out closure matching iOS `closeMLSForSignOut()`: fences [did],
     * closes the SQLCipher handle and clears in-memory state WITHOUT calling
     * [retireCurrentDeviceBounded] or wiping local `<did_hash>.db` / Keystore keys.
     *
     * Re-signing into [did] on this device resumes the existing enrolled device identity
     * and local conversation/key state without minting a duplicate MLS leaf.
     */
    fun closeForSignOut(did: String) {
        val canonicalDid = stripDidFragment(did)
        if (canonicalDid.isBlank()) return
        synchronized(clientLock) {
            invalidateAccountLocked(normalizeAccountDid(canonicalDid))
            if (canonicalDidEquals(activeClientDid, canonicalDid) ||
                (activeClientDid == null && canonicalDidEquals(activeDid, canonicalDid))
            ) {
                closeActiveClientLocked()
            }
            if (canonicalDidEquals(activeDid, canonicalDid)) {
                activeDid = null
                activeApprovingMemberDid = null
                _sessionRoutingFlow.value = null
                activeGrantedScopes = emptyList()
                _pendingRecoveryNoticeFlow.value = null
            }
        }
    }

    /**
     * Wipes [did]'s local MLS state: fences the account (see [invalidateAccount]), closes its
     * client, destroys its wrapped keys, then deletes its database files. The whole wipe runs
     * under [clientLock], so no hand-off or client open can interleave with it, and every step
     * runs even when an earlier one fails.
     *
     * @throws AccountPurgeIncompleteException when keys or files are still present afterwards.
     *   The account stays tombstoned and the wipe is retried before it is next opened.
     */
    fun purgeAccountState(did: String) {
        val canonicalDid = stripDidFragment(did)
        if (canonicalDid.isBlank()) return
        val leftovers =
            synchronized(clientLock) {
                val accountKey = normalizeAccountDid(canonicalDid)
                invalidateAccountLocked(accountKey)
                if (canonicalDidEquals(activeClientDid, canonicalDid) ||
                    (activeClientDid == null && canonicalDidEquals(activeDid, canonicalDid))
                ) {
                    closeActiveClientLocked()
                }
                if (canonicalDidEquals(activeDid, canonicalDid)) {
                    activeDid = null
                    _pendingRecoveryNoticeFlow.value = null
                }
                val hash = accountDidHashHex(canonicalDid)
                val failed = mutableListOf<String>()
                // Keys first: once they are gone, a database file that survives is unreadable.
                runCatching { keyStore.deleteAccountKeys(hash) }
                    .onFailure { failed += "wrapped keys for account hash $hash (${it.message})" }
                failed += deleteAccountStorageLocked(hash)
                if (failed.isEmpty()) {
                    incompletePurges -= hash
                    incompleteWipeMarkers.remove(hash)
                } else {
                    incompletePurges += hash
                    incompleteWipeMarkers.add(hash)
                }
                failed
            }
        if (leftovers.isNotEmpty()) {
            Timber.e("Local MLS wipe incomplete: %s", leftovers.joinToString(", "))
            throw AccountPurgeIncompleteException(leftovers)
        }
    }

    /** Deletes the account's database files and returns the paths that are still on disk. */
    private fun deleteAccountStorageLocked(accountDidHash: String): List<String> {
        val storageDir = File(filesDir, "catbird-mls")
        return ACCOUNT_DATABASE_SUFFIXES
            .map { suffix -> File(storageDir, "$accountDidHash$suffix") }
            .filter { file -> file.exists() && !file.delete() && file.exists() }
            .map { it.absolutePath }
    }

    /**
     * Bounded sign-out hook: attempts to retire this device's MLS leaf / DS registration
     * within [timeoutMs] while auth tokens are still valid, without blocking sign-out
     * indefinitely on offline or unreachable networks.
     */
    fun retireCurrentDeviceBounded(
        did: String? = null,
        timeoutMs: Long = DEFAULT_RETIRE_DEVICE_TIMEOUT_MS,
    ): Boolean {
        val targetDid = stripDidFragment(did ?: currentDidOrNull().orEmpty())
        if (targetDid.isBlank()) return false
        val hook = retireDeviceHook
        val client =
            synchronized(clientLock) {
                val open = activeClient
                if (open != null && !canonicalDidEquals(activeClientDid, targetDid)) {
                    // The open client belongs to another account (or to none we know of). Retiring
                    // through it would retire that account's device in this account's name.
                    Timber.w("Not retiring an MLS device: the open client was not opened for this account")
                    return false
                }
                open
            }
        if (hook == null && client == null) return false

        val future =
            lifecycleActionExecutor.submit(
                Callable {
                    if (hook != null) {
                        hook.invoke(client, targetDid)
                        true
                    } else if (client != null) {
                        client.retireCurrentDevice()
                        true
                    } else {
                        false
                    }
                },
            )
        return try {
            future.get(timeoutMs.coerceAtLeast(100L), TimeUnit.MILLISECONDS)
        } catch (err: Throwable) {
            future.cancel(true)
            Timber.w(err, "Bounded retireCurrentDevice did not complete before sign-out purge")
            false
        }
    }

    /**
     * Convenience sign-out sequence: runs bounded [retireCurrentDeviceBounded] followed
     * unconditionally by [purgeAccountState] (which wipes `$hash:device_id` so re-sign-in
     * mints a fresh UUIDv4 `deviceId`).
     *
     * @throws AccountPurgeIncompleteException when the local wipe left keys or files behind.
     */
    fun retireAndPurgeAccountState(
        did: String,
        timeoutMs: Long = DEFAULT_RETIRE_DEVICE_TIMEOUT_MS,
    ): Boolean {
        val retired = retireCurrentDeviceBounded(did = did, timeoutMs = timeoutMs)
        purgeAccountState(did)
        return retired
    }

    /**
     * Erases encrypted chat data and local state for [did] without closing the provider account.
     *
     * Whenever MLS chat is enabled OR a local per-account `<did_hash>.db` artifact exists
     * (including users who previously enrolled and later toggled MLS off), this opens or
     * reuses [CatbirdMlsClient] directly without gating on hydrated Spaces UI eligibility
     * and propagates any open or remote-wipe failure (fail-closed) BEFORE touching local
     * signing keys or SQLite state.
     */
    fun deleteAccountDataForAccount(did: String? = null) {
        val targetDid = normalizeAccountDid(did ?: currentDidOrNull().orEmpty())
        if (targetDid.isBlank()) {
            if (isMlsChatEnabled()) {
                throw IllegalStateException("Cannot delete encrypted MLS account data without an active account DID")
            }
            return
        }

        val hash = accountDidHashHex(targetDid)
        val dbFile = File(File(filesDir, "catbird-mls"), "$hash.db")
        val existingClient =
            synchronized(clientLock) {
                if (canonicalDidEquals(activeClientDid, targetDid)) activeClient else null
            }
        val requiresRemoteWipe = isMlsChatEnabled() || dbFile.exists() || existingClient != null

        if (!requiresRemoteWipe) {
            deleteAccountDataHook?.invoke(null, targetDid)
            purgeAccountState(targetDid)
            return
        }

        val client = existingClient ?: openClientForAccountDeletionOrThrow(targetDid)
        val hook = deleteAccountDataHook
        if (hook != null) {
            hook.invoke(client, targetDid)
        } else {
            client.deleteAccountData()
        }
        purgeAccountState(targetDid)
    }

    /** Preserve the SDK journal and device authority until the provider confirms account deletion. */
    internal fun confirmHostedAccountErasure(
        did: String,
        evidence: MlsSessionEvidence,
    ) {
        val owner = normalizeAccountDid(did)
        val pds = evidence.accountPdsEndpoint?.trim()?.trimEnd('/')
        val gateway = evidence.authenticatedApiEndpoint.trim().trimEnd('/')
        check(!pds.isNullOrBlank() && gateway.isNotBlank()) {
            "Could not verify this account’s data server. Retry before deleting the account."
        }
        val client =
            synchronized(clientLock) {
                check(canonicalDidEquals(activeDid, owner)) { "The signed-in chat account changed." }
                if (activePdsEndpoint != gateway || activeAccountPdsEndpoint != pds) {
                    closeActiveClientLocked()
                }
                activePdsEndpoint = gateway
                activeAccountPdsEndpoint = pds
                openClientForAccountDeletionOrThrow(owner)
            }
        client.deleteAccountDataForHostedAccount()
    }

    private fun openClientForAccountDeletionOrThrow(did: String): CatbirdMlsClient {
        synchronized(clientLock) {
            activeClient?.let { open ->
                if (canonicalDidEquals(activeClientDid, did)) return open
                // Opened for another account: never erase this account's data through it, and
                // do not leave it open underneath the client opened below.
                closeActiveClientLocked()
            }
            val canonicalDid = normalizeAccountDid(did)
            require(canonicalDid.isNotBlank()) { "Account DID is required to open MLS client for deletion" }
            check(canonicalDid !in tombstonedAccounts && accountDidHashHex(canonicalDid) !in incompletePurges) {
                "This account's encrypted chat data was already removed from this device. Sign in again to manage it."
            }
            keyStore.storeAccountDid(canonicalDid)
            val storageDir = File(filesDir, "catbird-mls").apply { mkdirs() }
            val deviceId = getOrCreateDeviceId(canonicalDid)
            val transport = transportFactory(canonicalDid, activeHomeDsEndpoint, this)
            val config =
                CatbirdMlsClientConfig(
                    storageRoot = storageDir.absolutePath,
                    accountDid = canonicalDid,
                    deviceId = deviceId,
                    homeDsDid = normalizeAccountDid(activeHomeDsDid),
                    homeDsEndpoint = activeHomeDsEndpoint,
                    pdsEndpoint = activePdsEndpoint,
                )
            val opener =
                openClientForDeleteOverride ?: { cfg, ks, tr, obs ->
                    CatbirdMlsClient.open(
                        config = cfg,
                        keystore = ks,
                        transport = tr,
                        observer = obs,
                    )
                }
            val client = opener(config, keyStore, transport, changeObserver)
            activeDid = canonicalDid
            activeTransport = transport
            activeClient = client
            activeClientDid = canonicalDid
            return client
        }
    }

    fun observeConversationsForOwner(ownerDid: String): Flow<List<ConversationEntity>> =
        conversationsFlow.map { rows ->
            rows.filter { canonicalDidEquals(it.currentUserDID, ownerDid) }
        }

    fun observeConversation(conversationId: String): Flow<ConversationEntity?> =
        conversationsFlow.map { rows -> rows.firstOrNull { it.conversationID == conversationId } }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun cachePushReadToken(
        did: String,
        token: String,
        expiresAtMs: Long,
    ) = synchronized(clientLock) {
        if (isMlsChatEnabled() &&
            canonicalDidEquals(activeClientDid, did) &&
            normalizeAccountDid(did) !in tombstonedAccounts
        ) {
            keyStore.storeCachedChatDpopToken(accountDidHashHex(did), token, expiresAtMs)
        }
    }

    internal fun onVerifiedPushCommitted(recipientHash: String) =
        synchronized(clientLock) {
            if (activeClientDid?.let(::accountDidHashHex) == recipientHash) {
                conversationChanges.update { it + 1 }
            }
        }

    /**
     * Triggers a non-blocking foreground `getEntries` sync when a content-free push wake
     * (`> 100` leaves or omitted ciphertext) arrives while the main app client is active.
     */
    internal fun onContentFreePushWake(
        recipientHash: String,
        conversationId: String,
    ) {
        val matchesActive =
            synchronized(clientLock) {
                activeClient != null &&
                    activeClientDid?.let(::accountDidHashHex)?.equals(recipientHash, ignoreCase = true) == true
            }
        if (!matchesActive) return
        lifecycleActionExecutor.execute {
            runCatching {
                sync(refreshState = true)
            }.onFailure { err ->
                Timber.d(err, "Content-free push wake catch-up sync deferred for %s", conversationId)
            }
        }
    }

    fun observeMessages(conversationId: String): Flow<List<MessageEntity>> {
        val owner = currentDidOrNull()
        return conversationChanges
            .flatMapLatest {
                if (owner == null || !canonicalDidEquals(owner, currentDidOrNull())) {
                    flowOf(emptyList())
                } else {
                    getMessagesSnapshot(conversationId)
                    _messagesByConvoFlow.map { rooms ->
                        rooms[conversationId].orEmpty().filter { canonicalDidEquals(it.currentUserDID, owner) }
                    }
                }
            }.flowOn(Dispatchers.IO)
    }

    fun observeMembers(conversationId: String): Flow<List<MemberEntity>> = _membersByConvoFlow.map { map -> map[conversationId].orEmpty() }

    fun observeReactions(conversationId: String): Flow<List<ReactionEntity>> =
        _reactionsByConvoFlow.map { map -> map[conversationId].orEmpty() }

    fun observeMembershipEvents(conversationId: String): Flow<List<MembershipEventEntity>> =
        _membershipEventsByConvoFlow.map { map -> map[conversationId].orEmpty() }

    fun getConversationSnapshot(conversationId: String): ConversationEntity? =
        _conversationsFlow.value.firstOrNull { it.conversationID == conversationId }

    fun getMessagesSnapshot(
        conversationId: String,
        limit: Int = 100,
    ): List<MessageEntity> {
        val read = Any()
        val (client, did) =
            synchronized(clientLock) {
                val current = activeClient ?: return emptyList()
                val owner = activeDid ?: return emptyList()
                messageReads[conversationId] = read
                current to stripDidFragment(owner)
            }
        val rows =
            runCatching {
                client.listMessages(conversationId, beforeSeq = null, limit = limit.coerceIn(1, 500).toUInt())
            }.getOrNull()
        val partitioned = partitionSnapshotRows(rows, did)
        val displayEntities = applyEditOperations(partitioned.displayEntities, partitioned.editRows)
        val parsedReactions = parseReactionOperations(conversationId, partitioned.reactionRows)
        return synchronized(clientLock) {
            if (activeClient !== client || !canonicalDidEquals(activeDid, did)) {
                return@synchronized emptyList()
            }
            if (messageReads[conversationId] === read) {
                messageReads.remove(conversationId)
                if (rows != null) {
                    applyParsedReactionsLocked(conversationId, parsedReactions)
                    partitioned.latestControlSeq?.let { latestControlSeqByConvo[conversationId] = it }
                    _messagesByConvoFlow.update { it + (conversationId to displayEntities) }
                }
            }
            _messagesByConvoFlow.value[conversationId].orEmpty()
        }
    }

    private data class PartitionedSnapshotRows(
        val reactionRows: List<MessageRow>,
        val editRows: List<MessageRow>,
        val displayEntities: List<MessageEntity>,
        val latestControlSeq: Long?,
    )

    private fun partitionSnapshotRows(
        rows: List<MessageRow>?,
        currentUserDid: String,
    ): PartitionedSnapshotRows {
        val reactionRows = mutableListOf<MessageRow>()
        val editRows = mutableListOf<MessageRow>()
        val displayEntities = mutableListOf<MessageEntity>()
        var latestControlSeq: Long? = null
        rows?.forEach { row ->
            val entity = MessageEntity.fromSdkRow(row, currentUserDid)
            when {
                entity.contentType == "reaction" -> {
                    reactionRows += row
                    latestControlSeq = maxOf(latestControlSeq ?: row.seq, row.seq)
                }
                entity.contentType == "edit" -> {
                    editRows += row
                    latestControlSeq = maxOf(latestControlSeq ?: row.seq, row.seq)
                }
                !isDisplayableMlsMessageType(entity.contentType) -> {
                    latestControlSeq = maxOf(latestControlSeq ?: row.seq, row.seq)
                }
                else -> displayEntities += entity
            }
        }
        return PartitionedSnapshotRows(
            reactionRows = reactionRows,
            editRows = editRows,
            displayEntities = displayEntities,
            latestControlSeq = latestControlSeq,
        )
    }

    internal data class ReactionKey(
        val messageId: String,
        val emoji: String,
        val canonicalSenderDid: String,
    )

    internal fun parseReactionOperations(
        conversationId: String,
        rows: List<MessageRow>,
    ): LinkedHashMap<ReactionKey, ReactionEntity?> {
        if (rows.isEmpty()) return LinkedHashMap(0)
        val ordered = rows.sortedWith(compareBy<MessageRow> { it.seq }.thenBy { it.createdAtMs })
        val operations = LinkedHashMap<ReactionKey, ReactionEntity?>(ordered.size)
        for (row in ordered) {
            val (key, entity) = parseReactionRow(conversationId, row) ?: continue
            operations.remove(key)
            operations[key] = entity
        }
        return operations
    }

    private fun parseReactionRow(
        conversationId: String,
        row: MessageRow,
    ): Pair<ReactionKey, ReactionEntity?>? {
        val canonicalSender = stripDidFragment(row.senderDid).takeIf { it.isNotBlank() }
        val reaction = parseMlsControlPayload(row.plaintextJson) as? ParsedMlsControlMessage.Reaction
        if (canonicalSender == null || reaction == null) return null

        val key = ReactionKey(reaction.messageId, reaction.emoji, canonicalSender)
        val entity =
            if (reaction.action == "remove") {
                null
            } else {
                ReactionEntity(
                    id = row.seq.takeIf { it > 0L } ?: row.createdAtMs,
                    messageId = reaction.messageId,
                    conversationId = conversationId,
                    senderDid = canonicalSender,
                    emoji = reaction.emoji,
                    action = "add",
                    createdAt = Date(row.createdAtMs),
                )
            }
        return key to entity
    }

    internal fun applyEditOperations(
        entities: List<MessageEntity>,
        editRows: List<MessageRow>,
    ): List<MessageEntity> {
        val latestEditsByTargetAndSender = collectLatestEdits(editRows)
        if (entities.isEmpty() || latestEditsByTargetAndSender.isEmpty()) return entities

        return entities.map { entity ->
            val canonicalSender = stripDidFragment(entity.senderDID)
            val newText = latestEditsByTargetAndSender[entity.messageID to canonicalSender]
            if (newText != null && canApplySameSenderEdit(entity, canonicalSender)) {
                entity.copy(plaintext = applyMlsTextEditToPayloadJson(entity.plaintext, newText))
            } else {
                entity
            }
        }
    }

    private fun collectLatestEdits(editRows: List<MessageRow>): Map<Pair<String, String>, String> {
        if (editRows.isEmpty()) return emptyMap()
        val latestEdits = LinkedHashMap<Pair<String, String>, String>()
        val orderedEdits = editRows.sortedWith(compareBy<MessageRow> { it.seq }.thenBy { it.createdAtMs })
        for (row in orderedEdits) {
            val sender = stripDidFragment(row.senderDid).takeIf { it.isNotBlank() }
            val edit = parseMlsControlPayload(row.plaintextJson) as? ParsedMlsControlMessage.Edit
            if (sender != null && edit != null) {
                latestEdits[edit.targetMessageId to sender] = edit.newText
            }
        }
        return latestEdits
    }

    private fun canApplySameSenderEdit(
        entity: MessageEntity,
        editSenderDid: String,
    ): Boolean {
        val isLivePlaintextRow = entity.hasPlaintext && entity.isTombstone == 0 && entity.deletedAt == null
        return isLivePlaintextRow && entity.statusLine == null && canonicalDidEquals(entity.senderDID, editSenderDid)
    }

    internal fun applyParsedReactionsLocked(
        conversationId: String,
        operations: Map<ReactionKey, ReactionEntity?>,
    ) {
        if (operations.isEmpty()) return
        val index = reactionsIndexByConvo.getOrPut(conversationId) { LinkedHashMap() }
        for ((key, entity) in operations) {
            index.remove(key)
            if (entity != null) {
                index[key] = entity
            }
        }
        _reactionsByConvoFlow.value = _reactionsByConvoFlow.value + (conversationId to index.values.toList())
    }

    @WorkerThread
    fun getMembersSnapshot(conversationId: String): List<MemberEntity> {
        val did = stripDidFragment(activeDid ?: sessionDidProvider() ?: "")
        val client = clientOrNull()
        if (client != null) {
            val treeDids = runCatching { client.listMembers(conversationId) }.getOrNull()
            if (!treeDids.isNullOrEmpty()) {
                val existingByDid =
                    _membersByConvoFlow.value[conversationId]
                        .orEmpty()
                        .associateBy { stripDidFragment(it.did).lowercase() }
                val canonicalMembers =
                    treeDids
                        .map(::stripDidFragment)
                        .filter { it.isNotBlank() }
                        .distinctBy { it.lowercase() }
                val now = Date()
                val merged =
                    canonicalMembers.mapIndexed { idx, memberDid ->
                        val prev = existingByDid[memberDid.lowercase()]
                        prev?.copy(did = memberDid, leafIndex = idx, isActive = true, removedAt = null)
                            ?: MemberEntity(
                                memberID = "$conversationId:$memberDid",
                                conversationID = conversationId,
                                currentUserDID = did,
                                did = memberDid,
                                leafIndex = idx,
                                addedAt = now,
                                updatedAt = now,
                                role = MemberEntity.ROLE_MEMBER,
                            )
                    }
                _membersByConvoFlow.value = _membersByConvoFlow.value + (conversationId to merged)
                materializePendingPeerKeyChangeNotices(conversationId, merged)
                return merged
            }
        }
        return _membersByConvoFlow.value[conversationId].orEmpty()
    }

    suspend fun getMembersSnapshotAsync(conversationId: String): List<MemberEntity> =
        withContext(ioDispatcher) { getMembersSnapshot(conversationId) }

    fun sync(refreshState: Boolean = true): UInt {
        val client = clientOrNull() ?: return 0u
        val synced = client.sync()
        refreshPushReadToken()
        val fulfilledLeaves = runCatching { client.fulfillPendingGroupLeaves() }.getOrDefault(0u)
        if (refreshState) {
            refreshStateFromSdk(conversationId = null)
        }
        if (synced > 0u || fulfilledLeaves > 0u) {
            scheduleBackgroundOutboxDrain()
        }
        runCatching { onBlockReconcileNeeded?.invoke() }
            .onFailure { Timber.w(it, "Post-sync block reconcile trigger failed") }
        return synced
    }

    internal fun refreshConversations() {
        val client = clientOrNull() ?: return
        val did = activeDid ?: sessionDidProvider() ?: return
        runCatching {
            val existingById = _conversationsFlow.value.associateBy { it.conversationID }
            val convos =
                client.listConversations(beforeUpdatedMs = null, limit = 200u).map { row ->
                    val base = ConversationEntity.fromSdkRow(row, currentUserDid = did, metadata = null)
                    val prior = existingById[row.conversationId]
                    if (prior != null) {
                        base.copy(
                            description = prior.description,
                            avatarURL = prior.avatarURL,
                            mutedUntil = prior.mutedUntil,
                            isQuarantined = prior.isQuarantined,
                            quarantineReasonTag = prior.quarantineReasonTag,
                            quarantineSinceMs = prior.quarantineSinceMs,
                            quarantineSuspectedDids = prior.quarantineSuspectedDids,
                        )
                    } else {
                        base
                    }
                }
            _conversationsFlow.value = convos
        }.onFailure { err ->
            Timber.w(err, "refreshConversations failed")
        }
    }

    internal fun refreshRequests() {
        val client = clientOrNull() ?: return
        runCatching {
            _requestsFlow.value = client.listRequests(consentFilter = "incomingPending")
        }.onFailure { err ->
            Timber.w(err, "refreshRequests failed")
        }
    }

    /**
     * Loads group metadata (`title`, `description`) on demand for a single conversation
     * via one native FFI call and merges it into `_conversationsFlow`.
     */
    fun refreshGroupMetadata(conversationId: String) {
        if (conversationId.isBlank()) return
        val client = clientOrNull() ?: return
        runCatching {
            val meta = client.getGroupMetadata(conversationId) ?: return
            _conversationsFlow.update { current ->
                current.map { convo ->
                    if (convo.conversationID == conversationId) {
                        convo.copy(
                            title = meta.title ?: convo.title,
                            description = meta.description,
                        )
                    } else {
                        convo
                    }
                }
            }
        }.onFailure { err ->
            Timber.w(err, "refreshGroupMetadata failed for %s", conversationId)
        }
    }

    fun refreshStateFromSdk(conversationId: String? = null) {
        refreshConversations()
        refreshRequests()
        if (conversationId != null) {
            getMessagesSnapshot(conversationId)
            getMembersSnapshot(conversationId)
        }
    }

    private data class RecoverySession(
        val client: CatbirdMlsClient,
        val did: String,
    )

    private val recoveryMutationLock = Any()

    private fun recoverySession(): RecoverySession? =
        synchronized(clientLock) {
            val client = activeClient ?: return@synchronized null
            val did = activeDid ?: return@synchronized null
            RecoverySession(client, stripDidFragment(did))
        }

    private fun isCurrent(session: RecoverySession): Boolean = activeClient === session.client && canonicalDidEquals(activeDid, session.did)

    fun refreshLabyrinthStatus() {
        val session = recoverySession() ?: return
        runCatching {
            val status = session.client.labyrinthStatus()
            synchronized(clientLock) {
                if (!isCurrent(session)) return
                _labyrinthStatusFlow.value = status
                // A v1 receipt or a receipt left over from an interrupted rotation cannot
                // identify the native generation. Reveal only material belonging to this rotation.
                val material =
                    if (status.recoveryNeedsAttention) {
                        keyStore
                            .loadPendingRecoveryMaterial(session.did)
                            ?.takeIf { it.generation == status.recoveryGeneration }
                    } else {
                        null
                    }
                _pendingRecoveryNoticeFlow.value =
                    if (status.recoveryNeedsAttention) {
                        PendingLabyrinthRecoveryNotice(
                            accountDid = session.did,
                            replacementRecoveryCode = material?.replacementRecoveryCode,
                            rekeyedPasskeyCount = material?.rekeyedPasskeyCount ?: 0,
                            recoveryNeedsAttention = true,
                            replacementRecoveryCodeDurablyStored = material?.replacementRecoveryCode != null,
                            generation = status.recoveryGeneration,
                        )
                    } else {
                        null
                    }
            }
        }.onFailure { err -> Timber.w(err, "labyrinthStatus failed") }
    }

    fun sendTextMessage(
        conversationId: String,
        text: String,
        replyToMessageId: String? = null,
    ): MessageEntity {
        val payload =
            MLSMessagePayload(
                version = 1,
                messageType = "text",
                text = text,
                replyTo = replyToMessageId?.let { MLSReplyRef(messageId = it) },
            )
        return sendPayloadJson(conversationId, payloadJsonSerializer.encodeToString(payload))
    }

    fun sendPayloadJson(
        conversationId: String,
        plaintextJson: String,
    ): MessageEntity {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS chat is disabled or Spaces is unavailable")
        val did = activeDid ?: sessionDidProvider() ?: ""
        val msgId = UUID.randomUUID().toString().lowercase()
        requireNoDepartedMembers(client, conversationId)
        val isChannel = isWorkspaceChannel(conversationId)
        val row =
            runCatching { client.sendMessage(conversationId, msgId, plaintextJson) }
                .onFailure {
                    if (isChannel) {
                        refreshChannelAuthOutageStateQuietly(conversationId)
                    }
                }.getOrThrow()
        if (isChannel) {
            refreshChannelAuthOutageStateQuietly(conversationId)
        }
        val entity = MessageEntity.fromSdkRow(row, did)
        getMessagesSnapshot(conversationId)
        refreshConversations()
        scheduleBackgroundOutboxDrain()
        return entity
    }

    fun sendReaction(
        conversationId: String,
        messageId: String,
        emoji: String,
        remove: Boolean = false,
    ) {
        clientOrNull()?.let { requireNoDepartedMembers(it, conversationId) }
        val did = stripDidFragment(activeDid ?: sessionDidProvider() ?: "")
        val action = if (remove) "remove" else "add"
        val reactionJson =
            buildJsonObject {
                put("version", 1)
                put("messageType", "reaction")
                put(
                    "reaction",
                    buildJsonObject {
                        put("messageId", messageId)
                        put("emoji", emoji)
                        put("action", action)
                    },
                )
                put("messageId", messageId)
                put("emoji", emoji)
                put("action", action)
                put("text", emoji)
            }.toString()
        runCatching { clientOrNull()?.sendMessage(conversationId, UUID.randomUUID().toString().lowercase(), reactionJson) }
            .onSuccess { if (it != null) scheduleBackgroundOutboxDrain() }
        val key = ReactionKey(messageId = messageId, emoji = emoji, canonicalSenderDid = did)
        val optimisticEntity =
            if (remove) {
                null
            } else {
                ReactionEntity(
                    id = System.nanoTime(),
                    messageId = messageId,
                    conversationId = conversationId,
                    senderDid = did,
                    emoji = emoji,
                    action = "add",
                    createdAt = Date(),
                )
            }
        synchronized(clientLock) {
            val index = reactionsIndexByConvo.getOrPut(conversationId) { LinkedHashMap() }
            index.remove(key)
            if (optimisticEntity != null) {
                index[key] = optimisticEntity
            }
            _reactionsByConvoFlow.value = _reactionsByConvoFlow.value + (conversationId to index.values.toList())
        }
    }

    fun createConversation(
        memberDids: List<String>,
        title: String? = null,
    ): ConversationEntity {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS chat is disabled or Spaces is unavailable")
        val did = stripDidFragment(activeDid ?: sessionDidProvider() ?: "")
        val peers =
            memberDids
                .map(::stripDidFragment)
                .filter { it.isNotBlank() && !canonicalDidEquals(it, did) }
                .distinctBy { it.lowercase() }
        val convoId = UUID.randomUUID().toString().lowercase()
        val resolvedTitle = title ?: if (peers.size == 1) null else "Group Chat"
        val row =
            client.createGroup(
                conversationId = convoId,
                sequencerDid = stripDidFragment(activeHomeDsDid),
                memberDids = peers,
                title = resolvedTitle,
                description = null,
            )
        val treeDids = runCatching { client.listMembers(row.conversationId) }.getOrNull().orEmpty()
        val effectiveMemberDids =
            (if (treeDids.isNotEmpty()) treeDids else (listOf(did) + peers))
                .map(::stripDidFragment)
                .filter { it.isNotBlank() }
                .distinctBy { it.lowercase() }
        val now = Date()
        val seededMembers =
            effectiveMemberDids.mapIndexed { idx, memberDid ->
                MemberEntity(
                    memberID = "${row.conversationId}:$memberDid",
                    conversationID = row.conversationId,
                    currentUserDID = did,
                    did = memberDid,
                    leafIndex = idx,
                    addedAt = now,
                    updatedAt = now,
                    role = MemberEntity.ROLE_MEMBER,
                )
            }
        _membersByConvoFlow.value = _membersByConvoFlow.value + (row.conversationId to seededMembers)
        refreshConversations()
        scheduleBackgroundOutboxDrain()
        return ConversationEntity.fromSdkRow(row, did)
    }

    fun addMembers(
        conversationId: String,
        dids: List<String>,
    ) {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS chat is disabled or Spaces is unavailable")
        val ownerDid = stripDidFragment(activeDid ?: sessionDidProvider() ?: "")
        val normalizedPeers =
            dids
                .map(::stripDidFragment)
                .filter { it.isNotBlank() && !canonicalDidEquals(it, ownerDid) }
                .distinctBy { it.lowercase() }
        if (normalizedPeers.isEmpty()) return
        val updatedRow = client.addGroupMembers(conversationId, normalizedPeers)
        val now = Date()
        val events = _membershipEventsByConvoFlow.value[conversationId].orEmpty().toMutableList()
        for (memberDid in normalizedPeers) {
            events.add(
                MembershipEventEntity(
                    conversationID = conversationId,
                    currentUserDID = ownerDid,
                    memberDID = memberDid,
                    eventType = MembershipEventEntity.EVENT_JOINED,
                    timestamp = now,
                    actorDID = ownerDid,
                    epoch = updatedRow.epoch,
                ),
            )
        }
        _membershipEventsByConvoFlow.value = _membershipEventsByConvoFlow.value + (conversationId to events)
        getMembersSnapshot(conversationId)
        refreshConversations()
    }

    fun removeMembers(
        conversationId: String,
        dids: List<String>,
    ) {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS chat is disabled or Spaces is unavailable")
        val canonicalTargets = dids.map(::stripDidFragment).filter { it.isNotBlank() }.distinctBy { it.lowercase() }
        for (targetDid in canonicalTargets) {
            client.removeGroupMember(MemberRole.ADMIN, conversationId, targetDid)
        }
        val ownerDid = stripDidFragment(activeDid ?: sessionDidProvider() ?: "")
        val now = Date()
        val updated =
            _membersByConvoFlow.value[conversationId].orEmpty().map { m ->
                if (canonicalTargets.any { canonicalDidEquals(m.did, it) }) {
                    m.copy(isActive = false, removedAt = now, updatedAt = now)
                } else {
                    m
                }
            }
        _membersByConvoFlow.value = _membersByConvoFlow.value + (conversationId to updated)
        val events =
            _membershipEventsByConvoFlow.value[conversationId].orEmpty() +
                canonicalTargets.map { removedDid ->
                    MembershipEventEntity(
                        conversationID = conversationId,
                        currentUserDID = ownerDid,
                        memberDID = removedDid,
                        eventType = MembershipEventEntity.EVENT_REMOVED,
                        timestamp = now,
                        actorDID = ownerDid,
                        epoch = getConversationSnapshot(conversationId)?.epoch ?: 0L,
                    )
                }
        _membershipEventsByConvoFlow.value = _membershipEventsByConvoFlow.value + (conversationId to events)
        getMembersSnapshot(conversationId)
        refreshConversations()
    }

    fun leaveConversation(conversationId: String): LeaveConversationOutcome? {
        val selfDid =
            (activeDid ?: sessionDidProvider())?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw IllegalStateException("Active account DID required before leaving conversation $conversationId")
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before leaving conversation $conversationId")

        val pendingReq =
            runCatching {
                client.listRequests(consentFilter = null).firstOrNull { req ->
                    (req.conversationId == conversationId || req.requestId == conversationId) &&
                        (
                            req.consent == "incomingPending" ||
                                req.consent == "outgoingPending" ||
                                req.consent == "incoming_pending" ||
                                req.consent == "outgoing_pending"
                        )
                }
            }.getOrNull() ?: _requestsFlow.value.firstOrNull {
                it.conversationId == conversationId || it.requestId == conversationId
            }

        val outcome: LeaveConversationOutcome? =
            if (pendingReq != null) {
                client.declineDirectRequest(pendingReq.requestId)
                null
            } else {
                client.leaveConversation(conversationId)
            }

        if (outcome != null) {
            lastLeaveOutcomes[conversationId] = outcome
        } else {
            lastLeaveOutcomes.remove(conversationId)
        }
        refreshConversations()
        refreshRequests()
        markConversationLeftLocal(conversationId, selfDid)
        scheduleBackgroundOutboxDrain()
        return outcome
    }

    internal fun setActiveClientForTesting(
        client: CatbirdMlsClient?,
        did: String?,
        eligible: Boolean = true,
        owner: String? = did,
    ) {
        synchronized(clientLock) {
            activeClient = client
            activeClientDid = if (client != null) owner else null
            activeDid = did
        }
        if (eligible) {
            _spacesStatusFlow.value =
                SpacesEligibilityStatus(
                    eligible = true,
                    blueskyDmsAvailable = true,
                    reason = SpacesUnavailableReason.Available,
                    userMessage = "Eligible",
                )
        }
    }

    internal fun seedConversationForTesting(convo: ConversationEntity) {
        _conversationsFlow.value = _conversationsFlow.value.filterNot {
            it.conversationID == convo.conversationID
        } + convo
    }

    internal fun seedRequestForTesting(request: RequestRow) {
        _requestsFlow.value = _requestsFlow.value.filterNot {
            it.requestId == request.requestId
        } + request
    }

    fun fulfillPendingGroupLeaves(): UInt {
        val client = clientOrNull() ?: return 0u
        val fulfilled = client.fulfillPendingGroupLeaves()
        if (fulfilled > 0u) {
            refreshConversations()
            scheduleBackgroundOutboxDrain()
        }
        return fulfilled
    }

    fun acceptRequest(requestId: String): ConversationEntity? {
        val client = clientOrNull() ?: return null
        val matchingReq = _requestsFlow.value.firstOrNull { it.requestId == requestId || it.conversationId == requestId }
        client.acceptDirectRequest(matchingReq?.requestId ?: requestId)
        refreshStateFromSdk(conversationId = matchingReq?.conversationId)
        val targetConvoId = matchingReq?.conversationId ?: requestId
        return _conversationsFlow.value.firstOrNull { it.conversationID == targetConvoId }
            ?: _conversationsFlow.value.firstOrNull()
    }

    fun declineRequest(requestId: String) {
        clientOrNull()?.declineDirectRequest(requestId)
        refreshRequests()
    }

    fun updateGroupMetadata(
        conversationId: String,
        title: String?,
        description: String?,
    ) {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS chat is disabled or Spaces is unavailable")
        val current = getConversationSnapshot(conversationId)
        client.updateGroupMetadata(
            conversationId = conversationId,
            title = title ?: current?.title ?: "",
            description = description ?: current?.description ?: "",
            spaceAvatar = null,
        )
        refreshConversations()
        refreshGroupMetadata(conversationId)
    }

    fun markConversationRead(conversationId: String) {
        val msgs = _messagesByConvoFlow.value[conversationId].orEmpty()
        val controlSeq = synchronized(clientLock) { latestControlSeqByConvo[conversationId] }
        val maxSeq =
            listOfNotNull(msgs.maxOfOrNull { it.sequenceNumber }, controlSeq).maxOrNull()
                ?: getConversationSnapshot(conversationId)?.lastSyncedSeq
                ?: return
        runCatching { clientOrNull()?.acknowledgeEntriesUpTo(conversationId, maxSeq) }
        if (maxSeq >= 0L) {
            runCatching { clientOrNull()?.advanceReadState(conversationId, maxSeq.toULong()) }
        }
        refreshConversations()
    }

    fun getReadState(conversationId: String): MailboxReadStateRecord? {
        val client = clientOrNull() ?: return null
        return client.getReadState(conversationId)
    }

    fun advanceReadState(
        conversationId: String,
        candidateSeq: ULong,
    ): MailboxReadStateRecord {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before advancing read state")
        return client.advanceReadState(conversationId, candidateSeq)
    }

    fun listReadStates(): List<MailboxReadStateRecord> {
        val client = clientOrNull() ?: return emptyList()
        return client.listReadStates()
    }

    fun peekMessagesSnapshot(conversationId: String): List<MessageEntity> = _messagesByConvoFlow.value[conversationId].orEmpty()

    fun observeActiveMembers(conversationId: String): Flow<List<MemberEntity>> =
        observeMembers(conversationId).map { list -> list.filter { it.isActive } }

    fun observeAdminMembers(conversationId: String): Flow<List<MemberEntity>> =
        observeMembers(conversationId).map { list ->
            list.filter { it.isActive && it.role == MemberEntity.ROLE_ADMIN }
        }

    @WorkerThread
    fun getActiveMembersSnapshot(conversationId: String): List<MemberEntity> = getMembersSnapshot(conversationId).filter { it.isActive }

    suspend fun getActiveMembersSnapshotAsync(conversationId: String): List<MemberEntity> =
        withContext(ioDispatcher) { getActiveMembersSnapshot(conversationId) }

    @WorkerThread
    fun getMemberSnapshot(
        conversationId: String,
        did: String,
    ): MemberEntity? = getMembersSnapshot(conversationId).firstOrNull { canonicalDidEquals(it.did, did) }

    suspend fun getMemberSnapshotAsync(
        conversationId: String,
        did: String,
    ): MemberEntity? = withContext(ioDispatcher) { getMemberSnapshot(conversationId, did) }

    fun updateMemberRoleLocal(
        conversationId: String,
        memberDid: String,
        role: String,
        actorDid: String,
        eventType: String,
    ) {
        throw UnsupportedOperationException(
            "Verified signed admin role changes are not yet supported by catbird-mls " +
                "($conversationId, $memberDid, $role, $actorDid, $eventType)",
        )
    }

    fun deactivateMemberLocal(
        conversationId: String,
        memberDid: String,
        actorDid: String,
        eventType: String,
    ) {
        val canonicalMember = stripDidFragment(memberDid)
        val canonicalActor = stripDidFragment(actorDid)
        val now = Date()
        val epoch = getConversationSnapshot(conversationId)?.epoch ?: 0L
        val updated =
            _membersByConvoFlow.value[conversationId].orEmpty().map { m ->
                if (canonicalDidEquals(m.did, canonicalMember)) m.copy(isActive = false, removedAt = now, updatedAt = now) else m
            }
        _membersByConvoFlow.value = _membersByConvoFlow.value + (conversationId to updated)
        val event =
            MembershipEventEntity(
                conversationID = conversationId,
                currentUserDID = canonicalActor,
                memberDID = canonicalMember,
                actorDID = canonicalActor,
                eventType = eventType,
                timestamp = now,
                epoch = epoch,
            )
        _membershipEventsByConvoFlow.value = _membershipEventsByConvoFlow.value +
            (conversationId to (_membershipEventsByConvoFlow.value[conversationId].orEmpty() + event))
    }

    fun markConversationLeftLocal(
        conversationId: String,
        actorDid: String,
    ) {
        val now = Date()
        _conversationsFlow.value =
            _conversationsFlow.value.map { c ->
                if (c.conversationID == conversationId) c.copy(isActive = false, updatedAt = now) else c
            }
        deactivateMemberLocal(conversationId, actorDid, actorDid, MembershipEventEntity.EVENT_LEFT)
    }

    fun updateMutedUntil(
        conversationId: String,
        mutedUntil: Long?,
    ) {
        val now = Date()
        _conversationsFlow.value =
            _conversationsFlow.value.map { c ->
                if (c.conversationID == conversationId) c.copy(mutedUntil = mutedUntil, updatedAt = now) else c
            }
    }

    fun updateConversationMetadataLocal(
        conversationId: String,
        title: String?,
        description: String?,
        avatarUrl: String?,
    ) {
        val now = Date()
        _conversationsFlow.value =
            _conversationsFlow.value.map { c ->
                if (c.conversationID == conversationId) {
                    c.copy(
                        title = title ?: c.title,
                        description = description,
                        avatarURL = avatarUrl ?: c.avatarURL,
                        updatedAt = now,
                    )
                } else {
                    c
                }
            }
    }

    fun isConversationPendingInvitation(conversationId: String): Boolean =
        _requestsFlow.value.any {
            it.conversationId == conversationId || it.requestId == conversationId
        }

    fun acceptInvitationByConvoOrRequestId(conversationId: String) {
        val matching =
            _requestsFlow.value.firstOrNull {
                it.conversationId == conversationId || it.requestId == conversationId
            }
        acceptRequest(matching?.requestId ?: conversationId)
    }

    // -- Labyrinth Backup & Restore ------------------------------------------

    /** Called after the authenticated session has supplied current PDS capability and consent. */
    internal fun enrollChatDeviceIfEligible(did: String) {
        val isGroupSession =
            synchronized(clientLock) {
                activeApprovingMemberDid != null && canonicalDidEquals(did, activeDid)
            }
        if (isGroupSession || !isMlsChatEnabled() || !_spacesStatusFlow.value.eligible) return
        val session = checkNotNull(recoverySession()) { "Could not open encrypted chat for this account." }
        check(canonicalDidEquals(did, session.did)) { "The active account changed during chat setup." }
        ensureChatEnrollment(session)
    }

    private fun ensureChatEnrollment(session: RecoverySession): Unit =
        synchronized(enrollmentLock) {
            val scopes =
                synchronized(clientLock) {
                    if (activeApprovingMemberDid != null && canonicalDidEquals(session.did, activeDid)) {
                        throw GroupSessionEnrollmentForbiddenException(
                            groupDid = session.did,
                            approvingMemberDid = requireNotNull(activeApprovingMemberDid),
                        )
                    }
                    check(
                        isCurrent(session) &&
                            isMlsChatEnabled() &&
                            _spacesStatusFlow.value.eligible &&
                            normalizeAccountDid(session.did) !in tombstonedAccounts,
                    ) { "This encrypted chat session is no longer active." }
                    if (enrolledClient === session.client) return
                    activeGrantedScopes
                }
            val receipt = session.client.enrollDevice(scopes)
            check(receipt.accountDid == session.did) { "Device enrollment returned a different account." }
            check(!session.client.isDevicePendingApproval()) { "Approve this device from another signed-in device, then retry." }
            synchronized(clientLock) {
                check(isCurrent(session)) { "The active account changed during enrollment." }
                enrolledClient = session.client
            }
            refreshPushReadToken()
            latestFcmToken?.let(::registerFcmTokenBestEffort)
        }

    private fun refreshPushReadToken() {
        val target =
            synchronized(clientLock) {
                val active = activeClient
                val enrolled = active != null && enrolledClient === active
                val owner = activeClientDid
                val transport = activeTransport
                if (enrolled && owner != null && transport != null) owner to transport else null
            } ?: return
        val (owner, transport) = target
        runCatching {
            if (keyStore.loadCachedChatDpopToken(accountDidHashHex(owner)) == null) transport.warmPushReadToken()
        }.onFailure { Timber.w("Could not prepare background encrypted chat fetch") }
    }

    fun enableLabyrinthBackup(): LabyrinthBackupStatus {
        val session = checkNotNull(recoverySession()) { "Sign in and enable encrypted chat before enabling backup." }
        ensureChatEnrollment(session)
        val status =
            checkNotNull(session.client.prepareLabyrinthArchive()) {
                "Restore the existing backup with your recovery code, passkey or another device."
            }
        check(status.archiveEstablished) { "The encrypted backup is still being prepared. Retry when connected." }
        synchronized(clientLock) {
            check(isCurrent(session)) { "The active account changed during enrollment." }
            _labyrinthStatusFlow.value = status
        }
        return status
    }

    fun setupRecoveryCode(): String? =
        synchronized(recoveryMutationLock) {
            val session = recoverySession() ?: return@synchronized null
            val result = session.client.setupRecoveryCodeWithReceipt()
            val code = result.code.trim()
            check(code.isNotEmpty()) { "Native recovery setup returned an empty recovery code" }
            retainPendingRecoveryMaterial(session, result.recoveryGeneration, code, 0)
            refreshLabyrinthStatus()
            scheduleBackgroundOutboxDrain()
            code
        }

    private fun retainPendingRecoveryMaterial(
        session: RecoverySession,
        generation: ULong,
        replacementRecoveryCode: String?,
        rekeyedPasskeyCount: Int,
    ) {
        synchronized(clientLock) {
            check(isCurrent(session)) { "The active account changed during recovery." }
            val code = replacementRecoveryCode?.trim()?.takeIf(String::isNotEmpty)
            val notice =
                PendingLabyrinthRecoveryNotice(
                    accountDid = session.did,
                    replacementRecoveryCode = null,
                    rekeyedPasskeyCount = rekeyedPasskeyCount,
                    recoveryNeedsAttention = true,
                    replacementRecoveryCodeDurablyStored = false,
                    generation = generation,
                )
            _pendingRecoveryNoticeFlow.value = notice
            if (generation == 0uL) return
            keyStore.storePendingRecoveryMaterial(session.did, generation, code, rekeyedPasskeyCount)
            _pendingRecoveryNoticeFlow.value =
                notice.copy(
                    replacementRecoveryCode = code,
                    replacementRecoveryCodeDurablyStored = code != null,
                )
        }
    }

    fun acknowledgeRecoveryAttention(expected: PendingLabyrinthRecoveryNotice): LabyrinthBackupStatus =
        synchronized(recoveryMutationLock) {
            val session = checkNotNull(recoverySession()) { "MLS client must be active" }
            synchronized(clientLock) {
                val durable = keyStore.loadPendingRecoveryMaterial(session.did)
                check(
                    isCurrent(session) &&
                        expected.accountDid == session.did &&
                        expected.canAcknowledge &&
                        expected == _pendingRecoveryNoticeFlow.value &&
                        durable?.generation == expected.generation &&
                        durable.replacementRecoveryCode == expected.replacementRecoveryCode,
                ) { "The recovery code changed. Review the current code before acknowledging." }
            }
            val status = session.client.acknowledgeRecoveryGeneration(expected.generation)
            synchronized(clientLock) {
                if (isCurrent(session)) {
                    keyStore.clearPendingRecoveryMaterial(session.did)
                    _labyrinthStatusFlow.value = status
                    _pendingRecoveryNoticeFlow.value = null
                }
            }
            status
        }

    fun restoreWithRecoveryCode(
        code: String,
        accountDid: String,
    ): LabyrinthBackupStatus {
        val session =
            checkNotNull(recoverySession()?.takeIf { canonicalDidEquals(it.did, accountDid) }) {
                "The active account changed during recovery."
            }
        val status = session.client.restoreWithRecoveryCode(code)
        synchronized(clientLock) {
            check(isCurrent(session)) { "The active account changed during recovery." }
            _labyrinthStatusFlow.value = status
        }
        refreshStateFromSdk(conversationId = null)
        scheduleBackgroundOutboxDrain()
        return status
    }

    fun registerPasskeyPrf(
        credentialId: ByteArray,
        prfOutput32: ByteArray,
        accountDid: String,
        rpId: String? = LabyrinthPasskeyManager.RP_ID,
    ): LabyrinthBackupStatus {
        require(credentialId.isNotEmpty()) { "Passkey credential ID must not be empty" }
        require(prfOutput32.size == 32) { "Passkey PRF secret must be 32 bytes" }
        val session =
            checkNotNull(recoverySession()?.takeIf { canonicalDidEquals(it.did, accountDid) }) {
                "The active account changed during passkey registration."
            }
        val status = session.client.registerPasskeyPrfWithRpId(credentialId, prfOutput32, rpId)
        synchronized(clientLock) {
            check(isCurrent(session)) { "The active account changed during passkey registration." }
            _labyrinthStatusFlow.value = status
        }
        scheduleBackgroundOutboxDrain()
        return status
    }

    fun listPasskeyBundlesForRpId(rpId: String = LabyrinthPasskeyManager.RP_ID): List<PasskeyBundleView> {
        val client = clientOrNull() ?: return emptyList()
        return filterPasskeyBundlesForRpId(client.listPasskeyBundlesForRpId(rpId), rpId)
    }

    fun restoreWithPasskeyPrf(
        credentialId: ByteArray,
        prfOutput32: ByteArray,
        accountDid: String,
    ): LabyrinthBackupStatus {
        require(credentialId.isNotEmpty()) { "Passkey credential ID must not be empty" }
        require(prfOutput32.size == 32) { "Passkey PRF secret must be 32 bytes" }
        val hook = restorePasskeyPrfHook
        if (hook != null) {
            val status = hook.invoke(clientOrNull(), credentialId, prfOutput32)
            _labyrinthStatusFlow.value = status
            refreshStateFromSdk(conversationId = null)
            scheduleBackgroundOutboxDrain()
            return status
        }
        val session =
            checkNotNull(recoverySession()?.takeIf { canonicalDidEquals(it.did, accountDid) }) {
                "The active account changed during passkey recovery."
            }
        val status = session.client.restoreWithPasskeyPrf(credentialId, prfOutput32)
        synchronized(clientLock) {
            check(isCurrent(session)) { "The active account changed during passkey recovery." }
            _labyrinthStatusFlow.value = status
        }
        refreshStateFromSdk(conversationId = null)
        scheduleBackgroundOutboxDrain()
        return status
    }

    /**
     * Queries `blue.catbird.chat.getOwnDevices` on the home delivery service and merges
     * with local Labyrinth status so UI surfaces can render `deviceName`, `"This Device"`,
     * `.sssZ` `lastActiveAt` / `dormantAt` dormancy, and `pending_approval` badges.
     */
    fun fetchOwnDeviceInventory(nowMs: Long = System.currentTimeMillis()): List<OwnDeviceSummary> {
        refreshLabyrinthStatus()
        val session = recoverySession()
        val did = session?.did ?: currentDidOrNull()
        val currentDeviceId =
            peekCurrentDeviceId(did) ?: did?.let {
                if (isMlsChatEnabled()) getOrCreateDeviceId(it) else null
            }
        val remoteSummaries =
            session?.client?.listDevices().orEmpty().map { device ->
                mapRegisteredDevice(device, nowMs)
            }
        val localDevices =
            synchronized(clientLock) {
                if ((session != null && !isCurrent(session)) || did != currentDidOrNull()) return emptyList()
                _labyrinthStatusFlow.value.activeDeviceIds
            }

        val byId = LinkedHashMap<String, OwnDeviceSummary>()
        for (item in remoteSummaries) {
            byId[item.deviceId.lowercase()] = item
        }
        for (labyrinthDeviceId in localDevices) {
            val key = labyrinthDeviceId.trim().lowercase()
            if (key.isEmpty() || byId.containsKey(key)) continue
            val isSelf = currentDeviceId != null && currentDeviceId.equals(labyrinthDeviceId.trim(), ignoreCase = true)
            byId[key] =
                OwnDeviceSummary(
                    deviceId = labyrinthDeviceId.trim(),
                    deviceName = null,
                    status = OwnDeviceLifecycleState.ACTIVE,
                    createdAt = null,
                    lastActiveAt = null,
                    dormantAt = null,
                    isCurrentDevice = isSelf,
                )
        }
        if (byId.isEmpty() && !currentDeviceId.isNullOrBlank() && isMlsChatEnabled()) {
            byId[currentDeviceId.lowercase()] =
                OwnDeviceSummary(
                    deviceId = currentDeviceId,
                    deviceName = null,
                    status = OwnDeviceLifecycleState.ACTIVE,
                    createdAt = null,
                    lastActiveAt = null,
                    dormantAt = null,
                    isCurrentDevice = true,
                )
        }
        val sorted =
            byId.values.sortedWith(
                compareByDescending<OwnDeviceSummary> { it.isCurrentDevice }
                    .thenByDescending { it.requiresSecurityAttention }
                    .thenBy { it.status == OwnDeviceLifecycleState.REVOKED }
                    .thenBy { it.deviceId },
            )
        if (did == currentDidOrNull()) {
            _ownDeviceInventoryFlow.value = sorted
            val flaggedAlerts =
                sorted
                    .filter { it.requiresSecurityAttention }
                    .map { summary ->
                        OwnDeviceSecurityAlert(
                            deviceId = summary.deviceId,
                            status = summary.status,
                            deviceName = summary.deviceName,
                            unrecognized = summary.unrecognized,
                            isWitnessAnomaly = summary.status == OwnDeviceLifecycleState.WITNESS_ANOMALY,
                        )
                    }
            _ownDeviceSecurityAlertsFlow.value = flaggedAlerts
            _witnessAnomalyFlow.value =
                if (sorted.any { it.status == OwnDeviceLifecycleState.WITNESS_ANOMALY }) {
                    "Transparency witness detected a device missing from your account directory. Review your devices."
                } else {
                    null
                }
        }
        return sorted
    }

    fun initiateOtcPairing(): OtcPairingOffer {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before initiating OTC pairing")
        return client.initiateOtcPairing()
    }

    fun completeOtcPairing(sixDigitCode: String): OtcPairingCompletion {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before completing OTC pairing")
        val result = client.completeOtcPairing(sixDigitCode)
        refreshLabyrinthStatus()
        scheduleBackgroundOutboxDrain()
        return result
    }

    fun startOtcPairing(sixDigitCode: String): OtcInitiatedSession {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before starting live OTC pairing")
        return client.startOtcPairing(sixDigitCode.trim())
    }

    fun startOtcPairingWithGeneratedCode(): OtcInitiatedPairing {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before starting QR/OTC pairing")
        return client.startOtcPairingWithGeneratedCode()
    }

    fun pollOtcPairing(sixDigitCode: String): OtcPairingPollOutcome {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before polling OTC pairing")
        val outcome = client.pollOtcPairing(sixDigitCode.trim())
        if (outcome is OtcPairingPollOutcome.Completed) {
            refreshLabyrinthStatus()
            refreshStateFromSdk(conversationId = null)
            scheduleBackgroundOutboxDrain()
        }
        return outcome
    }

    fun listPendingOtcSessions(): List<PendingOtcSessionInfo> {
        val client = clientOrNull() ?: return emptyList()
        return client.listPendingOtcSessions()
    }

    fun cancelOtcPairing() {
        val client = clientOrNull() ?: return
        client.cancelOtcPairing()
    }

    fun respondOtcPairing(
        sessionIdHex: String,
        sixDigitCode: String? = null,
    ) {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before responding to live OTC pairing")
        client.respondOtcPairing(sessionIdHex.trim(), sixDigitCode?.trim()?.takeIf { it.isNotEmpty() })
        refreshLabyrinthStatus()
        refreshStateFromSdk(conversationId = null)
        scheduleBackgroundOutboxDrain()
    }

    fun proposePeerRepin(peerDid: String): PeerRepinProposalInfo {
        val normalized = stripDidFragment(peerDid)
        require(normalized.isNotEmpty()) { "Peer DID must not be empty" }
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before proposing a peer repin")
        return client.proposePeerRepin(normalized)
    }

    fun repinPeer(
        peerDid: String,
        confirmedHead: ByteArray,
    ) {
        val normalized = stripDidFragment(peerDid)
        require(normalized.isNotEmpty()) { "Peer DID must not be empty" }
        require(confirmedHead.isNotEmpty()) { "Confirmed head must not be empty" }
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before repinning a peer")
        client.repinPeer(normalized, confirmedHead)
        _peerRepinAlertsFlow.update { current ->
            current.filterNot { canonicalDidEquals(it, normalized) }.toSet()
        }
    }

    fun repinPeerHex(
        peerDid: String,
        confirmedHeadHex: String,
    ) {
        val cleanHex = confirmedHeadHex.trim().lowercase()
        require(cleanHex.isNotEmpty() && cleanHex.length % 2 == 0 && cleanHex.all { it in '0'..'9' || it in 'a'..'f' }) {
            "Confirmed head hex must be valid even-length hex"
        }
        val bytes =
            ByteArray(cleanHex.length / 2) { idx ->
                cleanHex.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
            }
        repinPeer(peerDid, bytes)
    }

    fun setWitnessEndpoint(endpoint: String?) {
        val client = clientOrNull() ?: return
        val normalized = endpoint?.trim()?.takeIf { it.isNotEmpty() }
        client.setWitnessEndpoint(normalized)
        _witnessStatusFlow.value =
            if (normalized != null) {
                WitnessVerificationStatus.CONFIGURED
            } else {
                WitnessVerificationStatus.NOT_CONFIGURED
            }
    }

    fun signSiblingLeafApproval(
        targetDeviceId: String,
        targetSignaturePublicKey: ByteArray,
        targetAuthGeneration: Long,
    ): String {
        val normalized = targetDeviceId.trim()
        require(normalized.isNotEmpty()) { "Target device ID must not be empty" }
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before signing sibling leaf approval")
        return client.signSiblingLeafApproval(normalized, targetSignaturePublicKey, targetAuthGeneration)
    }

    fun issuedSiblingLeafApproval(targetDeviceId: String): String? {
        val normalized = targetDeviceId.trim()
        if (normalized.isEmpty()) return null
        return clientOrNull()?.issuedSiblingLeafApproval(normalized)
    }

    fun storeOwnAdmissionProof(proofJson: String) {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before storing own admission proof")
        client.storeOwnAdmissionProof(proofJson)
    }

    fun startQrRendezvousInitiator(
        jktNew: String,
        clientId: String? = blue.catbird.BuildConfig.CATBIRD_OAUTH_CLIENT_ID,
        deviceLabel: String? = null,
    ): QrRendezvousInitiatorHandle = QrRendezvousInitiatorHandle.start(jktNew, clientId, deviceLabel)

    fun acceptQrRendezvousOffer(
        qrJson: String,
        offerBytes: ByteArray,
    ): QrRendezvousResponderHandle = QrRendezvousResponderHandle.acceptOffer(qrJson, offerBytes)

    fun parseQrRendezvous(qrJson: String): QrRendezvousQrPayload = parseQrRendezvousPayload(qrJson)

    fun isDevicePendingApproval(): Boolean = clientOrNull()?.isDevicePendingApproval() ?: false

    fun approveDevice(targetDeviceId: String) {
        val normalized = targetDeviceId.trim()
        require(normalized.isNotEmpty()) { "Target device ID must not be empty" }
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before approving a device")
        client.approveDevice(normalized)
        refreshLabyrinthStatus()
        scheduleBackgroundOutboxDrain()
    }

    fun approveDeviceWithKey(
        targetDeviceId: String,
        targetSignaturePublicKey: ByteArray,
        targetAuthGeneration: Long,
    ) {
        val normalized = targetDeviceId.trim()
        require(normalized.isNotEmpty()) { "Target device ID must not be empty" }
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before approving a device")
        client.approveDeviceWithKey(normalized, targetSignaturePublicKey, targetAuthGeneration)
        refreshLabyrinthStatus()
        scheduleBackgroundOutboxDrain()
    }

    fun listRegisteredDevices(): List<RegisteredDeviceInfo> {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before listing registered devices")
        return client.listDevices()
    }

    fun revokeDeviceUnified(targetDeviceId: String): DeviceRevocationReport =
        synchronized(recoveryMutationLock) {
            val normalizedTarget = targetDeviceId.trim()
            require(normalizedTarget.isNotEmpty()) { "Target device ID must not be empty" }
            val selfDeviceId = peekCurrentDeviceId()
            if (!selfDeviceId.isNullOrBlank() && selfDeviceId.equals(normalizedTarget, ignoreCase = true)) {
                throw IllegalArgumentException(
                    "Cannot revoke this device from Device Management. Sign out from Account Settings to retire this device.",
                )
            }
            val session =
                recoverySession()
                    ?: throw IllegalStateException("MLS client must be active before revoking a device")
            val report = session.client.revokeDevice(normalizedTarget)
            if (
                report.labyrinthRotated ||
                report.rekeyedRecoveryCode != null ||
                report.rekeyedPasskeyIds.isNotEmpty()
            ) {
                retainPendingRecoveryMaterial(
                    session = session,
                    generation = report.recoveryGeneration,
                    replacementRecoveryCode = report.rekeyedRecoveryCode,
                    rekeyedPasskeyCount = report.rekeyedPasskeyIds.size,
                )
            }
            refreshLabyrinthStatus()
            scheduleBackgroundOutboxDrain()
            report
        }

    fun revokeLabyrinthDevice(targetDeviceId: String): LabyrinthRevocationOutcome =
        synchronized(recoveryMutationLock) {
            val normalizedTarget = targetDeviceId.trim()
            require(normalizedTarget.isNotEmpty()) { "Target device ID must not be empty" }
            val selfDeviceId = peekCurrentDeviceId()
            if (!selfDeviceId.isNullOrBlank() && selfDeviceId.equals(normalizedTarget, ignoreCase = true)) {
                throw IllegalArgumentException(
                    "Cannot revoke this device from Device Management. Sign out from Account Settings to retire this device.",
                )
            }
            val session =
                recoverySession()
                    ?: throw IllegalStateException("MLS client must be active before revoking a device")
            val outcome = session.client.revokeLabyrinthDevice(normalizedTarget)
            synchronized(clientLock) { if (isCurrent(session)) _labyrinthStatusFlow.value = outcome.status }
            if (
                outcome.status.recoveryNeedsAttention ||
                outcome.rekeyedRecoveryCode != null ||
                outcome.rekeyedPasskeyIds.isNotEmpty()
            ) {
                retainPendingRecoveryMaterial(
                    session = session,
                    generation = outcome.status.recoveryGeneration,
                    replacementRecoveryCode = outcome.rekeyedRecoveryCode,
                    rekeyedPasskeyCount = outcome.rekeyedPasskeyIds.size,
                )
            }
            scheduleBackgroundOutboxDrain()
            outcome
        }

    fun listRecoveryMethods(): List<LabyrinthRecoveryMethodInfo> {
        val session =
            recoverySession()
                ?: throw IllegalStateException("MLS client must be active before listing recovery methods")
        return session.client.listRecoveryMethods()
    }

    fun removeRecoveryMethod(vdeviceId: ByteArray): LabyrinthRevocationOutcome =
        synchronized(recoveryMutationLock) {
            require(vdeviceId.size == 16) { "Recovery method ID must be 16 bytes" }
            val session =
                recoverySession()
                    ?: throw IllegalStateException("MLS client must be active before removing a recovery method")
            val outcome = session.client.removeRecoveryMethod(vdeviceId.copyOf())
            synchronized(clientLock) { if (isCurrent(session)) _labyrinthStatusFlow.value = outcome.status }
            if (
                outcome.rekeyedRecoveryCode != null ||
                outcome.rekeyedPasskeyIds.isNotEmpty()
            ) {
                retainPendingRecoveryMaterial(
                    session = session,
                    generation = outcome.status.recoveryGeneration,
                    replacementRecoveryCode = outcome.rekeyedRecoveryCode,
                    rekeyedPasskeyCount = outcome.rekeyedPasskeyIds.size,
                )
            }
            scheduleBackgroundOutboxDrain()
            outcome
        }

    fun removeRecoveryMethodHex(vdeviceIdHex: String): LabyrinthRevocationOutcome {
        val normalized = vdeviceIdHex.trim().lowercase()
        require(normalized.length == 32 && normalized.all { it in '0'..'9' || it in 'a'..'f' }) {
            "Recovery method ID hex must be 32 lowercase hex characters"
        }
        val bytes =
            ByteArray(16) { idx ->
                normalized.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
            }
        return removeRecoveryMethod(bytes)
    }

    fun verifyAndReindexHistory(conversationId: String): UInt {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before reindexing conversation history")
        val reindexed = client.verifyAndReindexHistory(conversationId)
        if (reindexed > 0u) {
            getMessagesSnapshot(conversationId)
            refreshConversations()
        }
        return reindexed
    }

    fun replenishKeyPackages(count: UInt = 25u): UInt {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before replenishing key packages")
        return client.replenishKeyPackages(count)
    }

    fun uploadConversationAttachment(
        conversationId: String,
        plaintext: ByteArray,
        mimeType: String,
    ): UploadedConversationAttachment {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before uploading Space attachments")
        requireNoDepartedMembers(client, conversationId)
        return client.uploadConversationAttachment(conversationId, plaintext, mimeType)
    }

    fun fetchSpaceBlob(
        spaceUri: String,
        repoDid: String,
        cid: String,
    ): ByteArray {
        val locator =
            validateSpaceBlobLocatorParts(spaceUri, repoDid, cid)
                ?: throw IllegalArgumentException(
                    "Space attachment locator components must be a valid `{spaceURI}|{repoDID}|{cid}`",
                )
        val transport =
            synchronized(clientLock) {
                activeTransport ?: if (isMlsChatEnabled()) transportFactory(currentDidOrNull(), activeHomeDsEndpoint, this) else null
            } ?: throw IllegalStateException("MLS Space media transport unavailable")
        val pdsBase =
            currentPdsEndpoint().takeIf { it.isNotBlank() }?.trimEnd('/')
                ?: throw IllegalStateException("Authenticated PDS API endpoint is unavailable; retry eligibility")
        val parsedPds = pdsBase.toHttpUrlOrNull()
        check(parsedPds != null && parsedPds.isHttps && parsedPds.host.isNotBlank()) {
            "Authenticated PDS API endpoint must use https://"
        }
        val requestUrl =
            parsedPds
                .newBuilder()
                .addPathSegment("xrpc")
                .addPathSegment("com.atproto.space.getBlob")
                .addQueryParameter("space", locator.spaceUri)
                .addQueryParameter("repo", locator.repoDid)
                .addQueryParameter("cid", locator.cid)
                .build()
                .toString()
        val response =
            transport.executeHttp(
                PlatformHttpRequest(
                    method = "GET",
                    url = requestUrl,
                    headers = listOf(PlatformHttpHeader("Accept", "application/octet-stream")),
                    body = null,
                ),
            )
        if (response.status.toInt() !in 200..299) {
            throw IllegalStateException(
                "Space getBlob failed for ${locator.spaceUri}|${locator.repoDid}|${locator.cid}: " +
                    "HTTP ${response.status}",
            )
        }
        return response.body
    }

    fun prepareVoiceMessage(
        pcmPath: String,
        sampleRate: UInt = 48_000u,
    ): VoicePrepareResult = ffiPrepareVoiceMessage(pcmPath, sampleRate)

    fun decodeOpusVoiceToPcm(opusData: ByteArray): ByteArray = ffiDecodeOpusToPcm(opusData)

    // -- Encrypted Circles (`blue.catbird.circles.*`) ------------------------

    fun circleKeyGenerate(): ByteArray {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before generating a circle key")
        return client.circleKeyGenerate()
    }

    fun circleKeyWrap(
        req: CircleKeyWrapRequest,
        circleKey: ByteArray,
    ): CircleKeyWrapResult {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before wrapping a circle key")
        return client.circleKeyWrap(req, circleKey)
    }

    fun circleKeyOpen(
        recordJson: String,
        spaceUri: String,
        ownerDid: String,
    ): CircleKeyOpenResult? {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before opening a circle key")
        return client.circleKeyOpen(recordJson, spaceUri, ownerDid)
    }

    fun circlePostSeal(req: CirclePostSealRequest): String {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before sealing a circle post")
        return client.circlePostSeal(req)
    }

    fun circlePostOpen(req: CirclePostOpenRequest): String {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before opening a circle post")
        return client.circlePostOpen(req)
    }

    fun circlePostKey(
        circleKey: ByteArray,
        circleId: String,
        postUri: String,
    ): ByteArray {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before deriving a circle post key")
        return client.circlePostKey(circleKey, circleId, postUri)
    }

    // -- Encrypted Group Invite Links (`Spec §5.1–§5.4`, `ctl #167/#192`) -----

    fun parseInviteLink(rawUrlOrFragment: String): ParsedInviteLinkDto = parseInviteLinkUrl(rawUrlOrFragment)

    fun previewInviteLink(rawUrlOrFragment: String): InviteLinkPreviewInfo {
        val parsed = parseInviteLinkUrl(rawUrlOrFragment)
        val client =
            clientOrNull()
                ?: throw IllegalStateException("Enable encrypted chat to preview and join this group invite link.")
        return client.previewInviteLink(parsed.canonicalUrl)
    }

    fun joinViaInviteLink(rawUrlOrFragment: String): RedeemInviteLinkResult {
        val parsed = parseInviteLinkUrl(rawUrlOrFragment)
        val client =
            clientOrNull()
                ?: throw IllegalStateException("Enable encrypted chat to join this group invite link.")
        val result = client.redeemInviteLink(parsed.canonicalUrl)
        refreshConversations()
        if (result.conversationId.isNotBlank()) {
            getMessagesSnapshot(result.conversationId)
            getMembersSnapshot(result.conversationId)
        }
        return result
    }

    fun createInviteLink(
        conversationId: String,
        mode: InviteLinkModeDto = InviteLinkModeDto.OPEN,
        allowedDids: List<String>? = null,
        maxUses: UInt? = null,
        expiresAt: String? = null,
        replaceInviteLinkId: String? = null,
        previewTitle: String? = null,
        previewDescription: String? = null,
        inviterHandle: String? = null,
    ): InviteLinkInfo {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("Encrypted chat must be active before creating an invite link.")
        val created =
            client.createInviteLink(
                CreateInviteLinkInput(
                    conversationId = conversationId,
                    mode = mode,
                    allowedDids = allowedDids,
                    maxUses = maxUses,
                    expiresAt = expiresAt,
                    replaceInviteLinkId = replaceInviteLinkId,
                    previewTitle = previewTitle,
                    previewDescription = previewDescription,
                    inviterHandle = inviterHandle,
                ),
            )
        _inviteLinkChangesFlow.update { it + 1 }
        return created
    }

    fun listInviteLinks(
        conversationId: String,
        includeRevoked: Boolean = false,
    ): List<InviteLinkInfo> {
        val client = clientOrNull() ?: return emptyList()
        return client.listInviteLinks(conversationId, includeRevoked)
    }

    fun revokeInviteLink(
        conversationId: String,
        inviteLinkId: String,
    ) {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("Encrypted chat must be active before revoking an invite link.")
        client.revokeInviteLink(conversationId, inviteLinkId)
        _inviteLinkChangesFlow.update { it + 1 }
    }

    fun listPendingLabyrinthQueue(
        conversationId: String? = null,
        limit: UInt = 100u,
    ): List<QueuedLabyrinthArchivePayload> {
        val client = clientOrNull() ?: return emptyList()
        return client.listPendingLabyrinthQueue(conversationId, limit)
    }

    fun flushLabyrinthQueue(): UInt {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before flushing Labyrinth queue")
        return client.flushLabyrinthQueue()
    }

    fun rescueConversationOnKick(conversationId: String): UInt {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before rescuing conversation history")
        return client.rescueConversationOnKick(conversationId)
    }

    fun restoreConversationFromOwnerMailbox(conversationId: String): UInt {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("MLS client must be active before restoring conversation history")
        val restored = client.restoreConversationFromOwnerMailbox(conversationId)
        if (restored > 0u) {
            getMessagesSnapshot(conversationId)
            refreshConversations()
        }
        return restored
    }

    private fun setOutboxDrainSuspended(suspended: Boolean) {
        outboxDrainCoalescer.setSuspended(suspended)
    }

    private fun scheduleBackgroundOutboxDrain() {
        if (!isMlsChatEnabled()) return
        val shouldLaunch =
            outboxDrainCoalescer.requestDrain {
                val c = clientOrNull()
                c == null || c.isHandleClosed()
            }
        if (!shouldLaunch) return

        outboxDrainExecutor.execute {
            val canStart =
                outboxDrainCoalescer.beginFirstIteration {
                    val c = clientOrNull()
                    c == null || c.isHandleClosed()
                }
            if (!canStart) return@execute

            while (true) {
                val active = clientOrNull()
                if (active != null && !active.isHandleClosed()) {
                    runCatching { active.flushLabyrinthQueue() }
                        .onFailure { Timber.d(it, "Best-effort background Labyrinth outbox flush deferred") }
                }

                val shouldRepeat =
                    outboxDrainCoalescer.completeAndShouldRepeat {
                        val c = clientOrNull()
                        c == null || c.isHandleClosed()
                    }
                if (!shouldRepeat) {
                    return@execute
                }
            }
        }
    }

    // -- FCM Push Gateway Registration (Spec §6.2) ---------------------------

    fun onNewFcmToken(token: String) {
        latestFcmToken = token
        if (isMlsChatEnabled()) {
            registerFcmTokenBestEffort(token)
        }
    }

    private fun registerFcmTokenBestEffort(fcmToken: String) {
        val (client, transport, did) =
            synchronized(clientLock) {
                Triple(activeClient, activeTransport, activeDid)
            }
        if (client == null || transport == null || did == null) return
        val deviceId = getOrCreateDeviceId(did)
        val pdsEndpoint = currentPdsEndpoint().ifBlank { DEFAULT_NEST_GATEWAY_ENDPOINT }
        runCatching {
            val nestResp =
                registerPushKeyWithNestGateway(
                    transport = transport,
                    pdsEndpoint = pdsEndpoint,
                    deviceId = deviceId,
                    fcmToken = fcmToken,
                )
            if (nestResp.status.toInt() in 200..299) {
                val parsed = Json.parseToJsonElement(nestResp.body.toString(Charsets.UTF_8)).jsonObject
                val appId = parsed["appId"]?.jsonPrimitive?.contentOrNull ?: "blue.catbird.android"
                val gatewayUrl = parsed["gatewayUrl"]?.jsonPrimitive?.contentOrNull ?: return@runCatching
                val pushKey = parsed["pushKey"]?.jsonPrimitive?.contentOrNull ?: return@runCatching
                // Kept so the FCM wake path can open sealed (version 2) wakes for this
                // account; stored before mls-ds learns the key so no wake can outrun it.
                keyStore.storePushWakeKey(accountDid = did, pushKey = pushKey)
                registeredPushGatewayMeta[accountDidHashHex(stripDidFragment(did))] =
                    RegisteredPushGatewayMeta(
                        gatewayUrl = gatewayUrl,
                        appId = appId,
                        pushKey = pushKey,
                    )
                val signed =
                    client.buildSignedPushGatewayRegistration(
                        gatewayUrl = gatewayUrl,
                        appId = appId,
                        pushKey = pushKey,
                        enabled = true,
                    )
                transport.executeHttp(
                    PlatformHttpRequest(
                        method = "POST",
                        url = "${activeHomeDsEndpoint.trimEnd('/')}/xrpc/blue.catbird.chat.registerPushGateway",
                        headers = listOf(PlatformHttpHeader("Content-Type", "application/json")),
                        body = signed.requestJson.toByteArray(Charsets.UTF_8),
                    ),
                )
            }
        }.onFailure { err ->
            Timber.w(err, "Best-effort FCM push gateway registration deferred")
        }
    }

    /**
     * Non-destructive sign-out push teardown (L34):
     *   1. While the MLS client and session are still live, sends a signed `enabled = false`
     *      `blue.catbird.chat.registerPushGateway` update to stop chat wake deliveries.
     *   2. Deletes the local sealed-wake push key and cached single-use read token so a
     *      subsequent wake cannot decrypt or fetch previews after sign-out.
     */
    fun deactivatePushForSignOut(did: String) {
        val canonicalDid = stripDidFragment(did)
        if (canonicalDid.isBlank()) return
        val hash = accountDidHashHex(canonicalDid)
        val meta = registeredPushGatewayMeta.remove(hash)
        val (client, transport, activeEndpoint) =
            synchronized(clientLock) {
                if (canonicalDidEquals(activeClientDid, canonicalDid)) {
                    Triple(activeClient, activeTransport, activeHomeDsEndpoint)
                } else {
                    Triple(null, null, activeHomeDsEndpoint)
                }
            }
        try {
            if (client != null && transport != null) {
                val gatewayUrl = meta?.gatewayUrl ?: "${DEFAULT_NEST_GATEWAY_ENDPOINT.trimEnd('/')}/push"
                val appId = meta?.appId ?: "blue.catbird.android"
                val pushKey = meta?.pushKey.orEmpty()
                runCatching {
                    val signed =
                        client.buildSignedPushGatewayRegistration(
                            gatewayUrl = gatewayUrl,
                            appId = appId,
                            pushKey = pushKey,
                            enabled = false,
                        )
                    transport.executeHttp(
                        PlatformHttpRequest(
                            method = "POST",
                            url = "${activeEndpoint.trimEnd('/')}/xrpc/blue.catbird.chat.registerPushGateway",
                            headers = listOf(PlatformHttpHeader("Content-Type", "application/json")),
                            body = signed.requestJson.toByteArray(Charsets.UTF_8),
                        ),
                    )
                }.onFailure { err ->
                    Timber.w(err, "Signed enabled=false push gateway update failed for %s", canonicalDid)
                }
            }
        } finally {
            runCatching { keyStore.deletePushWakeKey(hash) }
                .onFailure { Timber.w(it, "Failed to delete push wake key on sign-out") }
            runCatching {
                keyStore.loadCachedChatDpopToken(hash)?.let { cachedToken ->
                    keyStore.consumePushReadToken(hash, cachedToken)
                }
            }.onFailure { Timber.w(it, "Failed to clear cached push read token on sign-out") }
        }
    }

    private fun getOrCreateDeviceId(did: String): String {
        val hash = accountDidHashHex(did)
        val keyId = "$hash:device_id"
        keyStore.loadSignatureKeypair(keyId)?.let { rawBytes ->
            val stored = rawBytes.toString(Charsets.UTF_8).trim()
            val candidate =
                if (stored.startsWith("android-", ignoreCase = true)) {
                    stored.substring("android-".length)
                } else {
                    stored
                }
            val parsedUuid = runCatching { UUID.fromString(candidate) }.getOrNull()
            if (parsedUuid != null) {
                val canonical = parsedUuid.toString().lowercase()
                if (canonical != stored) {
                    keyStore.storeSignatureKeypair(keyId, canonical.toByteArray(Charsets.UTF_8))
                }
                return canonical
            }
        }
        val generated = UUID.randomUUID().toString().lowercase()
        keyStore.storeSignatureKeypair(keyId, generated.toByteArray(Charsets.UTF_8))
        return generated
    }

    // -- Atmosphere Groups Workspaces & MLS Channels (`Spec §4.1`, `§4.2`, `§5`, `§9.2`) --

    fun isWorkspaceChannel(conversationId: String): Boolean = conversationId in _workspaceChannelIdsFlow.value

    private val channelSendHold =
        ChannelSendHold(
            object : ChannelSendHold.Host {
                override fun actorDid(): String? = synchronized(clientLock) { activeClientDid ?: activeDid }

                override fun workspaceChannel(conversationId: String): Pair<WorkspaceSummary, ChannelRecordDto>? =
                    cachedWorkspaceChannel(conversationId)
                        ?: run {
                            discoverJoinedGroupsPartitioned()
                            cachedWorkspaceChannel(conversationId)
                        }

                override fun inspect(
                    workspace: WorkspaceSummary,
                    channel: ChannelRecordDto,
                ): WorkspaceDriftReport =
                    inspectWorkspaceChannelDrift(
                        groupDid = workspace.groupDid,
                        hostOrigin = workspace.hostOrigin,
                        hostDid = workspace.hostDid,
                        channelSpaceUri = channel.spaceUri,
                        channelRkey = channel.rkey,
                        conversationId = channel.conversationId,
                    )

                override fun removeDeparted(
                    workspace: WorkspaceSummary,
                    channel: ChannelRecordDto,
                ) {
                    reconcileWorkspaceChannel(
                        groupDid = workspace.groupDid,
                        hostOrigin = workspace.hostOrigin,
                        hostDid = workspace.hostDid,
                        channelSpaceUri = channel.spaceUri,
                        channelRkey = channel.rkey,
                        conversationId = channel.conversationId,
                    )
                }
            },
        )

    private fun cachedWorkspaceChannel(conversationId: String): Pair<WorkspaceSummary, ChannelRecordDto>? =
        _workspacesFlow.value.firstNotNullOfOrNull { workspace ->
            workspace.channels.firstOrNull { it.conversationId == conversationId }?.let { workspace to it }
        }

    /** Every message, reaction and attachment passes here. Conversations that are not channels always pass. */
    private fun requireNoDepartedMembers(
        client: CatbirdMlsClient,
        conversationId: String,
    ) {
        val isChannel =
            isWorkspaceChannel(conversationId) ||
                client.getGroupMetadata(conversationId)?.let { ChannelSendHold.isLinkedToWorkspace(it.metadataJson) } == true
        if (isChannel) channelSendHold.requireNoDepartedMembers(conversationId)
    }

    fun workspaceClientOrNull(): WorkspaceClientInterface? {
        val client = clientOrNull()
        workspaceClientFactoryOverride?.let { factory ->
            return factory(client)
        }
        return client?.workspaceClient()
    }

    private fun requireWorkspaceClient(): WorkspaceClientInterface =
        workspaceClientOrNull()
            ?: throw IllegalStateException("Encrypted chat must be enabled and initialized to use Workspaces.")

    private fun requirePersonalSessionGuard() {
        val (did, memberDid, clientDid) =
            synchronized(clientLock) {
                Triple(activeDid, activeApprovingMemberDid, activeClientDid)
            }
        val routedToSignedInMember =
            memberDid != null && clientDid != null && canonicalDidEquals(clientDid, memberDid)
        if (did != null && memberDid != null && !routedToSignedInMember) {
            MlsWorkspaceBridge.requirePersonalMlsActorDid(did, memberDid)
        }
    }

    fun setSessionMemberDid(approvingMemberDid: String?) {
        val normalized = approvingMemberDid?.let(::normalizeAccountDid)?.takeIf { it.isNotBlank() }
        val (did, client) =
            synchronized(clientLock) {
                activeApprovingMemberDid = normalized
                activeDid to activeClient
            }
        if (did != null) {
            _sessionRoutingFlow.value = MlsWorkspaceBridge.resolveSessionRouting(did, normalized)
        }
        if (client != null) {
            runCatching { client.setSessionMemberDid(normalized) }
                .onFailure { Timber.w(it, "Failed to update Rust session member DID") }
        }
    }

    fun sessionMlsRouting(): MlsSessionRouting {
        val client = clientOrNull()
        if (client != null) {
            runCatching { return client.sessionMlsRouting() }
                .onFailure { Timber.w(it, "Falling back to Kotlin session routing resolver") }
        }
        val (did, memberDid) =
            synchronized(clientLock) {
                (activeDid ?: sessionDidProvider().orEmpty()) to activeApprovingMemberDid
            }
        return MlsWorkspaceBridge.resolveSessionRouting(did, memberDid)
    }

    fun requestWorkspaceAdmission(
        groupHostDid: String? = MlsWorkspaceBridge.DEFAULT_GROUP_HOST_DID,
        nestGatewayEndpoint: String = DEFAULT_NEST_GATEWAY_ENDPOINT,
        nestGatewayDid: String = DEFAULT_NEST_GATEWAY_DID,
    ): WorkspaceAdmissionResponse {
        requirePersonalSessionGuard()
        val transport =
            workspaceAdmissionTransportOverride
                ?: synchronized(clientLock) {
                    activeTransport ?: transportFactory(currentDidOrNull(), activeHomeDsEndpoint, this)
                }
        return MlsWorkspaceBridge.requestWorkspaceAdmissionOverTransport(
            transport = transport,
            pdsEndpoint = currentPdsEndpoint(),
            groupHostDid = groupHostDid,
            nestGatewayEndpoint = nestGatewayEndpoint,
            nestGatewayDid = nestGatewayDid,
        )
    }

    fun createWorkspace(
        input: CreateWorkspaceInput,
        autoRequestAdmission: Boolean = true,
    ): WorkspaceSummary {
        requirePersonalSessionGuard()
        val effectiveInput =
            if (autoRequestAdmission &&
                input.admissionToken.isNullOrBlank() &&
                MlsWorkspaceBridge.isCatbirdManagedGroupHost(input.hostOrigin, input.hostDid)
            ) {
                val admission = requestWorkspaceAdmission(groupHostDid = input.hostDid)
                input.copy(admissionToken = admission.token)
            } else {
                input
            }
        val created = requireWorkspaceClient().createWorkspace(effectiveInput)
        upsertWorkspaceInCache(created)
        refreshConversations()
        return created
    }

    fun requestJoinWorkspace(
        rawTarget: String,
        inviteUri: String? = null,
        message: String? = null,
    ): WorkspaceJoinOutcome {
        requirePersonalSessionGuard()
        val transport =
            workspaceAdmissionTransportOverride
                ?: synchronized(clientLock) {
                    activeTransport ?: transportFactory(currentDidOrNull(), activeHomeDsEndpoint, this)
                }
        val outcome =
            MlsWorkspaceJoinHelper.requestJoinWorkspaceOverTransport(
                transport = transport,
                pdsEndpoint = currentAccountPdsEndpoint() ?: currentPdsEndpoint(),
                rawTarget = rawTarget,
                inviteUri = inviteUri,
                message = message,
            )
        cacheWorkspaceHostHint(outcome.groupDid, outcome.hostOrigin, outcome.hostDid)
        return outcome
    }

    fun enableChannelsForGroup(input: EnableChannelsInput): WorkspaceSummary {
        requirePersonalSessionGuard()
        val enabled = requireWorkspaceClient().enableChannelsForGroup(input)
        upsertWorkspaceInCache(enabled)
        _joinedGroupsWithoutChannelsFlow.update { existing ->
            existing.filterNot { canonicalDidEquals(it.groupDid, enabled.groupDid) }
        }
        refreshConversations()
        return enabled
    }

    fun discoverJoinedGroupsPartitioned(): WorkspaceDiscoveryResult {
        val result = requireWorkspaceClient().discoverJoinedGroupsPartitioned()
        updateWorkspacesCache(result.workspaces)
        _joinedGroupsWithoutChannelsFlow.value = result.withoutChannels
        return result
    }

    fun listWorkspaces(): List<WorkspaceSummary> {
        val workspaces = requireWorkspaceClient().listWorkspaces()
        updateWorkspacesCache(workspaces)
        return workspaces
    }

    fun listJoinedGroupsWithoutChannels(): List<JoinedGroupWithoutChannels> {
        val groups = requireWorkspaceClient().listJoinedGroupsWithoutChannels()
        _joinedGroupsWithoutChannelsFlow.value = groups
        return groups
    }

    fun createCategory(
        groupDid: String,
        hostOrigin: String,
        hostDid: String,
        name: String,
        order: Long,
        collapsedByDefault: Boolean = false,
    ): CategoryRecordDto {
        val category =
            requireWorkspaceClient().createCategory(
                groupDid = groupDid,
                hostOrigin = hostOrigin,
                hostDid = hostDid,
                name = name,
                order = order,
                collapsedByDefault = collapsedByDefault,
            )
        _workspacesFlow.update { list ->
            list.map { ws ->
                if (canonicalDidEquals(ws.groupDid, groupDid)) {
                    ws.copy(categories = (ws.categories + category).sortedBy { it.order })
                } else {
                    ws
                }
            }
        }
        return category
    }

    fun createChannel(input: CreateChannelInput): ChannelRecordDto {
        requirePersonalSessionGuard()
        val created = requireWorkspaceClient().createChannel(input)
        val channel =
            MlsOd1cBridge.stripStaticInviteSecretFromRecord(
                channel = created,
                od1cEnabled = _od1cEnforcementEnabledFlow.value,
            )
        _workspacesFlow.update { list ->
            list.map { ws ->
                if (canonicalDidEquals(ws.groupDid, input.groupDid)) {
                    ws.copy(channels = (ws.channels + channel).sortedBy { it.order })
                } else {
                    ws
                }
            }
        }
        _workspaceChannelIdsFlow.update { it + channel.conversationId }
        refreshConversations()
        return channel
    }

    fun joinChannel(input: JoinChannelInput): RedeemInviteLinkResult {
        requirePersonalSessionGuard()
        val result = requireWorkspaceClient().joinChannel(input)
        _workspaceChannelIdsFlow.update { it + input.conversationId }
        refreshConversations()
        return result
    }

    fun updateChannelCategory(input: UpdateChannelCategoryInput): ChannelRecordDto {
        val rawUpdated = requireWorkspaceClient().updateChannelCategory(input)
        val updated =
            MlsOd1cBridge.stripStaticInviteSecretFromRecord(
                channel = rawUpdated,
                od1cEnabled = _od1cEnforcementEnabledFlow.value,
            )
        _workspacesFlow.update { list ->
            list.map { ws ->
                if (canonicalDidEquals(ws.groupDid, input.groupDid)) {
                    ws.copy(
                        channels =
                            ws.channels
                                .map { ch ->
                                    if (ch.rkey == updated.rkey && ch.spaceUri == updated.spaceUri) updated else ch
                                }.sortedBy { it.order },
                    )
                } else {
                    ws
                }
            }
        }
        return updated
    }

    fun fetchWorkspaceSnapshot(
        hostOrigin: String,
        hostDid: String,
        groupDid: String,
        extraChannelSpaceUris: List<String> = emptyList(),
    ): WorkspaceSnapshotDto =
        requireWorkspaceClient().fetchWorkspaceSnapshot(
            hostOrigin = hostOrigin,
            hostDid = hostDid,
            groupDid = groupDid,
            extraChannelSpaceUris = extraChannelSpaceUris,
        )

    fun inspectWorkspaceChannelDrift(
        groupDid: String,
        hostOrigin: String,
        hostDid: String,
        channelSpaceUri: String,
        channelRkey: String,
        conversationId: String,
    ): WorkspaceDriftReport =
        requireWorkspaceClient().inspectWorkspaceChannelDrift(
            groupDid = groupDid,
            hostOrigin = hostOrigin,
            hostDid = hostDid,
            channelSpaceUri = channelSpaceUri,
            channelRkey = channelRkey,
            conversationId = conversationId,
        )

    fun reconcileWorkspaceChannel(
        groupDid: String,
        hostOrigin: String,
        hostDid: String,
        channelSpaceUri: String,
        channelRkey: String,
        conversationId: String,
    ): ChannelReconciliationOutcome {
        requirePersonalSessionGuard()
        val outcome =
            requireWorkspaceClient().reconcileWorkspaceChannel(
                groupDid = groupDid,
                hostOrigin = hostOrigin,
                hostDid = hostDid,
                channelSpaceUri = channelSpaceUri,
                channelRkey = channelRkey,
                conversationId = conversationId,
            )
        refreshConversations()
        return outcome
    }

    fun reconcileWorkspaceEjection(
        groupDid: String,
        hostOrigin: String,
        hostDid: String,
        ejectedDid: String,
        ejectedPriorRoles: List<String>? = null,
    ): List<ChannelReconciliationOutcome> {
        requirePersonalSessionGuard()
        val outcomes =
            requireWorkspaceClient().reconcileWorkspaceEjection(
                groupDid = groupDid,
                hostOrigin = hostOrigin,
                hostDid = hostDid,
                ejectedDid = ejectedDid,
                ejectedPriorRoles = ejectedPriorRoles,
            )
        refreshConversations()
        return outcomes
    }

    fun createChannelConversation(
        conversationId: String,
        sequencerDid: String,
        memberDids: List<String>,
        title: String?,
        description: String?,
        workspaceBinding: WorkspaceBinding,
    ): ConversationRow {
        requirePersonalSessionGuard()
        val client =
            clientOrNull()
                ?: throw IllegalStateException("Encrypted chat client is not initialized.")
        val row =
            client.createChannelConversation(
                conversationId = conversationId,
                sequencerDid = sequencerDid,
                memberDids = memberDids,
                title = title,
                description = description,
                workspaceBinding = workspaceBinding,
            )
        _workspaceChannelIdsFlow.update { it + row.conversationId }
        refreshConversations()
        return row
    }

    fun updateChannelWorkspaceBinding(
        conversationId: String,
        binding: WorkspaceBinding,
    ): GroupMetadataRow {
        val client =
            clientOrNull()
                ?: throw IllegalStateException("Encrypted chat client is not initialized.")
        return client.updateChannelWorkspaceBinding(conversationId, binding)
    }

    fun setLocalBlockedDids(blockedDids: List<String>) {
        val normalized = blockedDids.map(::normalizeAccountDid).filter { it.isNotBlank() }.toSet()
        _localBlockedDidsFlow.value = normalized
        clientOrNull()?.let { client ->
            runCatching { client.setLocalBlockedDids(normalized.toList()) }
                .onFailure { Timber.w(it, "Failed to push local blocked DIDs to Rust core") }
        }
    }

    internal fun addLocalBlockedDid(did: String) {
        val normalized = normalizeAccountDid(did)
        if (normalized.isBlank()) return
        val next = _localBlockedDidsFlow.value + normalized
        setLocalBlockedDids(next.toList())
    }

    internal fun removeLocalBlockedDid(did: String) {
        val normalized = normalizeAccountDid(did)
        if (normalized.isBlank()) return
        val next = _localBlockedDidsFlow.value - normalized
        setLocalBlockedDids(next.toList())
    }

    internal fun syncLocalBlockedDids(blockedDids: Set<String>) {
        setLocalBlockedDids(blockedDids.toList())
    }

    fun listLocalBlockedDids(): List<String> {
        val fromSdk =
            clientOrNull()?.let { client ->
                runCatching { client.listLocalBlockedDids() }.getOrNull()
            }
        if (fromSdk != null) {
            val normalized = fromSdk.map(::normalizeAccountDid).filter { it.isNotBlank() }.toSet()
            _localBlockedDidsFlow.value = normalized
            return normalized.toList()
        }
        return _localBlockedDidsFlow.value.toList()
    }

    fun isSenderLocallyBlockedInChannel(
        conversationId: String,
        senderDid: String,
    ): Boolean {
        val canonical = normalizeAccountDid(senderDid)
        if (canonical.isBlank()) return false
        val fromSdk =
            clientOrNull()?.let { client ->
                runCatching { client.isSenderLocallyBlockedInChannel(conversationId, canonical) }
                    .onFailure { Timber.w(it, "Falling back to cached local block set for channel %s", conversationId) }
                    .getOrNull()
            }
        return fromSdk ?: (isWorkspaceChannel(conversationId) && canonical in _localBlockedDidsFlow.value)
    }

    fun listChannelMessagesWithBlockFlags(
        conversationId: String,
        beforeSeq: Long? = null,
        limit: UInt = 50u,
    ): List<ChannelMessageRow> {
        val client = clientOrNull() ?: return emptyList()
        return client.listChannelMessagesWithBlockFlags(conversationId, beforeSeq, limit)
    }

    fun listPostPolicyRejections(conversationId: String): List<PostPolicyRejectionRecord> {
        val client = clientOrNull() ?: return emptyList()
        return client.listPostPolicyRejections(conversationId)
    }

    fun cacheWorkspaceHostHint(
        groupDid: String,
        hostOrigin: String,
        hostDid: String,
    ) {
        clientOrNull()?.let { client ->
            runCatching { client.cacheWorkspaceHostHint(groupDid, hostOrigin, hostDid) }
                .onFailure { Timber.w(it, "Failed to cache workspace host hint for %s", groupDid) }
        }
    }

    // -- Wave 2 Scalable MLS Channels (`Spec §6.2–§6.5`) --

    private fun requireActiveClient(): CatbirdMlsClient =
        clientOrNull()
            ?: throw IllegalStateException("Encrypted chat client is not initialized.")

    fun getConversationRosterPage(
        conversationId: String,
        cursor: String? = null,
        limit: UInt? = null,
        rosterVersion: Long? = null,
    ): PaginatedRosterPage =
        requireActiveClient().getConversationRosterPage(
            conversationId = conversationId,
            cursor = cursor,
            limit = limit,
            rosterVersion = rosterVersion,
        )

    fun fetchCompleteConversationRoster(conversationId: String): PaginatedRosterPage =
        requireActiveClient().fetchCompleteConversationRoster(conversationId)

    fun getChannelVerificationProgress(conversationId: String): ChannelVerificationProgress =
        requireActiveClient().getChannelVerificationProgress(conversationId)

    fun advanceChannelD1VerificationBacklog(
        conversationId: String,
        maxDids: UInt? = MlsWorkspaceBridge.CHANNEL_D1_BACKLOG_BATCH_SIZE,
    ): ChannelVerificationProgress =
        requireActiveClient().advanceChannelD1VerificationBacklog(
            conversationId = conversationId,
            maxDids = maxDids,
        )

    fun listChannelD1QuarantinedEntries(conversationId: String): List<ChannelD1QuarantineRecord> {
        val client = clientOrNull() ?: return emptyList()
        return client.listChannelD1QuarantinedEntries(conversationId)
    }

    fun getChannelNotificationMode(conversationId: String): ChannelNotificationMode =
        requireActiveClient().getChannelNotificationMode(conversationId)

    fun setChannelNotificationMode(
        conversationId: String,
        mode: ChannelNotificationMode,
    ): ChannelNotificationMode {
        requirePersonalSessionGuard()
        return requireActiveClient().setChannelNotificationMode(conversationId, mode)
    }

    fun fetchChannelNotificationMode(conversationId: String): ChannelNotificationMode =
        requireActiveClient().fetchChannelNotificationMode(conversationId)

    fun listDormantChannelLeaves(conversationId: String): List<ChannelRosterLeaf> =
        requireActiveClient().listDormantChannelLeaves(conversationId)

    fun cleanupDormantChannelLeaves(
        conversationId: String,
        maxRemovals: UInt = MlsWorkspaceBridge.MAX_DORMANT_LEAF_CLEANUP_BATCH,
    ): UInt {
        requirePersonalSessionGuard()
        val removed = requireActiveClient().cleanupDormantChannelLeaves(conversationId, maxRemovals)
        if (removed > 0u) {
            refreshConversations()
        }
        return removed
    }

    fun autoRotateChannelInviteLinksIfNeeded(conversationId: String): List<InviteLinkInfo> {
        requirePersonalSessionGuard()
        return requireActiveClient().autoRotateChannelInviteLinksIfNeeded(conversationId)
    }

    // -- Wave 3 Partridge v2 Channel Archives (`Spec §7`, `§11 Phase 3`) --

    fun getChannelEraState(conversationId: String): ChannelEraStateDto = requireActiveClient().getChannelEraState(conversationId)

    fun setChannelHistoryVisibility(
        conversationId: String,
        visibility: ChannelHistoryVisibilityDto,
    ): ChannelEraStateDto {
        requirePersonalSessionGuard()
        return requireActiveClient().setChannelHistoryVisibility(conversationId, visibility)
    }

    fun getChannelHistoryVisibility(conversationId: String): ChannelHistoryVisibilityDto =
        requireActiveClient().getChannelHistoryVisibility(conversationId)

    fun setChannelArchiveIndexerConfig(
        conversationId: String,
        archiveIndexerDid: String?,
        archiveIndexerEndpoint: String?,
    ) {
        requireActiveClient().setChannelArchiveIndexerConfig(
            conversationId = conversationId,
            archiveIndexerDid = archiveIndexerDid,
            archiveIndexerEndpoint = archiveIndexerEndpoint,
        )
    }

    fun getChannelArchiveIndexerConfig(conversationId: String): ChannelArchiveIndexerConfig =
        requireActiveClient().getChannelArchiveIndexerConfig(conversationId)

    fun requestChannelEraRoll(conversationId: String): ChannelEraStateDto {
        requirePersonalSessionGuard()
        return requireActiveClient().requestChannelEraRoll(conversationId)
    }

    fun getChannelArchiveToken(
        conversationId: String,
        generation: ULong,
        archiveIndexerDid: String? = null,
    ): CachedChannelArchiveToken =
        requireActiveClient().getChannelArchiveToken(
            conversationId = conversationId,
            generation = generation,
            archiveIndexerDid = archiveIndexerDid,
        )

    fun flushChannelArchiveV2(conversationId: String): ChannelArchiveFlushReport =
        requireActiveClient().flushChannelArchiveV2(conversationId)

    fun flushChannelKeyringToMailbox(
        conversationId: String,
        force: Boolean = false,
    ): UInt = requireActiveClient().flushChannelKeyringToMailbox(conversationId, force)

    fun restoreChannelKeyringFromMailbox(conversationId: String): UInt =
        requireActiveClient().restoreChannelKeyringFromMailbox(conversationId)

    fun fetchChannelScrollbackPage(
        conversationId: String,
        beforeSeq: ULong? = null,
        afterSeq: ULong? = null,
        eraId: ULong? = null,
        limit: UInt? = MlsChannelArchiveBridge.CHANNEL_SCROLLBACK_PAGE_LIMIT,
    ): ChannelScrollbackPage =
        requireActiveClient().fetchChannelScrollbackPage(
            conversationId = conversationId,
            beforeSeq = beforeSeq,
            afterSeq = afterSeq,
            eraId = eraId,
            limit = limit,
        )

    fun verifyPartridgeV2GoldenVectors(vectorsJson: String): PartridgeV2GoldenVectorReport =
        MlsWave34UniFfiHelpers.verifyPartridgeV2GoldenVectors(vectorsJson)

    // -- Wave 4 OD-1C Server-Side Delegation-Token Enforcement (`Spec §5.2–§5.5`, `§11 Phase 4`) --

    fun setOd1cEnforcementEnabled(enabled: Boolean) {
        requirePersonalSessionGuard()
        requireActiveClient().setOd1cEnforcementEnabled(enabled)
        runCatching { workspaceClientOrNull()?.setOd1cEnforcement(enabled) }
            .onFailure { Timber.w(it, "Failed to mirror OD-1C flag to WorkspaceClient") }
        _od1cEnforcementEnabledFlow.value = enabled
        if (enabled) {
            _workspacesFlow.update { list ->
                list.map { ws ->
                    ws.copy(
                        channels =
                            ws.channels.map { ch ->
                                MlsOd1cBridge.stripStaticInviteSecretFromRecord(ch, od1cEnabled = true)
                            },
                    )
                }
            }
        }
    }

    fun isOd1cEnforcementEnabled(): Boolean {
        val enabled =
            clientOrNull()?.let { client ->
                runCatching { client.isOd1cEnforcementEnabled() }.getOrNull()
            } ?: workspaceClientOrNull()?.let { wsClient ->
                runCatching { wsClient.isOd1cEnforcementEnabled() }.getOrNull()
            } ?: _od1cEnforcementEnabledFlow.value
        _od1cEnforcementEnabledFlow.value = enabled
        return enabled
    }

    fun setChannelOd1cEnabled(
        conversationId: String,
        enabled: Boolean,
    ) {
        requirePersonalSessionGuard()
        requireActiveClient().setChannelOd1cEnabled(conversationId, enabled)
    }

    fun isChannelOd1cEnabled(conversationId: String): Boolean = requireActiveClient().isChannelOd1cEnabled(conversationId)

    fun setWorkspaceBinding(
        conversationId: String,
        binding: WorkspaceBinding,
    ): SetWorkspaceBindingResult {
        requirePersonalSessionGuard()
        val result = requireActiveClient().setWorkspaceBinding(conversationId, binding)
        refreshConversations()
        return result
    }

    fun joinChannelWithDelegation(input: JoinChannelOd1cInput): RedeemInviteLinkResult {
        requirePersonalSessionGuard()
        val result = requireActiveClient().joinChannelWithDelegation(input)
        if (result.outcome != RedeemInviteLinkOutcomeDto.JOIN_REQUESTED) {
            _workspaceChannelIdsFlow.update { it + input.conversationId }
            refreshConversations()
        }
        refreshChannelAuthOutageStateQuietly(input.conversationId)
        return result
    }

    fun stripChannelInviteSecret(
        groupDid: String,
        hostOrigin: String,
        hostDid: String,
        channelSpaceUri: String,
        channelRkey: String,
    ): ChannelRecordDto {
        requirePersonalSessionGuard()
        val stripped =
            requireWorkspaceClient().stripChannelInviteSecret(
                groupDid = groupDid,
                hostOrigin = hostOrigin,
                hostDid = hostDid,
                channelSpaceUri = channelSpaceUri,
                channelRkey = channelRkey,
            )
        _workspacesFlow.update { list ->
            list.map { ws ->
                if (canonicalDidEquals(ws.groupDid, groupDid)) {
                    ws.copy(
                        channels =
                            ws.channels
                                .map { ch ->
                                    if (ch.rkey == stripped.rkey && ch.spaceUri == stripped.spaceUri) stripped else ch
                                }.sortedBy { it.order },
                    )
                } else {
                    ws
                }
            }
        }
        return stripped
    }

    fun mintChannelDelegationToken(
        channelSpaceUri: String,
        groupDid: String,
    ): String {
        requirePersonalSessionGuard()
        return requireActiveClient().mintChannelDelegationToken(channelSpaceUri, groupDid)
    }

    fun tryAcquireDelegationRefreshSlot(
        channelSpaceUri: String,
        groupDid: String,
        holderId: String,
        slotTtlMs: Long? = null,
    ): DelegationRefreshSlotAcquisition =
        requireActiveClient().tryAcquireDelegationRefreshSlot(
            channelSpaceUri = channelSpaceUri,
            groupDid = groupDid,
            holderId = holderId,
            slotTtlMs = slotTtlMs,
        )

    fun releaseDelegationRefreshSlot(
        channelSpaceUri: String,
        holderId: String,
    ) {
        requireActiveClient().releaseDelegationRefreshSlot(channelSpaceUri, holderId)
    }

    fun recordDelegationLease(
        channelSpaceUri: String,
        groupDid: String,
        leaseTtlMs: Long? = null,
    ): ChannelDelegationLeaseRecord =
        requireActiveClient().recordDelegationLease(
            channelSpaceUri = channelSpaceUri,
            groupDid = groupDid,
            leaseTtlMs = leaseTtlMs,
        )

    fun getChannelDelegationLease(channelSpaceUri: String): ChannelDelegationLeaseRecord? =
        requireActiveClient().getChannelDelegationLease(channelSpaceUri)

    fun getSpaceAuthOutageState(channelSpaceUri: String): ChannelAuthOutageState =
        requireActiveClient().getSpaceAuthOutageState(channelSpaceUri)

    fun getChannelAuthOutageState(conversationId: String): ChannelAuthOutageState {
        val state = requireActiveClient().getChannelAuthOutageState(conversationId)
        updateChannelAuthOutageFlow(conversationId, state)
        return state
    }

    fun listActiveChannelAuthOutages(): List<ChannelAuthOutageState> = requireActiveClient().listActiveChannelAuthOutages()

    fun delegationTokenAudience(groupDid: String): String = MlsWave34UniFfiHelpers.delegationTokenAudience(groupDid)

    fun channelSpaceGroupDid(channelSpaceUri: String): String = MlsWave34UniFfiHelpers.channelSpaceGroupDid(channelSpaceUri)

    fun isLegacyPdsSpacesUnsupported(
        status: UShort,
        body: ByteArray,
    ): Boolean = MlsWave34UniFfiHelpers.isLegacyPdsSpacesUnsupported(status, body)

    fun computeChannelAuthOutageState(
        lease: ChannelDelegationLeaseRecord?,
        nowMs: Long,
    ): ChannelAuthOutageState = MlsWave34UniFfiHelpers.computeChannelAuthOutageState(lease, nowMs)

    fun evaluateDelegationRefreshSlot(
        existing: ChannelDelegationLeaseRecord?,
        holderId: String,
        nowMs: Long,
        slotTtlMs: Long,
    ): DelegationRefreshSlotAcquisition = MlsWave34UniFfiHelpers.evaluateDelegationRefreshSlot(existing, holderId, nowMs, slotTtlMs)

    private fun refreshChannelAuthOutageStateQuietly(conversationId: String) {
        val client = clientOrNull() ?: return
        runCatching { client.getChannelAuthOutageState(conversationId) }
            .onSuccess { state -> updateChannelAuthOutageFlow(conversationId, state) }
            .onFailure { Timber.d(it, "Channel auth outage status lookup skipped for %s", conversationId) }
    }

    private fun updateChannelAuthOutageFlow(
        conversationId: String,
        state: ChannelAuthOutageState,
    ) {
        _channelAuthOutageByConversationFlow.update { current ->
            if (state.active || (state.retryAfterSeconds ?: 0uL) > 0uL) {
                current + (conversationId to state)
            } else {
                current - conversationId
            }
        }
    }

    private fun updateWorkspacesCache(workspaces: List<WorkspaceSummary>) {
        _workspacesFlow.value = workspaces
        _workspaceChannelIdsFlow.value =
            workspaces.flatMapTo(LinkedHashSet()) { ws ->
                ws.channels.map { it.conversationId }
            }
    }

    private fun upsertWorkspaceInCache(workspace: WorkspaceSummary) {
        val updated =
            _workspacesFlow.value
                .filterNot { canonicalDidEquals(it.groupDid, workspace.groupDid) } + workspace
        updateWorkspacesCache(updated)
    }

    companion object {
        private const val DEFAULT_HOME_DS_DID = blue.catbird.BuildConfig.CATBIRD_HOME_DS_DID
        private const val DEFAULT_HOME_DS_ENDPOINT = blue.catbird.BuildConfig.CATBIRD_HOME_DS_URL
        private const val DEFAULT_NEST_GATEWAY_DID = "did:web:api.catbird.blue"
        private const val DEFAULT_NEST_GATEWAY_ENDPOINT = "https://api.catbird.blue"
        private const val PUSH_GATEWAY_DOMAIN_TAG = "CATBIRD-CHAT-PUSH-GATEWAY\u0000"
        const val DEFAULT_RETIRE_DEVICE_TIMEOUT_MS = 3_000L
        private val ACCOUNT_DATABASE_SUFFIXES = listOf(".db", ".db-wal", ".db-shm")
        const val DEVICE_DORMANCY_THRESHOLD_MS = 48L * 60L * 60L * 1_000L

        private val payloadJsonSerializer =
            Json {
                encodeDefaults = true
                ignoreUnknownKeys = true
            }

        const val CIRCLE_SPACE_SCOPE =
            "space:blue.catbird.circle?action=create&action=delete&action=read_self&action=update&authority=*&collection=*&manage=create&manage=delete&manage=update"
        const val CIRCLE_ENCRYPTED_SPACE_SCOPE =
            "space:blue.catbird.circle.encrypted?action=create&action=delete&action=read_self&action=update&authority=*&collection=*&manage=create&manage=delete&manage=update"

        val REQUIRED_SPACES_OAUTH_SCOPES: List<String> =
            listOf(
                "atproto",
                "blob:*/*",
                "repo:blue.catbird.partridge.mailboxKeys",
                "repo:blue.catbird.chat.device?action=create",
                "repo:blue.catbird.chat.deviceRevocation?action=create",
                "space:blue.catbird.partridge.mailbox?action=create&action=delete&action=read&action=update" +
                    "&collection=blue.catbird.partridge.attachmentManifest" +
                    "&collection=blue.catbird.partridge.circleOwnerState" +
                    "&collection=blue.catbird.partridge.device" +
                    "&collection=blue.catbird.partridge.epoch" +
                    "&collection=blue.catbird.partridge.epochMember" +
                    "&collection=blue.catbird.partridge.inviteLinkSecret" +
                    "&collection=blue.catbird.partridge.otcSession" +
                    "&collection=blue.catbird.partridge.ownerBatch" +
                    "&collection=blue.catbird.partridge.readState" +
                    "&collection=blue.catbird.partridge.virtualDevice" +
                    "&manage=create&manage=delete",
                "space:blue.catbird.partridge.conversation?action=create&action=delete&action=read&action=update" +
                    "&authority=*" +
                    "&collection=blue.catbird.partridge.attachmentManifest" +
                    "&collection=blue.catbird.partridge.authorRedaction" +
                    "&collection=blue.catbird.partridge.batch" +
                    "&collection=blue.catbird.partridge.mek",
            )

        fun isLastAdminLeaveError(error: Throwable): Boolean {
            val msg = error.message.orEmpty()
            return msg.contains("LastAdminCannotLeave", ignoreCase = true) ||
                msg.contains("LastAdminRequired", ignoreCase = true) ||
                msg.contains("CannotRemoveLastAdmin", ignoreCase = true) ||
                msg.contains("last active admin", ignoreCase = true) ||
                msg.contains("last admin", ignoreCase = true)
        }

        fun filterPasskeyBundlesForRpId(
            bundles: List<PasskeyBundleView>,
            rpId: String = LabyrinthPasskeyManager.RP_ID,
        ): List<PasskeyBundleView> {
            val expected = rpId.trim()
            if (expected.isEmpty()) return emptyList()
            return bundles.filter { bundle ->
                val actual = bundle.rpId?.trim()
                actual != null && actual.equals(expected, ignoreCase = true)
            }
        }

        fun forTesting(
            filesDir: File,
            databasesDir: File,
            keyStore: AndroidKeyStoreBridge,
            transport: AndroidPlatformTransport,
            mlsOptInProvider: () -> Boolean,
            incompleteWipeMarkers: IncompleteWipeMarkers = InMemoryIncompleteWipeMarkers(),
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        ): MlsSdkManager {
            var optIn = mlsOptInProvider()
            return MlsSdkManager(
                filesDir = filesDir,
                databasesDir = databasesDir,
                keyStore = keyStore,
                transportFactory = { _, _, _ -> transport },
                mlsOptInReader = { optIn },
                mlsOptInWriter = { optIn = it },
                sessionDidProvider = { null },
                incompleteWipeMarkers = incompleteWipeMarkers,
                ioDispatcher = ioDispatcher,
            )
        }

        internal fun registerPushKeyWithNestGateway(
            transport: PlatformTransport,
            pdsEndpoint: String,
            deviceId: String,
            fcmToken: String,
            nestGatewayEndpoint: String = DEFAULT_NEST_GATEWAY_ENDPOINT,
            nestGatewayDid: String = DEFAULT_NEST_GATEWAY_DID,
        ): PlatformHttpResponse {
            val nestBody =
                buildJsonObject {
                    put("deviceId", deviceId)
                    put("appId", "blue.catbird.android")
                    put("platform", "fcm")
                    put("nativeToken", fcmToken)
                }.toString().toByteArray(Charsets.UTF_8)
            val normalizedPds = pdsEndpoint.trim().trimEnd('/')
            val normalizedNest = nestGatewayEndpoint.trim().trimEnd('/')

            if (normalizedPds.isBlank() || normalizedPds.equals(normalizedNest, ignoreCase = true)) {
                return transport.executeHttp(
                    PlatformHttpRequest(
                        method = "POST",
                        url = "$normalizedNest/xrpc/blue.catbird.push.registerKey",
                        headers = listOf(PlatformHttpHeader("Content-Type", "application/json")),
                        body = nestBody,
                    ),
                )
            }

            // Direct-PDS login (`D2` / `Spec §6.2`): mint `com.atproto.server.getServiceAuth`
            // (`aud = did:web:api.catbird.blue`, `lxm = blue.catbird.push.registerKey`) on the
            // user's PDS, then register the FCM token at the Catbird push gateway (`nest`).
            val serviceAuthToken = mintPushGatewayServiceAuthToken(transport, normalizedPds, nestGatewayDid)
            if (serviceAuthToken != null) {
                return transport.executeHttp(
                    PlatformHttpRequest(
                        method = "POST",
                        url = "$normalizedNest/xrpc/blue.catbird.push.registerKey",
                        headers =
                            listOf(
                                PlatformHttpHeader("Content-Type", "application/json"),
                                PlatformHttpHeader("Authorization", "Bearer $serviceAuthToken"),
                            ),
                        body = nestBody,
                    ),
                )
            }

            // Fallback for custom/staging Nest gateway URLs where `pdsEndpoint` itself terminates `blue.catbird.push.registerKey`.
            return transport.executeHttp(
                PlatformHttpRequest(
                    method = "POST",
                    url = "$normalizedPds/xrpc/blue.catbird.push.registerKey",
                    headers = listOf(PlatformHttpHeader("Content-Type", "application/json")),
                    body = nestBody,
                ),
            )
        }

        private fun mintPushGatewayServiceAuthToken(
            transport: PlatformTransport,
            normalizedPds: String,
            nestGatewayDid: String,
        ): String? {
            val encodedAud = java.net.URLEncoder.encode(nestGatewayDid, Charsets.UTF_8.name())
            val serviceAuthResp =
                runCatching {
                    transport.executeHttp(
                        PlatformHttpRequest(
                            method = "GET",
                            url = "$normalizedPds/xrpc/com.atproto.server.getServiceAuth?aud=$encodedAud&lxm=blue.catbird.push.registerKey",
                            headers = listOf(PlatformHttpHeader("Accept", "application/json")),
                            body = null,
                        ),
                    )
                }.getOrNull()
            return if (serviceAuthResp != null && serviceAuthResp.status.toInt() in 200..299) {
                runCatching {
                    Json
                        .parseToJsonElement(serviceAuthResp.body.toString(Charsets.UTF_8))
                        .jsonObject["token"]
                        ?.jsonPrimitive
                        ?.contentOrNull
                }.getOrNull()?.takeIf { it.isNotBlank() }
            } else {
                null
            }
        }

        /**
         * Canonicalizes an ATProto DID identically to Rust `catbird_mls::normalize_account_did`:
         * strips `#fragment`, trims whitespace, lowercases `did` scheme + method, and lowercases
         * the method-specific identifier ONLY when `method == "web"` (preserving case for
         * `did:plc:`, `did:key:`, etc.).
         */
        fun normalizeAccountDid(did: String): String {
            val bare = did.trim().substringBefore('#').trim()
            if (bare.isEmpty()) return ""
            val parts = bare.split(':', limit = 3)
            if (parts.size < 3 || !parts[0].equals("did", ignoreCase = true)) {
                return bare
            }
            val scheme = parts[0].lowercase(java.util.Locale.ROOT)
            val method = parts[1].lowercase(java.util.Locale.ROOT)
            val methodSpecific = parts[2]
            if (method.isEmpty() || methodSpecific.isEmpty()) {
                return bare
            }
            val normalizedId =
                if (method == "web") {
                    methodSpecific.lowercase(java.util.Locale.ROOT)
                } else {
                    methodSpecific
                }
            return "$scheme:$method:$normalizedId"
        }

        fun accountDidHashHex(did: String): String {
            val normalized = normalizeAccountDid(did)
            return MessageDigest
                .getInstance("SHA-256")
                .digest(normalized.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }

        fun wipePreCutoverAndroidArtifacts(
            filesDir: File,
            databasesDir: File,
        ): Int {
            var deleted = 0
            if (databasesDir.exists()) {
                databasesDir.listFiles().orEmpty().forEach { candidate ->
                    val name = candidate.name
                    if (
                        name.startsWith("mls_database") ||
                        name.startsWith("mls_db") ||
                        (name.endsWith(".sqlite") && !name.startsWith("catbird_app.db"))
                    ) {
                        if (deleteRecursivelyCounting(candidate) > 0) {
                            deleted += 1
                        }
                    }
                }
            }

            val legacyMlsStateDir = File(filesDir, "mls-state")
            if (legacyMlsStateDir.exists()) {
                deleted += deleteRecursivelyCounting(legacyMlsStateDir)
            }

            val catbirdMlsDir = File(filesDir, "catbird-mls")
            if (catbirdMlsDir.exists()) {
                runCatching {
                    val report = wipePreCutoverLocalArtifacts(catbirdMlsDir.absolutePath)
                    deleted += report.removedFiles.size
                }
                catbirdMlsDir.listFiles().orEmpty().forEach { entry ->
                    val name = entry.name
                    if (
                        name == "accounts.json" ||
                        name.endsWith(".lease") ||
                        name.endsWith(".sqlite") ||
                        name.endsWith(".sqlite-wal") ||
                        name.endsWith(".sqlite-shm")
                    ) {
                        if (entry.delete()) {
                            deleted += 1
                        }
                    }
                }
            }

            return deleted
        }

        private fun deleteRecursivelyCounting(target: File): Int {
            if (!target.exists()) return 0
            var count = 0
            if (target.isDirectory) {
                target.listFiles().orEmpty().forEach { child ->
                    count += deleteRecursivelyCounting(child)
                }
            }
            if (target.delete()) {
                count += 1
            }
            return count
        }

        fun evaluateAccountSpacesEligibility(
            accountDid: String,
            pdsEndpoint: String,
            pdsSupportsSpaces: Boolean,
            grantedOauthScopes: List<String>,
        ): SpacesEligibilityStatus {
            val input =
                SpacesEligibilityInput(
                    accountDid = normalizeAccountDid(accountDid),
                    pdsEndpoint = pdsEndpoint,
                    pdsSupportsSpaces = pdsSupportsSpaces,
                    grantedOauthScopes = grantedOauthScopes,
                )
            // Space scopes use Rust-compatible parameter subsumption. Y-6 device records are
            // intentionally stricter: only their exact create-only collection grants qualify.
            return evaluateSpacesEligibilityPure(input)
        }

        internal fun scopeGranted(
            grantedScopes: List<String>,
            required: String,
            accountDid: String,
        ): Boolean {
            if (required.startsWith("space:") && '?' in required) {
                val family = required.substringBefore('?')
                val requiredQuery = required.substringAfter('?')
                val requiredPairs =
                    requiredQuery.split('&').mapNotNull { pair ->
                        val idx = pair.indexOf('=')
                        if (idx > 0) pair.substring(0, idx) to pair.substring(idx + 1) else null
                    }
                val canonicalAccountDid = normalizeAccountDid(accountDid)
                return grantedScopes.any { rawGrant ->
                    val grant = rawGrant.trim()
                    val qIdx = grant.indexOf('?')
                    if (qIdx <= 0) return@any false
                    val grantedFamily = grant.substring(0, qIdx)
                    val query = grant.substring(qIdx + 1)
                    if (grantedFamily != family || query.isEmpty()) return@any false

                    val decodedPairs = ArrayList<Pair<String, String>>()
                    for (pair in query.split('&')) {
                        val eqIdx = pair.indexOf('=')
                        if (eqIdx <= 0) return@any false
                        val key = pair.substring(0, eqIdx)
                        val rawVal = pair.substring(eqIdx + 1)
                        val value = decodeScopeQueryValue(rawVal) ?: return@any false
                        if (value.isEmpty()) return@any false
                        decodedPairs.add(key to value)
                    }
                    if (decodedPairs.none { (key, _) -> key == "action" }) {
                        for (action in SPACE_DEFAULT_ACTIONS) {
                            decodedPairs.add("action" to action)
                        }
                    }

                    val params = ArrayList<Pair<String, String>>()
                    var authority: String? = null
                    var skey: String? = null
                    for ((key, value) in decodedPairs) {
                        when (key) {
                            "authority" -> {
                                if (authority != null) return@any false
                                authority = value
                            }
                            "skey" -> {
                                if (skey != null) return@any false
                                skey = value
                            }
                            "collection" -> {
                                val validNsid =
                                    value == "*" ||
                                        value.all { ch ->
                                            ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '.' || ch == '-'
                                        }
                                if (!validNsid) return@any false
                            }
                            "action" -> {
                                if (value !in VALID_SPACE_RECORD_ACTIONS) return@any false
                            }
                            "manage" -> {
                                if (value !in VALID_SPACE_MANAGE_ACTIONS) return@any false
                            }
                            else -> return@any false
                        }
                        params.add(key to value)
                    }

                    val effectiveAuthority = authority ?: "self"
                    val anyAuthority = requiredPairs.contains("authority" to "*")
                    val authorityMatches =
                        if (anyAuthority) {
                            effectiveAuthority == "*"
                        } else {
                            effectiveAuthority == "self" ||
                                normalizeAccountDid(effectiveAuthority) == canonicalAccountDid ||
                                effectiveAuthority == "*"
                        }
                    if (!authorityMatches) return@any false

                    val personal = family == "space:blue.catbird.partridge.mailbox"
                    if (skey != null && skey != "*" && !(personal && skey == "self")) {
                        return@any false
                    }

                    requiredPairs.all { (reqKey, reqVal) ->
                        reqKey == "authority" ||
                            params.contains(reqKey to reqVal) ||
                            (reqKey == "collection" && params.contains("collection" to "*"))
                    }
                }
            }

            if (required.startsWith("repo:")) {
                val reqHasQuery = '?' in required
                val reqFamily = required.substringBefore('?')
                val reqActions =
                    if (reqHasQuery) {
                        required
                            .substringAfter('?')
                            .split('&')
                            .mapNotNull { pair ->
                                val idx = pair.indexOf('=')
                                if (idx > 0 && pair.substring(0, idx) == "action") {
                                    pair.substring(idx + 1).takeIf { it.isNotEmpty() }
                                } else {
                                    null
                                }
                            }.toSet()
                    } else {
                        ALL_REPO_RECORD_ACTIONS
                    }
                val exactCreateOnly = required in CREATE_ONLY_REPO_SCOPES

                return grantedScopes.any { rawGrant ->
                    val grant = rawGrant.trim()
                    if (grant == required) return@any true
                    if (grant == "repo:*") return@any !exactCreateOnly
                    val grantFamily = grant.substringBefore('?')
                    if (grantFamily != reqFamily && grantFamily != "repo:*") return@any false
                    if (exactCreateOnly && grantFamily != reqFamily) return@any false
                    if ('?' !in grant) {
                        // Bare `repo:<nsid>` grants create + update + delete on that collection.
                        return@any !exactCreateOnly
                    }
                    val grantQuery = grant.substringAfter('?')
                    if (grantQuery.isEmpty()) return@any false
                    val grantedActions = HashSet<String>()
                    for (pair in grantQuery.split('&')) {
                        val eqIdx = pair.indexOf('=')
                        if (eqIdx <= 0) return@any false
                        val key = pair.substring(0, eqIdx)
                        val value = pair.substring(eqIdx + 1)
                        if (key != "action" || value !in ALL_REPO_RECORD_ACTIONS) return@any false
                        grantedActions.add(value)
                    }
                    if (exactCreateOnly) grantedActions == reqActions else grantedActions.containsAll(reqActions)
                }
            }

            return grantedScopes.any { rawGrant ->
                val grant = rawGrant.trim()
                grant == required || (required == "atproto" && grant == "transition:generic")
            }
        }

        internal fun evaluateSpacesEligibilityPure(input: SpacesEligibilityInput): SpacesEligibilityStatus {
            if (!input.pdsSupportsSpaces) {
                return SpacesEligibilityStatus(
                    eligible = false,
                    blueskyDmsAvailable = true,
                    reason = SpacesUnavailableReason.PdsDoesNotSupportSpaces,
                    userMessage = "Encrypted chat is not yet available on your account server. Standard Bluesky DMs remain active.",
                )
            }
            val missing =
                REQUIRED_SPACES_OAUTH_SCOPES.filterNot { required ->
                    scopeGranted(input.grantedOauthScopes, required, input.accountDid)
                }
            if (missing.isNotEmpty()) {
                return SpacesEligibilityStatus(
                    eligible = false,
                    blueskyDmsAvailable = true,
                    reason = SpacesUnavailableReason.MissingOAuthScopes(missingScopes = missing),
                    userMessage =
                        "Approve encrypted chat permissions for your account to finish setup. " +
                            "Standard Bluesky DMs remain active.",
                )
            }
            return SpacesEligibilityStatus(
                eligible = true,
                blueskyDmsAvailable = true,
                reason = SpacesUnavailableReason.Available,
                userMessage = "Encrypted chat is available.",
            )
        }

        private val VALID_SPACE_RECORD_ACTIONS = setOf("read", "read_self", "create", "update", "delete")
        private val SPACE_DEFAULT_ACTIONS = listOf("read", "create", "update", "delete")
        private val VALID_SPACE_MANAGE_ACTIONS = setOf("create", "update", "delete")
        private val ALL_REPO_RECORD_ACTIONS = setOf("create", "update", "delete")
        private val CREATE_ONLY_REPO_SCOPES =
            setOf(
                "repo:blue.catbird.chat.device?action=create",
                "repo:blue.catbird.chat.deviceRevocation?action=create",
            )

        private fun decodeScopeQueryValue(raw: String): String? {
            val out = java.io.ByteArrayOutputStream(raw.length)
            var valid = true
            var i = 0
            while (i < raw.length && valid) {
                when (val ch = raw[i]) {
                    '+' -> out.write(' '.code)
                    '%' -> {
                        val decodedByte = decodePercentEncodedByte(raw, i)
                        if (decodedByte == null) {
                            valid = false
                        } else {
                            out.write(decodedByte)
                            i += 2
                        }
                    }
                    else -> out.write(ch.toString().toByteArray(Charsets.UTF_8))
                }
                i += 1
            }
            return if (valid) runCatching { out.toString(Charsets.UTF_8.name()) }.getOrNull() else null
        }

        private fun decodePercentEncodedByte(
            raw: String,
            percentIndex: Int,
        ): Int? {
            val hi = raw.getOrNull(percentIndex + 1)?.let { Character.digit(it, 16) } ?: -1
            val lo = raw.getOrNull(percentIndex + 2)?.let { Character.digit(it, 16) } ?: -1
            return if (hi >= 0 && lo >= 0) (hi shl 4) or lo else null
        }

        fun buildPushGatewaySigningPayload(
            gatewayDid: String,
            pushKeyId: String,
            accountDid: String,
            deviceId: String,
        ): ByteArray {
            val prefix = PUSH_GATEWAY_DOMAIN_TAG.toByteArray(Charsets.UTF_8)
            val body = "$gatewayDid\u0000$pushKeyId\u0000$accountDid\u0000$deviceId".toByteArray(Charsets.UTF_8)
            return ByteBuffer
                .allocate(prefix.size + body.size)
                .put(prefix)
                .put(body)
                .array()
        }

        fun stripDidFragment(did: String): String = normalizeAccountDid(did)

        fun canonicalDidEquals(
            a: String?,
            b: String?,
        ): Boolean {
            if (a == null || b == null) return false
            val left = normalizeAccountDid(a)
            val right = normalizeAccountDid(b)
            return left.isNotEmpty() && left == right
        }

        /**
         * Parses `#canonicalDatetime` ISO-8601 strings (including `.sssZ` millisecond
         * precision and standard RFC 3339 offsets) into UTC epoch milliseconds.
         */
        fun parseCanonicalDatetimeEpochMs(iso: String?): Long? {
            val cleaned = iso?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return runCatching { Instant.parse(cleaned).toEpochMilli() }.getOrNull()
        }

        fun isDeviceDormant(
            dormantAt: String?,
            lastActiveAt: String?,
            nowMs: Long = System.currentTimeMillis(),
        ): Boolean {
            val explicitDormantMs = parseCanonicalDatetimeEpochMs(dormantAt)
            if (explicitDormantMs != null && explicitDormantMs <= nowMs) {
                return true
            }
            val lastActiveMs = parseCanonicalDatetimeEpochMs(lastActiveAt)
            if (lastActiveMs != null && nowMs - lastActiveMs >= DEVICE_DORMANCY_THRESHOLD_MS) {
                return true
            }
            return false
        }

        internal fun mapRegisteredDevice(
            device: RegisteredDeviceInfo,
            nowMs: Long,
        ): OwnDeviceSummary {
            val lifecycle =
                when (device.status) {
                    "revoked" -> OwnDeviceLifecycleState.REVOKED
                    "pending_approval" -> OwnDeviceLifecycleState.PENDING_APPROVAL
                    "pds_only" -> OwnDeviceLifecycleState.PDS_ONLY
                    "witness_only" -> OwnDeviceLifecycleState.WITNESS_ANOMALY
                    "active" ->
                        if (isDeviceDormant(device.dormantAt, device.lastActiveAt, nowMs)) {
                            OwnDeviceLifecycleState.DORMANT
                        } else {
                            OwnDeviceLifecycleState.ACTIVE
                        }
                    else -> OwnDeviceLifecycleState.UNKNOWN
                }
            return OwnDeviceSummary(
                deviceId = device.deviceId,
                deviceName = device.deviceName?.trim()?.takeIf { it.isNotEmpty() },
                status = lifecycle,
                createdAt = device.createdAt.takeIf { it.isNotEmpty() },
                lastActiveAt = device.lastActiveAt,
                dormantAt = device.dormantAt,
                isCurrentDevice = device.isCurrentDevice,
                unrecognized = device.unrecognized,
            )
        }

        fun isPendingDeviceAccessError(error: Throwable?): Boolean {
            if (error == null) return false
            if (error.javaClass.simpleName.equals("PendingDeviceAccess", ignoreCase = true)) {
                return true
            }
            return isPendingDeviceAccessMessage(error.message)
        }

        fun isPendingDeviceAccessMessage(message: String?): Boolean {
            val text = message?.trim().orEmpty()
            if (text.isEmpty()) return false
            return text.contains("PendingDeviceAccess", ignoreCase = true) ||
                text.contains("DevicePendingApproval", ignoreCase = true) ||
                text.contains("pending_approval", ignoreCase = true)
        }

        private val SPACE_LOCATOR_DID_REGEX = Regex("^did:[a-z0-9]+:[A-Za-z0-9._:%-]+$")
        private val SPACE_LOCATOR_CID_REGEX = Regex("^[A-Za-z0-9_-]+$")

        internal data class SpaceBlobLocator(
            val spaceUri: String,
            val repoDid: String,
            val cid: String,
        )

        internal fun parseSpaceBlobLocator(raw: String): SpaceBlobLocator? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val parts = trimmed.split('|')
            if (parts.size != 3) return null
            if (parts.any { it != it.trim() }) return null
            return validateSpaceBlobLocatorParts(parts[0], parts[1], parts[2])
        }

        internal fun validateSpaceBlobLocatorParts(
            spaceUri: String,
            repoDid: String,
            cid: String,
        ): SpaceBlobLocator? {
            val s = spaceUri.trim()
            val r = repoDid.trim()
            val c = cid.trim()
            if (s.isEmpty() || r.isEmpty() || c.isEmpty()) return null
            if (!s.startsWith("at://") || s.length <= "at://".length) return null
            val afterScheme = s.removePrefix("at://")
            if (afterScheme.startsWith("/") || s.any { it.isWhitespace() || it.isISOControl() || it == '|' }) {
                return null
            }
            if (!SPACE_LOCATOR_DID_REGEX.matches(r)) return null
            if (!SPACE_LOCATOR_CID_REGEX.matches(c)) return null
            return SpaceBlobLocator(spaceUri = s, repoDid = r, cid = c)
        }
    }
}

internal class OutboxDrainCoalescer {
    private val lock = Any()
    private var isDraining: Boolean = false
    private var needsAnotherPass: Boolean = false
    private var isSuspended: Boolean = false

    fun setSuspended(suspended: Boolean) {
        synchronized(lock) {
            isSuspended = suspended
            if (suspended) {
                needsAnotherPass = false
            }
        }
    }

    fun requestDrain(isHandleClosed: () -> Boolean): Boolean {
        synchronized(lock) {
            if (isSuspended || isHandleClosed()) {
                return false
            }
            if (isDraining) {
                needsAnotherPass = true
                return false
            }
            isDraining = true
            needsAnotherPass = false
            return true
        }
    }

    fun beginFirstIteration(isHandleClosed: () -> Boolean): Boolean {
        synchronized(lock) {
            if (isSuspended || isHandleClosed()) {
                isDraining = false
                needsAnotherPass = false
                return false
            }
            needsAnotherPass = false
            return true
        }
    }

    fun completeAndShouldRepeat(isHandleClosed: () -> Boolean): Boolean {
        synchronized(lock) {
            if (isSuspended || isHandleClosed() || !needsAnotherPass) {
                isDraining = false
                needsAnotherPass = false
                return false
            }
            needsAnotherPass = false
            return true
        }
    }
}
