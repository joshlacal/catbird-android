package blue.catbird.di

import blue.catbird.data.repository.ModerationRepository
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.mls.ConvoSnapshot
import blue.catbird.mls.AndroidAuthorizedDeviceKeyResolver
import blue.catbird.mls.AuthorizedDeviceKeyResolver
import blue.catbird.mls.DeviceRecordHttpTransport
import blue.catbird.mls.DeviceRecordWriter
import blue.catbird.mls.HardenedDeviceRecordHttpTransport
import blue.catbird.mls.MLSClient
import blue.catbird.mls.CanonicalBlobReader
import blue.catbird.mls.CanonicalBlobUploader
import blue.catbird.mls.CanonicalSubscriptionClient
import blue.catbird.mls.DefaultSubscriptionSocketFactory
import blue.catbird.mls.SubscriptionSocketFactory
import blue.catbird.mls.MLSCredentialStore
import blue.catbird.mls.PetrelCanonicalBlobReader
import blue.catbird.mls.PetrelCanonicalBlobUploader
import blue.catbird.mls.MLSGraphBlockPublisher
import blue.catbird.mls.MLSGroupEnumerator
import blue.catbird.mls.PetrelDeviceRecordWriter
import blue.catbird.feature.settings.DeviceManagementGateway
import blue.catbird.feature.settings.MlsDeviceManagementGateway
import blue.catbird.data.auth.SessionManager
import blue.catbird.mls.chatv2.CanonicalChatClient
import blue.catbird.mls.chatv2.CanonicalSignedRequestPreparer
import blue.catbird.mls.chatv2.ChatDeviceIdentityStore
import blue.catbird.mls.chatv2.ChatDeviceSession
import blue.catbird.mls.chatv2.ChatGatewayClient
import blue.catbird.mls.chatv2.ChatGatewayRequest
import blue.catbird.mls.chatv2.ChatGatewayResponse
import blue.catbird.mls.chatv2.CleanChatGate
import blue.catbird.petrel.client.ATProtoClient
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import timber.log.Timber
import javax.inject.Singleton
/**
 * MLS Dependency Injection Module.
 *
 * Most MLS layer components use @Singleton @Inject constructor and are
 * auto-discovered by Hilt. This module provides the small adapters that
 * bridge the MLS layer to repositories (ProfileRepository, ModerationRepository)
 * for the block-aware coordinator.
 *
 * Auto-discovered MLS components:
 * - MLSClient (wraps catbird-mls UniFFI bindings, manages MlsContext lifecycle)
 * - MLSPlatformLayer (Room DAO bridge for Orchestrator*Callback)
 * - MLSDeviceManager, MLSKeyPackageManager, MLSMessageProcessor
 * - MLSSyncEngine, MLSEventStream, MLSRecoveryManager
 * - MLSBlockCoordinator
 */
@Module
@InstallIn(SingletonComponent::class)
object MLSModule {

    @Provides
    @Singleton
    fun provideCanonicalBlobReader(
        reader: PetrelCanonicalBlobReader,
    ): CanonicalBlobReader = reader

    @Provides
    @Singleton
    fun provideCanonicalBlobUploader(
        uploader: PetrelCanonicalBlobUploader,
    ): CanonicalBlobUploader = uploader

    // ------------------------------------------------------------------
    // Clean-chat canonical seam (chatv2). The gate starts blocked; the
    // ChatDeviceSession opens it only from the persistent device-binding authority.
    // Subscription ticket minting is a read-authorizing exception and remains
    // reachable while ordinary signed writes stay fail-closed.
    // ------------------------------------------------------------------

    @Provides
    @Singleton
    fun provideCleanChatGate(): CleanChatGate = CleanChatGate()

    @Provides
    @Singleton
    fun provideChatDeviceIdentityStore(
        credentialStore: MLSCredentialStore,
    ): ChatDeviceIdentityStore = object : ChatDeviceIdentityStore {
        override fun deviceIdFor(did: String): String? =
            credentialStore.getServerDeviceId(did) ?: credentialStore.getDeviceUuid(did)
        override fun saveDeviceId(did: String, deviceId: String) {
            // This is only the local fallback identity used before server
            // enrollment. Mutations select getServerDeviceId through their
            // binding snapshot and never authorize with this value.
            credentialStore.storeDeviceUuid(did, deviceId)
        }
        override fun observedJktFor(did: String): String? =
            credentialStore.getDeviceAuthBinding(did)?.dpopJkt
        override fun saveObservedJkt(did: String, jkt: String) {
            credentialStore.saveObservedDeviceAuthJkt(did, jkt)
        }
    }

