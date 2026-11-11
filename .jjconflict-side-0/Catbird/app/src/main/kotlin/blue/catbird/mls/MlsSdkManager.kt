package blue.catbird.mls

import android.content.Context
import blue.catbird.data.auth.AndroidGatewaySessionStore
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.local.db.entity.ConversationEntity
import blue.catbird.data.local.db.entity.MemberEntity
import blue.catbird.data.local.db.entity.MembershipEventEntity
import blue.catbird.data.local.db.entity.MessageEntity
import blue.catbird.data.local.db.entity.ReactionEntity
import blue.catbird.data.settings.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import timber.log.Timber
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Date
import java.util.UUID
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton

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
    private val transportFactory: (homeDsEndpoint: String, manager: MlsSdkManager) -> AndroidPlatformTransport,
    private val mlsOptInReader: () -> Boolean,
    private val mlsOptInWriter: (Boolean) -> Unit,
    private val sessionDidProvider: () -> String?,
) {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        keyStore: AndroidKeyStoreBridge,
        okHttpClient: OkHttpClient,
        settingsRepository: SettingsRepository,
        sessionManager: SessionManager,
        gatewaySessionStore: AndroidGatewaySessionStore,
    ) : this(
        filesDir = context.applicationContext.filesDir,
        databasesDir = context.applicationContext.getDatabasePath("catbird_app.db").parentFile
            ?: File(context.applicationContext.applicationInfo.dataDir, "databases"),
        keyStore = keyStore,
        transportFactory = { homeDs, mgr ->
            AndroidPlatformTransport(
                okHttpClient = okHttpClient,
                authHeaderProvider = {
                    val did = mgr.currentDidOrNull() ?: sessionManager.getSession()?.did
                    val token = gatewaySessionStore.peekSession(did)
                        ?: sessionManager.getSession()?.gatewaySessionId
                        ?: sessionManager.getSession()?.accessToken
                    token?.takeIf { it.isNotBlank() }?.let { "Bearer $it" }
                },
                defaultHomeDsEndpoint = homeDs,
                pdsEndpointProvider = { mgr.currentPdsEndpoint() },
                homeDsDidProvider = { mgr.currentHomeDsDid() },
                actorDeviceIdProvider = { mgr.currentActorDeviceIdOrNull() },
            )
        },
        mlsOptInReader = { settingsRepository.mlsChatEnabled },
        mlsOptInWriter = { enabled -> settingsRepository.mlsChatEnabled = enabled },
        sessionDidProvider = {
            gatewaySessionStore.peekSession(null)?.let { sessionManager.getSession()?.did }
                ?: sessionManager.getSession()?.did
        },
    )

    private val clientLock = Any()
    private var activeClient: CatbirdMlsClientInterface? = null
    internal var testClientFactory: ((CatbirdMlsClientConfig, PlatformKeyStore, PlatformTransport, PlatformChangeObserver?) -> CatbirdMlsClientInterface)? = null
    private var activeTransport: AndroidPlatformTransport? = null
    private var activeDid: String? = null
    private var activePdsEndpoint: String = DEFAULT_PDS_ENDPOINT
    private var activeHomeDsDid: String = DEFAULT_HOME_DS_DID
    private var activeHomeDsEndpoint: String = DEFAULT_HOME_DS_ENDPOINT
    private var latestFcmToken: String? = null
    private var preCutoverWiped: Boolean = false

    private val outboxDrainCoalescer = OutboxDrainCoalescer()
    private val outboxDrainExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "catbird-mls-outbox-drain").apply { isDaemon = true }
    }

    private val _mlsEnabledFlow = MutableStateFlow(mlsOptInReader())
    val mlsEnabledFlow: StateFlow<Boolean> = _mlsEnabledFlow.asStateFlow()

    private val _spacesStatusFlow = MutableStateFlow(
        SpacesEligibilityStatus(
            eligible = false,
            blueskyDmsAvailable = true,
            reason = SpacesUnavailableReason.PdsDoesNotSupportSpaces,
            userMessage = "ATProto Spaces is required for encrypted MLS chat. Bluesky DMs remain active.",
        )
    )
    val spacesStatusFlow: StateFlow<SpacesEligibilityStatus> = _spacesStatusFlow.asStateFlow()

    private val _conversationsFlow = MutableStateFlow<List<ConversationEntity>>(emptyList())
    val conversationsFlow: StateFlow<List<ConversationEntity>> = _conversationsFlow.asStateFlow()

    private val _requestsFlow = MutableStateFlow<List<RequestRow>>(emptyList())
    val requestsFlow: StateFlow<List<RequestRow>> = _requestsFlow.asStateFlow()

    private val _messagesByConvoFlow = MutableStateFlow<Map<String, List<MessageEntity>>>(emptyMap())
    private val _membersByConvoFlow = MutableStateFlow<Map<String, List<MemberEntity>>>(emptyMap())
    private val _reactionsByConvoFlow = MutableStateFlow<Map<String, List<ReactionEntity>>>(emptyMap())
    private val _membershipEventsByConvoFlow =
        MutableStateFlow<Map<String, List<MembershipEventEntity>>>(emptyMap())

    private val _labyrinthStatusFlow = MutableStateFlow(
        LabyrinthBackupStatus(
            backupEnabled = false,
            mailboxSpaceUri = "",
            hasRecoveryCode = false,
            hasPasskeyPrf = false,
            epochSeq = 0uL,
            activeDeviceIds = emptyList(),
            recoveryMethodStale = false,
            rotationExclusions = emptyList(),
            pendingDirectoryEpoch = null,
            directoryPublicationStalled = false,
            directoryPublicationRetryCount = 0uL,
            directoryPublicationError = null,
        )
    )
    val labyrinthStatusFlow: StateFlow<LabyrinthBackupStatus> = _labyrinthStatusFlow.asStateFlow()

    private val changeObserver = object : PlatformChangeObserver {
        override fun onChange(event: PlatformChangeEvent) {
            when (event) {
                is PlatformChangeEvent.ConversationsUpdated,
                is PlatformChangeEvent.RequestsUpdated,
                is PlatformChangeEvent.Resumed,
                -> refreshStateFromSdk(conversationId = null)

                is PlatformChangeEvent.MessagesUpdated ->
                    refreshStateFromSdk(conversationId = event.conversationId)

                is PlatformChangeEvent.GroupMetadataUpdated ->
                    refreshStateFromSdk(conversationId = event.conversationId)

                is PlatformChangeEvent.LabyrinthStatusChanged ->
                    refreshLabyrinthStatus()

                is PlatformChangeEvent.SpacesEligibilityChanged,
                is PlatformChangeEvent.Backgrounded,
                -> Unit
            }
        }
    }

    fun isMlsChatEnabled(): Boolean = mlsOptInReader()

    fun setMlsChatEnabled(enabled: Boolean) {
        mlsOptInWriter(enabled)
        _mlsEnabledFlow.value = enabled
        if (!enabled) {
            closeActiveClient()
        } else {
            val did = activeDid ?: sessionDidProvider()
            if (!did.isNullOrBlank()) {
                openClientIfEligible(did)
            }
        }
    }

    internal fun currentDidOrNull(): String? =
        synchronized(clientLock) { activeDid } ?: sessionDidProvider()

    internal fun currentPdsEndpoint(): String =
        synchronized(clientLock) { activePdsEndpoint }

    internal fun currentHomeDsDid(): String =
        stripDidFragment(synchronized(clientLock) { activeHomeDsDid })

    internal fun currentActorDeviceIdOrNull(): String? {
        val did = currentDidOrNull() ?: return null
        return getOrCreateDeviceId(did)
    }

    fun storageRootPath(): String = File(filesDir, "catbird-mls").absolutePath

    fun pushFetchTransportOrNull(): PushFetchTransport? = synchronized(clientLock) {
        activeTransport ?: if (isMlsChatEnabled()) transportFactory(activeHomeDsEndpoint, this) else null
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
     * Called when an authenticated session is restored or activated.
     * Under `ctl #2`, when `isMlsChatEnabled() == false`, performs zero network
     * calls and creates zero SQLite files.
     */
    fun onAccountSessionAvailable(
        did: String,
        pdsEndpoint: String = DEFAULT_PDS_ENDPOINT,
        pdsSupportsSpaces: Boolean = isKnownSpacesCapablePds(pdsEndpoint),
        grantedScopes: List<String> = REQUIRED_SPACES_OAUTH_SCOPES,
        homeDsDid: String = DEFAULT_HOME_DS_DID,
        homeDsEndpoint: String = DEFAULT_HOME_DS_ENDPOINT,
    ) {
        ensurePreCutoverWipeOnce()
        val normalizedDid = did.trim()
        synchronized(clientLock) {
            if (activeDid != null && activeDid != normalizedDid) {
                closeActiveClientLocked()
            }
            activeDid = normalizedDid
            activePdsEndpoint = pdsEndpoint
            activeHomeDsDid = stripDidFragment(homeDsDid)
            activeHomeDsEndpoint = homeDsEndpoint
        }

        val eligibility = evaluateAccountSpacesEligibility(
            accountDid = normalizedDid,
            pdsEndpoint = pdsEndpoint,
            pdsSupportsSpaces = pdsSupportsSpaces,
            grantedOauthScopes = grantedScopes,
        )
        _spacesStatusFlow.value = eligibility

        if (!isMlsChatEnabled() || !eligibility.eligible) {
            return
        }

        openClientIfEligible(normalizedDid)
    }

    private fun openClientIfEligible(did: String): CatbirdMlsClientInterface? {
        if (!isMlsChatEnabled()) return null
        if (!_spacesStatusFlow.value.eligible) return null

        synchronized(clientLock) {
            activeClient?.let { return it }
            val storageDir = File(filesDir, "catbird-mls").apply { mkdirs() }
            val deviceId = getOrCreateDeviceId(did)
            val transport = transportFactory(activeHomeDsEndpoint, this)
            val config = CatbirdMlsClientConfig(
                storageRoot = storageDir.absolutePath,
                accountDid = did,
                deviceId = deviceId,
                homeDsDid = stripDidFragment(activeHomeDsDid),
                homeDsEndpoint = activeHomeDsEndpoint,
                pdsEndpoint = activePdsEndpoint,
            )
            return runCatching {
                val client = testClientFactory?.invoke(config, keyStore, transport, changeObserver)
                    ?: CatbirdMlsClient.open(
                        config = config,
                        keystore = keyStore,
                        transport = transport,
                        observer = changeObserver,
                    )
                activeTransport = transport
                activeClient = client
                setOutboxDrainSuspended(false)
                client
            }.onSuccess {
                refreshStateFromSdk(conversationId = null)
                refreshLabyrinthStatus()
                scheduleBackgroundOutboxDrain()
                latestFcmToken?.let { token -> registerFcmTokenBestEffort(token) }
            }.onFailure { err ->
                Timber.w(err, "CatbirdMlsClient.open unavailable or failed for %s", did)
            }.getOrNull()
        }
    }

    fun clientOrNull(): CatbirdMlsClientInterface? = synchronized(clientLock) { activeClient }

    fun prepareForBackground() {
        setOutboxDrainSuspended(true)
        val client = synchronized(clientLock) { activeClient } ?: return
        runCatching { client.prepareForBackground() }
            .onFailure { Timber.w(it, "prepareForBackground failed") }
    }

    fun resumeFromBackground() {
        if (!isMlsChatEnabled()) return
        val client = synchronized(clientLock) { activeClient }
        if (client != null) {
            runCatching { client.resumeFromBackground() }
                .onSuccess {
                    setOutboxDrainSuspended(false)
                    refreshStateFromSdk(conversationId = null)
                    scheduleBackgroundOutboxDrain()
                }
                .onFailure { Timber.w(it, "resumeFromBackground failed") }
        } else {
            val did = activeDid ?: sessionDidProvider()
            if (!did.isNullOrBlank()) {
                if (openClientIfEligible(did) != null) {
                    scheduleBackgroundOutboxDrain()
                }
            }
        }
    }

    fun closeActiveClient() {
        synchronized(clientLock) {
            closeActiveClientLocked()
        }
    }

    private fun closeActiveClientLocked() {
        setOutboxDrainSuspended(true)
        runCatching { activeTransport?.disconnectRealtimeStream() }
        runCatching { activeClient?.prepareForBackground() }
        runCatching { (activeClient as? AutoCloseable)?.close() }
        activeClient = null
        activeTransport = null
        _conversationsFlow.value = emptyList()
        _requestsFlow.value = emptyList()
        _messagesByConvoFlow.value = emptyMap()
    }

    fun purgeAccountState(did: String) {
        synchronized(clientLock) {
            if (activeDid?.equals(did.trim(), ignoreCase = true) == true) {
                closeActiveClientLocked()
                activeDid = null
            }
        }
        val hash = accountDidHashHex(did)
        keyStore.deleteAccountKeys(hash)
        val storageDir = File(filesDir, "catbird-mls")
        if (storageDir.exists()) {
            for (suffix in listOf(".db", ".db-wal", ".db-shm")) {
                File(storageDir, "$hash$suffix").delete()
            }
        }
    }

    fun observeConversationsForOwner(ownerDid: String): Flow<List<ConversationEntity>> =
        conversationsFlow.map { rows ->
            rows.filter { it.currentUserDID.equals(ownerDid, ignoreCase = true) }
        }

    fun observeConversation(conversationId: String): Flow<ConversationEntity?> =
        conversationsFlow.map { rows -> rows.firstOrNull { it.conversationID == conversationId } }

    fun observeMessages(conversationId: String): Flow<List<MessageEntity>> =
        _messagesByConvoFlow.map { map -> map[conversationId].orEmpty() }

    fun observeMembers(conversationId: String): Flow<List<MemberEntity>> =
        _membersByConvoFlow.map { map -> map[conversationId].orEmpty() }

    fun observeReactions(conversationId: String): Flow<List<ReactionEntity>> =
        _reactionsByConvoFlow.map { map -> map[conversationId].orEmpty() }

    fun observeMembershipEvents(conversationId: String): Flow<List<MembershipEventEntity>> =
        _membershipEventsByConvoFlow.map { map -> map[conversationId].orEmpty() }

    fun getConversationSnapshot(conversationId: String): ConversationEntity? =
        _conversationsFlow.value.firstOrNull { it.conversationID == conversationId }

    fun getMessagesSnapshot(conversationId: String, limit: Int = 100): List<MessageEntity> {
        val did = activeDid ?: sessionDidProvider() ?: ""
        val client = clientOrNull()
        if (client != null) {
            val loaded = runCatching {
                client.listMessages(conversationId, beforeSeq = null, limit = limit.coerceIn(1, 500).toUInt())
                    .map { MessageEntity.fromSdkRow(it, did) }
            }.getOrNull()
            if (loaded != null) {
                _messagesByConvoFlow.value = _messagesByConvoFlow.value + (conversationId to loaded)
                return loaded
            }
        }
        return _messagesByConvoFlow.value[conversationId].orEmpty()
    }

    fun getMembersSnapshot(conversationId: String): List<MemberEntity> {
        val did = activeDid ?: sessionDidProvider() ?: ""
        val client = clientOrNull()
        if (client != null) {
            val treeDids = runCatching { client.listMembers(conversationId) }.getOrNull()
            if (!treeDids.isNullOrEmpty()) {
                val existingByDid = _membersByConvoFlow.value[conversationId]
                    .orEmpty()
                    .associateBy { it.did.lowercase() }
                val now = Date()
                val merged = treeDids.distinct().mapIndexed { idx, memberDid ->
                    val prev = existingByDid[memberDid.lowercase()]
                    prev?.copy(leafIndex = idx, isActive = true, removedAt = null)
                        ?: MemberEntity(
                            memberID = "$conversationId:$memberDid",
                            conversationID = conversationId,
                            currentUserDID = did,
                            did = memberDid,
                            leafIndex = idx,
                            addedAt = now,
                            updatedAt = now,
                            role = if (memberDid.equals(did, ignoreCase = true)) {
                                MemberEntity.ROLE_ADMIN
                            } else {
                                MemberEntity.ROLE_MEMBER
                            },
                        )
                }
                _membersByConvoFlow.value = _membersByConvoFlow.value + (conversationId to merged)
                return merged
            }
        }
        return _membersByConvoFlow.value[conversationId].orEmpty()
    }

    fun sync(): UInt {
        val client = clientOrNull() ?: return 0u
        val synced = client.sync()
        refreshStateFromSdk(conversationId = null)
        if (synced > 0u) {
            scheduleBackgroundOutboxDrain()
        }
        return synced
    }

    fun refreshStateFromSdk(conversationId: String? = null) {
        val client = clientOrNull() ?: return
        val did = activeDid ?: sessionDidProvider() ?: return
        runCatching {
            val convos = client.listConversations(beforeUpdatedMs = null, limit = 200u).map { row ->
                val meta = runCatching { client.getGroupMetadata(row.conversationId) }.getOrNull()
                ConversationEntity.fromSdkRow(row, currentUserDid = did, metadata = meta)
            }
            _conversationsFlow.value = convos
            _requestsFlow.value = client.listRequests(consentFilter = "incomingPending")
            if (conversationId != null) {
                getMessagesSnapshot(conversationId)
                getMembersSnapshot(conversationId)
            }
        }.onFailure { err ->
            Timber.w(err, "refreshStateFromSdk failed")
        }
    }

    fun refreshLabyrinthStatus() {
        val client = clientOrNull() ?: return
        runCatching {
            _labyrinthStatusFlow.value = client.labyrinthStatus()
        }.onFailure { err ->
            Timber.w(err, "labyrinthStatus failed")
        }
    }

    fun sendTextMessage(
        conversationId: String,
        text: String,
        replyToMessageId: String? = null,
    ): MessageEntity {
        val payload = MLSMessagePayload(
            version = 1,
            messageType = "text",
            text = text,
            replyTo = replyToMessageId?.let { MLSReplyRef(messageId = it) },
        )
        return sendPayloadJson(conversationId, payloadJsonSerializer.encodeToString(payload))
    }

    fun sendPayloadJson(conversationId: String, plaintextJson: String): MessageEntity {
        val client = clientOrNull()
            ?: throw IllegalStateException("MLS chat is disabled or Spaces is unavailable")
        val did = activeDid ?: sessionDidProvider() ?: ""
        val msgId = UUID.randomUUID().toString().lowercase()
        val row = client.sendMessage(conversationId, msgId, plaintextJson)
        val entity = MessageEntity.fromSdkRow(row, did)
        refreshStateFromSdk(conversationId = conversationId)
        scheduleBackgroundOutboxDrain()
        return entity
    }

    fun sendReaction(conversationId: String, messageId: String, emoji: String, remove: Boolean = false) {
        val did = activeDid ?: sessionDidProvider() ?: ""
        val action = if (remove) "remove" else "add"
        val reactionJson = buildJsonObject {
            put("version", 1)
            put("messageType", "reaction")
            put("messageId", messageId)
            put("emoji", emoji)
            put("action", action)
            put("text", emoji)
        }.toString()
        runCatching { clientOrNull()?.sendMessage(conversationId, UUID.randomUUID().toString().lowercase(), reactionJson) }
            .onSuccess { if (it != null) scheduleBackgroundOutboxDrain() }
        val existing = _reactionsByConvoFlow.value[conversationId].orEmpty()
        val next = if (remove) {
            existing.filterNot { it.messageId == messageId && it.senderDid == did && it.emoji == emoji }
        } else {
            existing.filterNot { it.messageId == messageId && it.senderDid == did && it.emoji == emoji } +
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
        _reactionsByConvoFlow.value = _reactionsByConvoFlow.value + (conversationId to next)
    }

    fun createConversation(memberDids: List<String>, title: String? = null): ConversationEntity {
        val client = clientOrNull()
            ?: throw IllegalStateException("MLS chat is disabled or Spaces is unavailable")
        val did = activeDid ?: sessionDidProvider() ?: ""
        val peers = memberDids.map { it.trim() }.filter { it.isNotBlank() && !it.equals(did, ignoreCase = true) }
        val convoId = UUID.randomUUID().toString().lowercase()
        val resolvedTitle = title ?: if (peers.size == 1) null else "Group Chat"
        val row = client.createGroup(
            conversationId = convoId,
            sequencerDid = stripDidFragment(activeHomeDsDid),
            memberDids = peers,
            title = resolvedTitle,
            description = null,
        )
        val treeDids = runCatching { client.listMembers(row.conversationId) }.getOrNull().orEmpty()
        val effectiveMemberDids = if (treeDids.isNotEmpty()) treeDids else (listOf(did) + peers).distinct()
        val now = Date()
        val seededMembers = effectiveMemberDids.mapIndexed { idx, memberDid ->
            MemberEntity(
                memberID = "${row.conversationId}:$memberDid",
                conversationID = row.conversationId,
                currentUserDID = did,
                did = memberDid,
                leafIndex = idx,
                addedAt = now,
                updatedAt = now,
                role = if (memberDid.equals(did, ignoreCase = true)) MemberEntity.ROLE_ADMIN else MemberEntity.ROLE_MEMBER,
            )
        }
        _membersByConvoFlow.value = _membersByConvoFlow.value + (row.conversationId to seededMembers)
        refreshStateFromSdk(conversationId = row.conversationId)
        scheduleBackgroundOutboxDrain()
        return ConversationEntity.fromSdkRow(row, did)
    }

    fun addMembers(conversationId: String, dids: List<String>) {
        val client = clientOrNull()
            ?: throw IllegalStateException("MLS chat is disabled or Spaces is unavailable")
        val ownerDid = activeDid ?: sessionDidProvider() ?: ""
        val normalizedPeers = dids.map { it.trim() }.filter { it.isNotBlank() && !it.equals(ownerDid, ignoreCase = true) }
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
                )
            )
        }
        _membershipEventsByConvoFlow.value = _membershipEventsByConvoFlow.value + (conversationId to events)
        getMembersSnapshot(conversationId)
        refreshStateFromSdk(conversationId = conversationId)
    }

    fun removeMembers(conversationId: String, dids: List<String>) {
        val client = clientOrNull()
            ?: throw IllegalStateException("MLS chat is disabled or Spaces is unavailable")
        for (targetDid in dids) {
            client.removeGroupMember(MemberRole.ADMIN, conversationId, targetDid)
        }
        val ownerDid = activeDid ?: sessionDidProvider() ?: ""
        val now = Date()
        val updated = _membersByConvoFlow.value[conversationId].orEmpty().map { m ->
            if (m.did in dids) m.copy(isActive = false, removedAt = now, updatedAt = now) else m
        }
        _membersByConvoFlow.value = _membersByConvoFlow.value + (conversationId to updated)
        val events = _membershipEventsByConvoFlow.value[conversationId].orEmpty() + dids.map { removedDid ->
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
        refreshStateFromSdk(conversationId = conversationId)
    }

    fun leaveConversation(conversationId: String) {
        val selfDid = activeDid ?: sessionDidProvider()
        val client = clientOrNull()
        if (client != null && !selfDid.isNullOrBlank()) {
            val pendingReq = runCatching {
                client.listRequests(consentFilter = null).firstOrNull { req ->
                    (req.conversationId == conversationId || req.requestId == conversationId) &&
                        (req.consent == "incomingPending" || req.consent == "outgoingPending" ||
                            req.consent == "incoming_pending" || req.consent == "outgoing_pending")
                }
            }.getOrNull() ?: _requestsFlow.value.firstOrNull {
                it.conversationId == conversationId || it.requestId == conversationId
            }

            runCatching {
                if (pendingReq != null) {
                    client.declineDirectRequest(pendingReq.requestId)
                } else {
                    client.removeGroupMember(MemberRole.ADMIN, conversationId, selfDid)
                }
            }.onFailure { err ->
                Timber.w(err, "leaveConversation SDK call failed for %s", conversationId)
            }
            markConversationLeftLocal(conversationId, selfDid)
        }
        refreshStateFromSdk(conversationId = null)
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
        refreshStateFromSdk(conversationId = null)
    }

    fun updateGroupMetadata(conversationId: String, title: String?, description: String?) {
        val client = clientOrNull()
            ?: throw IllegalStateException("MLS chat is disabled or Spaces is unavailable")
        val current = getConversationSnapshot(conversationId)
        client.updateGroupMetadata(
            conversationId = conversationId,
            title = title ?: current?.title ?: "",
            description = description ?: current?.description ?: "",
            spaceAvatar = null,
        )
        refreshStateFromSdk(conversationId = conversationId)
    }

    fun markConversationRead(conversationId: String) {
        val msgs = _messagesByConvoFlow.value[conversationId].orEmpty()
        val maxSeq = msgs.maxOfOrNull { it.sequenceNumber }
            ?: getConversationSnapshot(conversationId)?.lastSyncedSeq
            ?: return
        runCatching { clientOrNull()?.acknowledgeEntriesUpTo(conversationId, maxSeq) }
        refreshStateFromSdk(conversationId = conversationId)
    }

    fun peekMessagesSnapshot(conversationId: String): List<MessageEntity> =
        _messagesByConvoFlow.value[conversationId].orEmpty()

    fun observeActiveMembers(conversationId: String): Flow<List<MemberEntity>> =
        observeMembers(conversationId).map { list -> list.filter { it.isActive } }

    fun observeAdminMembers(conversationId: String): Flow<List<MemberEntity>> =
        observeMembers(conversationId).map { list ->
            list.filter { it.isActive && it.role == MemberEntity.ROLE_ADMIN }
        }

    fun getActiveMembersSnapshot(conversationId: String): List<MemberEntity> =
        getMembersSnapshot(conversationId).filter { it.isActive }

    fun getMemberSnapshot(conversationId: String, did: String): MemberEntity? =
        getMembersSnapshot(conversationId).firstOrNull { it.did == did }

    fun updateMemberRoleLocal(
        conversationId: String,
        memberDid: String,
        role: String,
        actorDid: String,
        eventType: String,
    ) {
        val now = Date()
        val epoch = getConversationSnapshot(conversationId)?.epoch ?: 0L
        val updated = _membersByConvoFlow.value[conversationId].orEmpty().map { m ->
            if (m.did == memberDid) m.copy(role = role, updatedAt = now) else m
        }
        _membersByConvoFlow.value = _membersByConvoFlow.value + (conversationId to updated)
        val event = MembershipEventEntity(
            conversationID = conversationId,
            currentUserDID = actorDid,
            memberDID = memberDid,
            actorDID = actorDid,
            eventType = eventType,
            timestamp = now,
            epoch = epoch,
        )
        _membershipEventsByConvoFlow.value = _membershipEventsByConvoFlow.value +
            (conversationId to (_membershipEventsByConvoFlow.value[conversationId].orEmpty() + event))
    }

    fun deactivateMemberLocal(
        conversationId: String,
        memberDid: String,
        actorDid: String,
        eventType: String,
    ) {
        val now = Date()
        val epoch = getConversationSnapshot(conversationId)?.epoch ?: 0L
        val updated = _membersByConvoFlow.value[conversationId].orEmpty().map { m ->
            if (m.did == memberDid) m.copy(isActive = false, removedAt = now, updatedAt = now) else m
        }
        _membersByConvoFlow.value = _membersByConvoFlow.value + (conversationId to updated)
        val event = MembershipEventEntity(
            conversationID = conversationId,
            currentUserDID = actorDid,
            memberDID = memberDid,
            actorDID = actorDid,
            eventType = eventType,
            timestamp = now,
            epoch = epoch,
        )
        _membershipEventsByConvoFlow.value = _membershipEventsByConvoFlow.value +
            (conversationId to (_membershipEventsByConvoFlow.value[conversationId].orEmpty() + event))
    }

    fun markConversationLeftLocal(conversationId: String, actorDid: String) {
        val now = Date()
        _conversationsFlow.value = _conversationsFlow.value.map { c ->
            if (c.conversationID == conversationId) c.copy(isActive = false, updatedAt = now) else c
        }
        deactivateMemberLocal(conversationId, actorDid, actorDid, MembershipEventEntity.EVENT_LEFT)
    }

    fun updateMutedUntil(conversationId: String, mutedUntil: Long?) {
        val now = Date()
        _conversationsFlow.value = _conversationsFlow.value.map { c ->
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
        _conversationsFlow.value = _conversationsFlow.value.map { c ->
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
        val matching = _requestsFlow.value.firstOrNull {
            it.conversationId == conversationId || it.requestId == conversationId
        }
        acceptRequest(matching?.requestId ?: conversationId)
    }

    // -- Labyrinth Backup & Restore ------------------------------------------

    fun enableLabyrinthBackup(mailboxSpaceUri: String): LabyrinthBackupStatus? {
        val client = clientOrNull() ?: return null
        val status = client.labyrinthStatus().copy(
            backupEnabled = true,
            mailboxSpaceUri = mailboxSpaceUri,
        )
        _labyrinthStatusFlow.value = status
        return status
    }

    fun setupRecoveryCode(): String? {
        val client = clientOrNull() ?: return null
        val code = client.setupRecoveryCode()
        refreshLabyrinthStatus()
        scheduleBackgroundOutboxDrain()
        return code
    }

    fun restoreWithRecoveryCode(code: String): LabyrinthBackupStatus {
        val client = clientOrNull()
            ?: throw IllegalStateException("MLS client must be active before restoring Labyrinth history")
        val status = client.restoreWithRecoveryCode(code)
        _labyrinthStatusFlow.value = status
        refreshStateFromSdk(conversationId = null)
        scheduleBackgroundOutboxDrain()
        return status
    }

    fun registerPasskeyPrf(credentialId: ByteArray, prfOutput32: ByteArray) {
        val client = clientOrNull()
            ?: throw IllegalStateException("MLS client must be active before registering Passkey PRF")
        client.registerPasskeyPrf(credentialId, prfOutput32)
        refreshLabyrinthStatus()
        scheduleBackgroundOutboxDrain()
    }

    fun initiateOtcPairing(): OtcPairingOffer {
        val client = clientOrNull()
            ?: throw IllegalStateException("MLS client must be active before initiating OTC pairing")
        return client.initiateOtcPairing()
    }

    fun completeOtcPairing(sixDigitCode: String): OtcPairingCompletion {
        val client = clientOrNull()
            ?: throw IllegalStateException("MLS client must be active before completing OTC pairing")
        val result = client.completeOtcPairing(sixDigitCode)
        refreshLabyrinthStatus()
        scheduleBackgroundOutboxDrain()
        return result
    }

    fun revokeLabyrinthDevice(targetDeviceId: String): ULong {
        val client = clientOrNull()
            ?: throw IllegalStateException("MLS client must be active before revoking a device")
        val status = client.revokeLabyrinthDevice(targetDeviceId)
        _labyrinthStatusFlow.value = status
        return status.epochSeq
    }

    fun listPendingLabyrinthQueue(
        conversationId: String? = null,
        limit: UInt = 100u,
    ): List<QueuedLabyrinthArchivePayload> {
        val client = clientOrNull() ?: return emptyList()
        return client.listPendingLabyrinthQueue(conversationId, limit)
    }

    fun flushLabyrinthQueue(): UInt {
        val client = clientOrNull()
            ?: throw IllegalStateException("MLS client must be active before flushing Labyrinth queue")
        return client.flushLabyrinthQueue()
    }

    fun rescueConversationOnKick(conversationId: String): UInt {
        val client = clientOrNull()
            ?: throw IllegalStateException("MLS client must be active before rescuing conversation history")
        return client.rescueConversationOnKick(conversationId)
    }

    fun restoreConversationFromOwnerMailbox(conversationId: String): UInt {
        val client = clientOrNull()
            ?: throw IllegalStateException("MLS client must be active before restoring conversation history")
        val restored = client.restoreConversationFromOwnerMailbox(conversationId)
        if (restored > 0u) {
            refreshStateFromSdk(conversationId = conversationId)
        }
        return restored
    }

    private fun setOutboxDrainSuspended(suspended: Boolean) {
        outboxDrainCoalescer.setSuspended(suspended)
    }

    private fun scheduleBackgroundOutboxDrain() {
        if (!isMlsChatEnabled()) return
        val shouldLaunch = outboxDrainCoalescer.requestDrain {
            val c = clientOrNull()
            c == null || c.isHandleClosed()
        }
        if (!shouldLaunch) return

        outboxDrainExecutor.execute {
            val canStart = outboxDrainCoalescer.beginFirstIteration {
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

                val shouldRepeat = outboxDrainCoalescer.completeAndShouldRepeat {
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
        val (client, transport, did) = synchronized(clientLock) {
            Triple(activeClient, activeTransport, activeDid)
        }
        if (client == null || transport == null || did == null) return
        val deviceId = getOrCreateDeviceId(did)
        val pdsEndpoint = currentPdsEndpoint().ifBlank { DEFAULT_NEST_GATEWAY_ENDPOINT }
        runCatching {
            val nestResp = registerPushKeyWithNestGateway(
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
                val signed = client.buildSignedPushGatewayRegistration(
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
                    )
                )
            }
        }.onFailure { err ->
            Timber.w(err, "Best-effort FCM push gateway registration deferred")
        }
    }

    private fun getOrCreateDeviceId(did: String): String {
        val hash = accountDidHashHex(did)
        val keyId = "$hash:device_id"
        keyStore.loadSignatureKeypair(keyId)?.let { rawBytes ->
            val stored = rawBytes.toString(Charsets.UTF_8).trim()
            val candidate = if (stored.startsWith("android-", ignoreCase = true)) {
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

    companion object {
        private val DEFAULT_PDS_ENDPOINT: String =
            blue.catbird.BuildConfig.CATBIRD_GATEWAY_URL.ifBlank { "https://api.catbird.blue" }
        private const val DEFAULT_HOME_DS_DID = "did:web:chat.catbird.blue"
        private const val DEFAULT_HOME_DS_ENDPOINT = "https://chat.catbird.blue"
        private const val DEFAULT_NEST_GATEWAY_DID = "did:web:api.catbird.blue"
        private const val DEFAULT_NEST_GATEWAY_ENDPOINT = "https://api.catbird.blue"
        private const val PUSH_GATEWAY_DOMAIN_TAG = "CATBIRD-CHAT-PUSH-GATEWAY\u0000"

        private val payloadJsonSerializer = Json { encodeDefaults = true; ignoreUnknownKeys = true }

        val REQUIRED_SPACES_OAUTH_SCOPES: List<String> = listOf(
            "atproto",
            "blob:*/*",
            "repo:blue.catbird.labyrinth.mailboxKeys",
            "repo:blue.catbird.chat.device",
            "space:blue.catbird.labyrinth.mailbox?action=create&action=delete&action=read&action=update&collection=blue.catbird.labyrinth.attachmentManifest&collection=blue.catbird.labyrinth.device&collection=blue.catbird.labyrinth.epoch&collection=blue.catbird.labyrinth.epochMember&collection=blue.catbird.labyrinth.otcSession&collection=blue.catbird.labyrinth.ownerBatch&collection=blue.catbird.labyrinth.virtualDevice&manage=create&manage=delete",
            "space:blue.catbird.labyrinth.conversation?action=create&action=delete&action=read&action=update&authority=*&collection=blue.catbird.labyrinth.attachmentManifest&collection=blue.catbird.labyrinth.batch&collection=blue.catbird.labyrinth.mek",
        )

        fun forTesting(
            filesDir: File,
            databasesDir: File,
            keyStore: AndroidKeyStoreBridge,
            transport: AndroidPlatformTransport,
            mlsOptInProvider: () -> Boolean,
            clientFactory: ((CatbirdMlsClientConfig, PlatformKeyStore, PlatformTransport, PlatformChangeObserver?) -> CatbirdMlsClientInterface)? = null,
        ): MlsSdkManager {
            var optIn = mlsOptInProvider()
            val manager = MlsSdkManager(
                filesDir = filesDir,
                databasesDir = databasesDir,
                keyStore = keyStore,
                transportFactory = { _, _ -> transport },
                mlsOptInReader = { optIn },
                mlsOptInWriter = { optIn = it },
                sessionDidProvider = { null },
            )
            manager.testClientFactory = clientFactory
            return manager
        }

        internal fun registerPushKeyWithNestGateway(
            transport: PlatformTransport,
            pdsEndpoint: String,
            deviceId: String,
            fcmToken: String,
            nestGatewayEndpoint: String = DEFAULT_NEST_GATEWAY_ENDPOINT,
            nestGatewayDid: String = DEFAULT_NEST_GATEWAY_DID,
        ): PlatformHttpResponse {
            val nestBody = buildJsonObject {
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
                    )
                )
            }

            // Direct-PDS login (`D2` / `Spec §6.2`): mint `com.atproto.server.getServiceAuth`
            // (`aud = did:web:api.catbird.blue`, `lxm = blue.catbird.push.registerKey`) on the
            // user's PDS, then register the FCM token at the Catbird push gateway (`nest`).
            val encodedAud = java.net.URLEncoder.encode(nestGatewayDid, Charsets.UTF_8.name())
            val serviceAuthResp = runCatching {
                transport.executeHttp(
                    PlatformHttpRequest(
                        method = "GET",
                        url = "$normalizedPds/xrpc/com.atproto.server.getServiceAuth?aud=$encodedAud&lxm=blue.catbird.push.registerKey",
                        headers = listOf(PlatformHttpHeader("Accept", "application/json")),
                        body = null,
                    )
                )
            }.getOrNull()

            val serviceAuthToken = if (serviceAuthResp != null && serviceAuthResp.status.toInt() in 200..299) {
                runCatching {
                    Json.parseToJsonElement(serviceAuthResp.body.toString(Charsets.UTF_8))
                        .jsonObject["token"]?.jsonPrimitive?.contentOrNull
                }.getOrNull()?.takeIf { it.isNotBlank() }
            } else {
                null
            }

            if (serviceAuthToken != null) {
                return transport.executeHttp(
                    PlatformHttpRequest(
                        method = "POST",
                        url = "$normalizedNest/xrpc/blue.catbird.push.registerKey",
                        headers = listOf(
                            PlatformHttpHeader("Content-Type", "application/json"),
                            PlatformHttpHeader("Authorization", "Bearer $serviceAuthToken"),
                        ),
                        body = nestBody,
                    )
                )
            }

            // Fallback for custom/staging Nest gateway URLs where `pdsEndpoint` itself terminates `blue.catbird.push.registerKey`.
            return transport.executeHttp(
                PlatformHttpRequest(
                    method = "POST",
                    url = "$normalizedPds/xrpc/blue.catbird.push.registerKey",
                    headers = listOf(PlatformHttpHeader("Content-Type", "application/json")),
                    body = nestBody,
                )
            )
        }

        fun accountDidHashHex(did: String): String {
            val normalized = did.trim().lowercase()
            return MessageDigest.getInstance("SHA-256")
                .digest(normalized.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }

        fun wipePreCutoverAndroidArtifacts(filesDir: File, databasesDir: File): Int {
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
            val input = SpacesEligibilityInput(
                accountDid = accountDid,
                pdsEndpoint = pdsEndpoint,
                pdsSupportsSpaces = pdsSupportsSpaces,
                grantedOauthScopes = grantedOauthScopes,
            )
            return runCatching { evaluateSpacesEligibility(input) }.getOrElse {
                evaluateSpacesEligibilityPure(input)
            }
        }

        private fun evaluateSpacesEligibilityPure(input: SpacesEligibilityInput): SpacesEligibilityStatus {
            if (!input.pdsSupportsSpaces) {
                return SpacesEligibilityStatus(
                    eligible = false,
                    blueskyDmsAvailable = true,
                    reason = SpacesUnavailableReason.PdsDoesNotSupportSpaces,
                    userMessage = "Your PDS (${input.pdsEndpoint}) does not yet advertise ATProto Spaces (`com.atproto.space.*`). Standard Bluesky DMs remain active.",
                )
            }
            val grantedSet = input.grantedOauthScopes.map { it.trim() }.toSet()
            val missing = REQUIRED_SPACES_OAUTH_SCOPES.filterNot { required ->
                required in grantedSet
            }
            if (missing.isNotEmpty()) {
                return SpacesEligibilityStatus(
                    eligible = false,
                    blueskyDmsAvailable = true,
                    reason = SpacesUnavailableReason.MissingOAuthScopes(missingScopes = missing),
                    userMessage = "Sign in again to grant ATProto Spaces permissions (${missing.joinToString(", ")}). Standard Bluesky DMs remain active.",
                )
            }
            return SpacesEligibilityStatus(
                eligible = true,
                blueskyDmsAvailable = true,
                reason = SpacesUnavailableReason.Available,
                userMessage = "ATProto Spaces encrypted chat is available.",
            )
        }

        fun buildPushGatewaySigningPayload(
            gatewayDid: String,
            pushKeyId: String,
            accountDid: String,
            deviceId: String,
        ): ByteArray {
            val prefix = PUSH_GATEWAY_DOMAIN_TAG.toByteArray(Charsets.UTF_8)
            val body = "$gatewayDid\u0000$pushKeyId\u0000$accountDid\u0000$deviceId".toByteArray(Charsets.UTF_8)
            return ByteBuffer.allocate(prefix.size + body.size)
                .put(prefix)
                .put(body)
                .array()
        }

        internal fun stripDidFragment(did: String): String =
            did.trim().substringBefore('#')

        fun isKnownSpacesCapablePds(pdsEndpoint: String): Boolean {
            val lower = pdsEndpoint.trim().lowercase()
            return lower.contains("swan") ||
                lower.contains("spaces") ||
                lower.contains("catbird.blue") ||
                lower.contains("localhost") ||
                lower.contains("127.0.0.1")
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