    @Provides
    @Singleton
    fun provideChatGatewayClient(
        client: ATProtoClient,
    ): ChatGatewayClient = object : ChatGatewayClient {
        private val httpClient = OkHttpClient()

        override suspend fun call(request: ChatGatewayRequest): ChatGatewayResponse =
            withContext(Dispatchers.IO) {
                val network = client.networkService
                val url = "${network.getBaseUrl().trimEnd('/')}/xrpc/${request.nsid}"
                    .toHttpUrl()
                    .newBuilder()
                    .apply { request.queryItems?.forEach { (name, value) -> addQueryParameter(name, value) } }
                    .build()
                val builder = Request.Builder().url(url)
                request.headers.forEach { (name, value) -> builder.header(name, value) }
                network.authorizationHeader?.let {
                    builder.header("Authorization", it)
                }
                request.body?.let {
                    val mediaType = if (request.nsid == "blue.catbird.chat.uploadBlob") {
                        "application/octet-stream".toMediaType()
                    } else {
                        "application/json".toMediaType()
                    }
                    builder.method(
                        request.method,
                        it.toRequestBody(mediaType),
                    )
                } ?: builder.method(request.method, null)
                val okHttpRequest = builder.build()
                val sentAuth = okHttpRequest.header("Authorization")
                httpClient.newCall(okHttpRequest).execute().use { response ->
                    val responseBody = response.body?.string().orEmpty()
                    if (response.code == 401) {
                        try {
                            network.unauthorizedHandler?.invoke(
                                url.host,
                                sentAuth,
                                responseBody.toByteArray(),
                            )
                        } catch (t: Throwable) {
                            if (t is CancellationException) throw t
                            // handler throws typed GatewayException by design
                        }
                    }
                    ChatGatewayResponse(
                        status = response.code,
                        headers = response.headers.toMultimap().mapValues { (_, values) ->
                            values.joinToString(",")
                        },
                        body = responseBody,
                    )
                }
            }
    }

    @Provides
    @Singleton
    fun provideCanonicalChatClient(
        session: ChatDeviceSession,
        mlsClient: MLSClient,
    ): CanonicalChatClient = CanonicalChatClient(
        session = session,
        signedRequestPreparer = CanonicalSignedRequestPreparer { binding, operation, bodyJson ->
            mlsClient.getOrchestrator().prepareCleanChatSignedRequest(binding, operation, bodyJson)
        },
    )

    @Provides
    @Singleton
    fun provideChatDeviceSession(
        identityStore: ChatDeviceIdentityStore,
        gateway: ChatGatewayClient,
        gate: CleanChatGate,
        credentialStore: MLSCredentialStore,
        sessionManager: SessionManager,
    ): ChatDeviceSession = ChatDeviceSession(
        identityStore = identityStore,
        gateway = gateway,
        gate = gate,
        serverEnrollmentEvidence = { did -> credentialStore.getDeviceAuthBinding(did) },
        authGenerationFor = { did -> credentialStore.getServerAuthGeneration(did) },
        sessionRevisionFor = { did ->
            sessionManager.getSession()
                ?.takeIf { it.did == did }
                ?.let { "${it.did}:${it.gatewaySessionId.orEmpty()}" }
        },
    )

    @Provides
    @Singleton
    fun provideSubscriptionSocketFactory(
        okHttpClient: OkHttpClient,
    ): SubscriptionSocketFactory = DefaultSubscriptionSocketFactory(
        okHttpClient.newBuilder()
            .pingInterval(30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    )

    @Provides
    @Singleton
    fun provideCanonicalSubscriptionClient(
        canonicalClient: CanonicalChatClient,
        sessionManager: SessionManager,
        chatDeviceSession: ChatDeviceSession,
        credentialStore: MLSCredentialStore,
        socketFactory: SubscriptionSocketFactory,
    ): CanonicalSubscriptionClient = CanonicalSubscriptionClient(
        canonicalClient = canonicalClient,
        didProvider = { sessionManager.getSession()?.did },
        deviceIdProvider = { did ->
            runCatching { chatDeviceSession.deviceId(did) }.getOrNull()
                ?: credentialStore.getServerDeviceId(did)
                ?: credentialStore.getDeviceUuid(did)
        },
        socketFactory = socketFactory,
    )

    @Provides
    @Singleton
    fun provideDeviceRecordHttpTransport(
        transport: HardenedDeviceRecordHttpTransport,
    ): DeviceRecordHttpTransport = transport

    @Provides
    @Singleton
    fun provideAuthorizedDeviceKeyResolver(
        resolver: AndroidAuthorizedDeviceKeyResolver,
    ): AuthorizedDeviceKeyResolver = resolver

    @Provides
    @Singleton
    fun provideDeviceRecordWriter(
        writer: PetrelDeviceRecordWriter,
    ): DeviceRecordWriter = writer

    @Provides
    @Singleton
    fun provideDeviceManagementGateway(
        gateway: MlsDeviceManagementGateway,
    ): DeviceManagementGateway = gateway

    /**
     * Adapts [MLSClient] + its CatbirdClientBridge to the narrow
     * [MLSGroupEnumerator] surface the block coordinator needs.
     *
     * Note: CatbirdClientBridge's `conversations()` and `leaveConversation()`
     * are blocking UniFFI calls; we dispatch on IO to avoid blocking the
     * coroutine scheduler.
     */
    @Provides
    @Singleton
    fun provideMlsGroupEnumerator(mlsClient: MLSClient): MLSGroupEnumerator =
        object : MLSGroupEnumerator {
            override suspend fun listConversationSnapshots(): List<ConvoSnapshot> =
                withContext(Dispatchers.IO) {
                    if (!mlsClient.isInitialized) {
                        Timber.d("MLSGroupEnumerator: MLS not initialized, returning empty list")
                        return@withContext emptyList()
                    }
                    runCatching {
                        mlsClient.getClientBridge().conversations().map { convo ->
                            ConvoSnapshot(
                                id = convo.id,
                                memberDids = convo.participants.map { it.did },
                            )
                        }
                    }.getOrElse {
                        Timber.e(it, "MLSGroupEnumerator: listConversations failed")
                        emptyList()
                    }
                }

            override suspend fun leaveConversation(convoId: String) {
                withContext(Dispatchers.IO) {
                    mlsClient.getClientBridge().leaveConversation(convoId)
                }
            }
        }

    /**
     * Adapts [ProfileRepository] (for block/unblock record write) and
     * [ModerationRepository] (for the paginated own-blocks read) to the
     * [MLSGraphBlockPublisher] interface.
     *
     * [ProfileRepository.unblockUser] expects a block record URI, so the
     * adapter resolves DID → blockUri via `getProfile` before deleting.
     */
    @Provides
    @Singleton
    fun provideMlsGraphBlockPublisher(
        profileRepository: ProfileRepository,
        moderationRepository: ModerationRepository,
    ): MLSGraphBlockPublisher = object : MLSGraphBlockPublisher {

        override suspend fun blockUser(did: String) {
            profileRepository.blockUser(did).getOrThrow()
        }

        override suspend fun unblockUser(did: String) {
            val profile = profileRepository.getProfile(did).getOrNull()
            val blockUri = profile?.blockUri
            if (blockUri == null) {
                Timber.w("MLSGraphBlockPublisher: no block record found for $did, nothing to unblock")
                return
            }
            profileRepository.unblockUser(blockUri).getOrThrow()
        }

        override suspend fun listOwnBlocks(): Set<String> {
            val dids = mutableSetOf<String>()
            var cursor: String? = null
            do {
                val page = moderationRepository.getBlockedAccounts(cursor).getOrElse {
                    Timber.e(it, "MLSGraphBlockPublisher: getBlockedAccounts failed")
                    return dids
                }
                page.profiles.forEach { dids += it.did }
                cursor = page.cursor
            } while (!cursor.isNullOrEmpty())
            return dids
        }
    }
}
