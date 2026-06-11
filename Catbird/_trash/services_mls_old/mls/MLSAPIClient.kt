package blue.catbird.services.mls

import android.util.Log
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.client.MlsChatRealtimeMessage
import blue.catbird.petrel.client.subscribeEvents
import blue.catbird.petrel.generated.*
import io.ktor.client.HttpClient
import kotlinx.coroutines.flow.Flow
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.Bytes
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.util.Date
import java.util.UUID

@Serializable
data class BlueCatbirdMlsChatUploadBlobOutput(
    @SerialName("blobId") val blobId: String,
    @SerialName("size") val size: Int
)

@Serializable
data class BlueCatbirdMlsChatPendingRequestsOutput(
    @SerialName("requests") val requests: List<BlueCatbirdMlsChatPendingRequest> = emptyList(),
    @SerialName("pendingCount") val pendingCount: Int = 0,
    @SerialName("cursor") val cursor: String? = null
)

@Serializable
data class BlueCatbirdMlsChatPendingRequest(
    @SerialName("id") val id: String,
    @SerialName("senderDid") val senderDid: String,
    @SerialName("status") val status: String,
    @SerialName("createdAt") val createdAt: String,
    @SerialName("expiresAt") val expiresAt: String,
    @SerialName("isGroupInvite") val isGroupInvite: Boolean = false,
    @SerialName("groupId") val groupId: String? = null,
    @SerialName("messageCount") val messageCount: Long = 0
)

data class GroupStateSnapshot(
    val groupInfo: ByteArray,
    val epoch: Long?,
    val expiresAt: String?
)

@Serializable
private data class RegisterDeviceRequest(
    @SerialName("deviceName") val deviceName: String,
    @SerialName("deviceUUID") val deviceUUID: String? = null,
    @SerialName("keyPackages") val keyPackages: List<BlueCatbirdMlsChatRegisterDeviceKeyPackageItem>,
    @SerialName("signaturePublicKey") val signaturePublicKey: Bytes,
    @SerialName("pushToken") val pushToken: String? = null
)

@Serializable
private data class SendMessageRequest(
    @SerialName("convoId") val convoId: String,
    @SerialName("msgId") val msgId: String,
    @SerialName("ciphertext") val ciphertext: Bytes,
    @SerialName("epoch") val epoch: Int,
    @SerialName("paddedSize") val paddedSize: Int,
    @SerialName("delivery") val delivery: String? = null,
    @SerialName("action") val action: String? = null,
    @SerialName("confirmationTag") val confirmationTag: String? = null
)

@Serializable
private data class CreateConversationRequest(
    @SerialName("groupId") val groupId: String,
    @SerialName("idempotencyKey") val idempotencyKey: String? = null,
    @SerialName("cipherSuite") val cipherSuite: String,
    @SerialName("initialMembers") val initialMembers: List<String>? = null,
    @SerialName("welcomeMessage") val welcomeMessage: String? = null,
    @SerialName("keyPackageHashes") val keyPackageHashes: List<BlueCatbirdMlsChatCreateConvoKeyPackageHashEntry>? = null,
    @SerialName("metadata") val metadata: BlueCatbirdMlsChatCreateConvoMetadataInput? = null
)

/**
 * Environment configuration for MLS API
 *
 * Defines which MLS service instance to connect to (production vs custom).
 */
sealed class MLSEnvironment {
    /**
     * Production MLS service at mls.catbird.blue
     */
    object Production : MLSEnvironment() {
        override val serviceDID: String = "did:web:mlschat.catbird.blue#atproto_mls"
        override val description: String = "Production (mlschat.catbird.blue)"
    }

    /**
     * Custom MLS service with specified DID
     */
    data class Custom(override val serviceDID: String) : MLSEnvironment() {
        override val description: String = "Custom ($serviceDID)"
    }

    abstract val serviceDID: String
    abstract val description: String
}

/**
 * MLS API Client using Petrel ATProto client with BlueCatbirdMls* models
 *
 * Properly configured with atproto-proxy header for MLS service routing.
 * All requests go through the PDS with the atproto-proxy header directing them
 * to the MLS service specified by [mlsServiceDID].
 *
 * @property client Configured ATProtoClient instance
 * @property environment MLS service environment (default: Production)
 */
class MLSAPIClient(
    private val client: ATProtoClient,
    environment: MLSEnvironment = MLSEnvironment.Production
) {
  companion object {
        private const val TAG = "MLSAPIClient"
        private const val MLS_NAMESPACE = "blue.catbird.mlsChat"
        private const val TYPING_NOOP_CIPHERTEXT_SIZE = 512
        private val TYPING_NOOP_CIPHERTEXT = ByteArray(TYPING_NOOP_CIPHERTEXT_SIZE)
        const val DEFAULT_CIPHER_SUITE = "MLS_256_XWING_CHACHA20POLY1305_SHA256_Ed25519"
        private const val TYPING_MIN_INTERVAL_MS = 5000L
    }

    private var lastTypingIndicatorSentAt: Long = 0L

    private val mutex = Mutex()

    // MARK: - Configuration

    /**
     * Current environment configuration
     */
    var environment: MLSEnvironment = environment
        private set

    /**
     * MLS service DID for atproto-proxy header
     */
    var mlsServiceDID: String = environment.serviceDID
        private set

    /**
     * Server health status
     */
    var isHealthy: Boolean = false
        private set

    /**
     * Last health check timestamp
     */
    var lastHealthCheck: Date? = null
        private set

    init {
        // Configure MLS service DID and atproto-proxy header
        configureMLSService()
        Log.i(TAG, "MLSAPIClient initialized with environment: ${environment.description}")
        Log.d(TAG, "MLS Service DID: $mlsServiceDID")
    }

    // MARK: - Configuration Management

    /**
     * Configure MLS service DID and proxy headers
     */
    private fun configureMLSService() {
        // Set the service DID for MLS namespace (blue.catbird.mls)
        // This enables atproto-proxy header routing through the PDS
        client.networkService.setServiceDID(mlsServiceDID, MLS_NAMESPACE)

        // All MLS requests go through PDS with atproto-proxy header
        // The PDS handles routing to the MLS service with proper authentication

        Log.d(TAG, "Configured MLS service DID: $mlsServiceDID for namespace $MLS_NAMESPACE")
    }

    /**
     * Switch to a different MLS environment
     *
     * @param newEnvironment The environment to switch to
     */
    suspend fun switchEnvironment(newEnvironment: MLSEnvironment) = mutex.withLock {
        environment = newEnvironment
        mlsServiceDID = newEnvironment.serviceDID
        isHealthy = false
        lastHealthCheck = null

        // Reconfigure with new service DID
        configureMLSService()

        Log.i(TAG, "Switched to environment: ${newEnvironment.description}")
    }

    // MARK: - Authentication Validation

    /**
     * Get the currently authenticated user's DID from the ATProto client
     *
     * @return The authenticated user's DID, or null if not authenticated
     */
    suspend fun authenticatedUserDID(): String? {
        return try {
            // The ATProtoClient session contains the authenticated user's DID
            // This is set during login and persists until logout
            client.networkService.getDid()
        } catch (e: Exception) {
            Log.w(TAG, "⚠️ Failed to fetch authenticated user DID: ${e.message}")
            null
        }
    }

    /**
     * Verify that the ATProto client is authenticated as the expected user
     *
     * @param expectedDID The DID that should be authenticated
     * @return True if authenticated as expected user, false otherwise
     */
    suspend fun isAuthenticatedAs(expectedDID: String): Boolean {
        val currentDID = authenticatedUserDID() ?: run {
            Log.w(TAG, "⚠️ No authenticated user in ATProtoClient")
            return false
        }

        val matches = currentDID == expectedDID
        if (!matches) {
            Log.e(TAG, "❌ Account mismatch: authenticated=$currentDID, expected=$expectedDID")
        }
        return matches
    }

    /**
     * Verify authentication and throw if mismatched
     *
     * @param expectedDID The DID that should be authenticated
     * @throws MLSAPIError if authentication doesn't match
     */
    suspend fun validateAuthentication(expectedDID: String) {
        val currentDID = authenticatedUserDID() ?: run {
            Log.e(TAG, "❌ No authenticated user in ATProtoClient")
            throw MLSAPIError.NoAuthentication
        }

        if (currentDID != expectedDID) {
            Log.e(TAG, "❌ Account mismatch: authenticated=$currentDID, expected=$expectedDID")
            throw MLSAPIError.AccountMismatch(authenticated = currentDID, expected = expectedDID)
        }

        Log.d(TAG, "✅ Validated authentication for $expectedDID")
    }

    // MARK: - Health Check

    /**
     * Perform health check to verify MLS service connectivity
     *
     * @return True if service is healthy and reachable
     */
    suspend fun checkHealth(): Boolean {
        Log.d(TAG, "Performing health check for ${environment.description}")

        // TODO: Implement health check via ATProto client once available
        // For now, we'll check if we can list conversations as a proxy
        return try {
            getConversations(limit = 1)
            isHealthy = true
            lastHealthCheck = Date()
            Log.i(TAG, "Health check passed")
            true
        } catch (e: Exception) {
            isHealthy = false
            lastHealthCheck = Date()
            Log.w(TAG, "Health check failed: ${e.message}")
            false
        }
    }

    // MARK: - API Endpoints (using Petrel BlueCatbirdMls* models)

    // MARK: Conversations

    /**
     * Get conversations for the authenticated user using Petrel client
     *
     * @param limit Maximum number of conversations to return (1-100, default: 50)
     * @param cursor Pagination cursor from previous response
     * @return Pair of conversations list and optional next cursor
     * @throws MLSAPIError on failure
     */
    suspend fun getConversations(
        limit: Int = 50,
        cursor: String? = null,
        filter: String? = null,
        countOnly: Boolean? = null
    ): Pair<List<BlueCatbirdMlsChatDefsConvoView>, String?> {
        Log.i(TAG, "🌐 [getConversations] START - limit: $limit, cursor: ${cursor ?: "none"}")
        val queryParams = buildMap {
            put("limit", limit.coerceIn(1, 100).toString())
            cursor?.let { put("cursor", it) }
            filter?.let { put("filter", it) }
            countOnly?.let { put("countOnly", it.toString()) }
        }

        Log.d(TAG, "📍 [getConversations] Calling API...")
        val response = client.networkService.performRequest<JsonElement>(
            method = "GET",
            endpoint = "blue.catbird.mlsChat.getConvos",
            queryParams = queryParams,
            headers = mapOf("Accept" to "application/json")
        )

        if (response.responseCode == 429) {
            Log.e(TAG, "❌ [getConversations] HTTP 429 — rate limited")
            throw MLSAPIError.RateLimited()
        }

        if (response.responseCode !in 200..299) {
            Log.e(TAG, "❌ [getConversations] HTTP ${response.responseCode}")
            throw MLSAPIError.HttpError(
                statusCode = response.responseCode,
                message = "Failed to fetch conversations"
            )
        }

        val root = response.data?.jsonObject ?: run {
            Log.e(TAG, "❌ [getConversations] Response body could not be decoded")
            throw MLSAPIError.InvalidResponse(message = "Failed to decode conversations response")
        }

        val conversations = root["conversations"]
            ?.jsonArray
            ?.map { element -> element.jsonObject.toConvoView() }
            .orEmpty()
        val nextCursor = root.stringOrNull("cursor")

        Log.i(
            TAG,
            "✅ [getConversations] SUCCESS - ${conversations.size} conversations, nextCursor: ${nextCursor ?: "none"}"
        )
        return Pair(conversations, nextCursor)
    }

    /**
     * Get pending chat requests using the server's current custom payload shape.
     *
     * The generated getConvos model expects a conversations array, but
     * filter=pending currently returns a requests array instead.
     */
    suspend fun getPendingChatRequests(
        limit: Int = 100,
        cursor: String? = null
    ): BlueCatbirdMlsChatPendingRequestsOutput {
        val normalizedLimit = limit.coerceIn(1, 100)
        Log.i(
            TAG,
            "🌐 [getPendingChatRequests] START - limit: $normalizedLimit, cursor: ${cursor ?: "none"}"
        )

        val queryParams = buildMap {
            put("filter", "pending")
            put("limit", normalizedLimit.toString())
            cursor?.let { put("cursor", it) }
        }

        val response = client.networkService.performRequest<BlueCatbirdMlsChatPendingRequestsOutput>(
            method = "GET",
            endpoint = "blue.catbird.mlsChat.getConvos",
            queryParams = queryParams,
            headers = mapOf("Accept" to "application/json")
        )

        if (response.responseCode !in 200..299) {
            Log.e(TAG, "❌ [getPendingChatRequests] HTTP ${response.responseCode}")
            throw MLSAPIError.HttpError(
                statusCode = response.responseCode,
                message = "Failed to fetch pending chat requests"
            )
        }

        val output = response.data ?: run {
            Log.e(TAG, "❌ [getPendingChatRequests] Response body could not be decoded")
            throw MLSAPIError.InvalidResponse(
                message = "Failed to decode pending chat requests response"
            )
        }

        Log.i(
            TAG,
            "✅ [getPendingChatRequests] SUCCESS - ${output.requests.size} requests, pendingCount: ${output.pendingCount}, nextCursor: ${output.cursor ?: "none"}"
        )
        return output
    }

    private fun JsonObject.toConvoView(): BlueCatbirdMlsChatDefsConvoView {
        val metadataObject = this["metadata"]?.jsonObject
        return BlueCatbirdMlsChatDefsConvoView(
            conversationId = stringOrNull("conversationId") ?: requireString("groupId"),
            groupId = requireString("groupId"),
            creator = DID.parse(requireString("creator")),
            members = this["members"]
                ?.jsonArray
                ?.map { element -> element.jsonObject.toMemberView() }
                .orEmpty(),
            epoch = requireInt("epoch"),
            cipherSuite = requireString("cipherSuite"),
            createdAt = ATProtocolDate(requireString("createdAt")),
            lastMessageAt = stringOrNull("lastMessageAt")?.let(::ATProtocolDate),
            metadata = metadataObject?.let {
                BlueCatbirdMlsChatDefsConvoMetadata(
                    name = it.stringOrNull("name"),
                    description = it.stringOrNull("description")
                )
            }
        )
    }

    private fun JsonObject.toMemberView(): BlueCatbirdMlsChatDefsMemberView {
        val did = requireString("did")
        return BlueCatbirdMlsChatDefsMemberView(
            did = DID.parse(did),
            userDid = DID.parse(stringOrNull("userDid") ?: did),
            deviceId = stringOrNull("deviceId"),
            deviceName = stringOrNull("deviceName"),
            joinedAt = ATProtocolDate(requireString("joinedAt")),
            isAdmin = booleanOrDefault("isAdmin", false),
            isModerator = booleanOrNull("isModerator"),
            promotedAt = stringOrNull("promotedAt")?.let(::ATProtocolDate),
            promotedBy = stringOrNull("promotedBy")?.let(DID::parse),
            leafIndex = intOrNull("leafIndex"),
            credential = stringOrNull("credential")?.let { encoded ->
                runCatching { Bytes(android.util.Base64.decode(encoded, android.util.Base64.NO_WRAP)) }.getOrNull()
            }
        )
    }

    private fun JsonObject.toMessageView(): BlueCatbirdMlsChatDefsMessageView {
        return BlueCatbirdMlsChatDefsMessageView(
            id = requireString("id"),
            convoId = requireString("convoId"),
            ciphertext = requireBytes("ciphertext"),
            epoch = requireInt("epoch"),
            seq = requireInt("seq"),
            createdAt = ATProtocolDate(requireString("createdAt")),
            messageType = stringOrNull("messageType")
        )
    }

    private fun JsonObject.requireString(key: String): String {
        return stringOrNull(key)
            ?: throw MLSAPIError.InvalidResponse(message = "Missing '$key' in conversations response")
    }

    private fun JsonObject.requireInt(key: String): Int {
        return intOrNull(key)
            ?: throw MLSAPIError.InvalidResponse(message = "Missing '$key' in conversations response")
    }

    private fun JsonObject.requireBytes(key: String): Bytes {
        return Bytes(bytesOrNull(key)
            ?: throw MLSAPIError.InvalidResponse(message = "Missing '$key' bytes in response"))
    }

    private fun JsonObject.stringOrNull(key: String): String? {
        return this[key]?.jsonPrimitive?.contentOrNull
    }

    private fun JsonObject.intOrNull(key: String): Int? {
        return this[key]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
    }

    private fun JsonObject.longOrNull(key: String): Long? {
        return this[key]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
    }

    /**
     * Parse a 409 response body to distinguish EpochMismatch from TreeStateDiverged.
     *
     * Server 409 responses contain an `error` field:
     * - `"EpochMismatch"` — minor epoch gap, lightweight sync needed
     * - `"TreeStateDiverged"` — major divergence, rejoin needed
     *
     * @param errorBody Raw response body string from the 409 response
     * @return Typed MLSAPIError (EpochMismatch, TreeStateDiverged, or HttpError fallback)
     */
    private fun parse409Error(errorBody: String?): MLSAPIError {
        if (errorBody == null) {
            return MLSAPIError.HttpError(409, "Conflict (no response body)")
        }
        val errorJson = try {
            kotlinx.serialization.json.Json.parseToJsonElement(errorBody).jsonObject
        } catch (_: Exception) {
            return MLSAPIError.HttpError(409, errorBody)
        }
        return when (errorJson.stringOrNull("error")) {
            "EpochMismatch" -> MLSAPIError.EpochMismatch(
                serverEpoch = errorJson.longOrNull("serverEpoch") ?: 0L
            )
            "TreeStateDiverged" -> MLSAPIError.TreeStateDiverged(
                serverEpoch = errorJson.longOrNull("serverEpoch") ?: 0L,
                serverConfirmationTag = errorJson.bytesOrNull("confirmationTag")
            )
            else -> MLSAPIError.HttpError(409, errorBody)
        }
    }

    private fun JsonObject.booleanOrNull(key: String): Boolean? {
        return this[key]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
    }

    private fun JsonObject.booleanOrDefault(key: String, defaultValue: Boolean): Boolean {
        return booleanOrNull(key) ?: defaultValue
    }

    private fun JsonObject.bytesOrNull(key: String): ByteArray? {
        val element = this[key] ?: return null
        val encoded = runCatching { element.jsonObject.stringOrNull("\$bytes") }.getOrNull()
            ?: runCatching { element.jsonPrimitive.contentOrNull }.getOrNull()
            ?: return null

        return runCatching { android.util.Base64.decode(encoded, android.util.Base64.DEFAULT) }.getOrNull()
    }

    /**
     * Create a new MLS conversation using Petrel client
     *
     * @param groupId MLS group identifier (generated by client)
     * @param cipherSuite MLS cipher suite to use (e.g., "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519")
     * @param initialMembers DIDs of initial members to add
     * @param welcomeMessage Welcome message data for initial members
     * @param metadata Optional conversation metadata (name, description, avatar)
     * @param keyPackageHashes Optional array of key package hashes identifying which key packages were used
     * @param idempotencyKey Optional client-generated UUID for idempotent retries (auto-generated if null)
     * @return Created conversation view
     * @throws MLSAPIError on failure
     */
    suspend fun createConversation(
        groupId: String,
        cipherSuite: String,
        initialMembers: List<String>? = null,
        welcomeMessage: ByteArray? = null,
        metadata: BlueCatbirdMlsChatCreateConvoMetadataInput? = null,
        keyPackageHashes: List<BlueCatbirdMlsChatCreateConvoKeyPackageHashEntry>? = null,
        idempotencyKey: String? = null
    ): BlueCatbirdMlsChatDefsConvoView {
        // Generate idempotency key if not provided
        val idemKey = idempotencyKey ?: UUID.randomUUID().toString().lowercase()
        Log.i(TAG, "🌐 [createConversation] START - groupId: ${groupId.take(16)}..., members: ${initialMembers?.size ?: 0}, hashes: ${keyPackageHashes?.size ?: 0}, idempotencyKey: $idemKey")

        // Encode ByteArray to base64 String for ATProto $bytes field
        val welcomeBase64 = welcomeMessage?.let { android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP) }

        val input = CreateConversationRequest(
            groupId = groupId,
            idempotencyKey = idemKey,
            cipherSuite = cipherSuite,
            initialMembers = initialMembers,
            welcomeMessage = welcomeBase64,
            keyPackageHashes = keyPackageHashes,
            metadata = metadata
        )

        Log.d(TAG, "📍 [createConversation] Request payload:")
        Log.d(TAG, "  - groupId: $groupId")
        Log.d(TAG, "  - cipherSuite: $cipherSuite")
        Log.d(TAG, "  - initialMembers: ${initialMembers?.joinToString()}")
        Log.d(TAG, "  - welcomeMessage length: ${welcomeBase64?.length ?: 0} chars")
        welcomeBase64?.let {
            Log.d(TAG, "  - welcomeMessage prefix: ${it.take(50)}...")
        }
        Log.d(TAG, "  - metadata: ${if (metadata != null) "present" else "null"}")
        Log.d(TAG, "  - keyPackageHashes: ${keyPackageHashes?.size ?: 0} items")
        keyPackageHashes?.forEachIndexed { idx, hash ->
            Log.d(TAG, "    [$idx] did: ${hash.did}, hash: ${hash.hash.take(16)}...")
        }

        Log.d(TAG, "📍 [createConversation] Calling API...")
        val response = client.networkService.performRequest<JsonElement>(
            method = "POST",
            endpoint = "blue.catbird.mlsChat.createConvo",
            headers = mapOf(
                "Content-Type" to "application/json",
                "Accept" to "application/json",
                "Idempotency-Key" to idemKey
            ),
            body = kotlinx.serialization.json.Json.encodeToString(input)
        )
        val responseCode = response.responseCode
        val root = response.data?.jsonObject

        if (responseCode !in 200..299 || root == null) {
            Log.e(TAG, "❌ [createConversation] HTTP $responseCode - no structured error caught")
            throw MLSAPIError.HttpError(statusCode = responseCode, message = "Failed to create conversation")
        }

        val convo = root["convo"]?.jsonObject?.toConvoView()
            ?: root.toConvoView()

        Log.i(TAG, "✅ [createConversation] SUCCESS - convoId: ${convo.groupId}, epoch: ${convo.epoch}")
        return convo
    }

    /**
     * Leave an MLS conversation using Petrel client
     *
     * @param convoId Conversation identifier
     * @return Pair of success status and new epoch number
     * @throws MLSAPIError on failure
     */
    suspend fun leaveConversation(convoId: String): Pair<Boolean, Int> {
        Log.d(TAG, "Leaving conversation: $convoId")

        val input = BlueCatbirdMlsChatLeaveConvoInput(convoId = convoId)
        val (responseCode, output) = client.blue.catbird.mlschat.leaveConvo(input)

        if (responseCode != 200 || output == null) {
            throw MLSAPIError.HttpError(statusCode = responseCode, message = "Failed to leave conversation")
        }

        Log.d(TAG, "Left conversation: $convoId")
        return Pair(output.success, output.newEpoch)
    }

    // MARK: Members

    /**
     * Add members to an existing MLS conversation using Petrel client
     *
     * @param convoId Conversation identifier
     * @param didList Array of member DIDs to add
     * @param commit MLS Commit message data
     * @param welcomeMessage Welcome message data for new members
     * @param keyPackageHashes Optional array of key package hashes identifying which key packages were used
     * @param idempotencyKey Optional client-generated UUID for idempotent retries (auto-generated if null)
     * @return Pair of success status and new epoch number
     * @throws MLSAPIError on failure
     */
    suspend fun addMembers(
        convoId: String,
        didList: List<String>,
        commit: ByteArray? = null,
        welcomeMessage: ByteArray? = null,
        keyPackageHashes: List<BlueCatbirdMlsChatCommitGroupChangeKeyPackageHashEntry>? = null,
        idempotencyKey: String? = null
    ): Pair<Boolean, Int> {
        // Generate idempotency key if not provided
        val idemKey = idempotencyKey ?: UUID.randomUUID().toString().lowercase()
        Log.d(TAG, "Adding ${didList.size} members to conversation: $convoId, hashes: ${keyPackageHashes?.size ?: 0}, idempotencyKey: $idemKey")

        // Bytes type handles base64 encoding internally during serialization.
        val commitBytes = commit?.let { Bytes(it) }
        val welcomeBytes = welcomeMessage?.let { Bytes(it) }

        val input = BlueCatbirdMlsChatCommitGroupChangeInput(
            convoId = convoId,
            action = "addMembers",
            idempotencyKey = idemKey,
            memberDids = didList.map { DID.parse(it) },
            commit = commitBytes,
            welcome = welcomeBytes,
            keyPackageHashes = keyPackageHashes
        )

        val response = client.blue.catbird.mlschat.commitGroupChange(input)
        val (responseCode, output, errorBody) = response

        if (responseCode == 409) {
            Log.w(TAG, "⚠️ [addMembers] 409 for $convoId — $errorBody")
            throw parse409Error(errorBody)
        }

        if (responseCode != 200 || output == null) {
            throw MLSAPIError.HttpError(statusCode = responseCode, message = "Failed to add members")
        }

        val newEpoch = output.newEpoch
            ?: throw MLSAPIError.InvalidResponse(message = "Missing newEpoch from addMembers response")

        Log.d(TAG, "Added members to conversation: $convoId, new epoch: $newEpoch")
        return Pair(output.success, newEpoch)
    }

    // MARK: Messages

    /**
     * Get messages from an MLS conversation using Petrel client
     *
     * @param convoId Conversation identifier
     * @param limit Maximum number of messages to return (1-100, default: 50)
     * @param sinceSeq Sequence number to fetch messages after (pagination cursor). Messages with seq > sinceSeq are returned.
     * @return Triple of messages list (guaranteed sorted by epoch ASC, seq ASC), optional lastSeq, and optional gapInfo
     * @throws MLSAPIError on failure
     *
     * Note: Server GUARANTEES messages are pre-sorted by (epoch ASC, seq ASC). No client-side sorting needed.
     */
    suspend fun getMessages(
        convoId: String,
        limit: Int = 50,
        sinceSeq: Int? = null,
        type: String? = "all"
    ): Triple<List<BlueCatbirdMlsChatDefsMessageView>, Int?, BlueCatbirdMlsChatGetMessagesGapInfo?> {
        Log.d(TAG, "Fetching messages for conversation: $convoId, sinceSeq: $sinceSeq")
        val queryParams = buildMap {
            put("convoId", convoId)
            put("limit", limit.coerceIn(1, 100).toString())
            sinceSeq?.let { put("sinceSeq", it.toString()) }
            type?.let { put("type", it) }
        }

        val response = client.networkService.performRequest<JsonElement>(
            method = "GET",
            endpoint = "blue.catbird.mlsChat.getMessages",
            queryParams = queryParams,
            headers = mapOf("Accept" to "application/json")
        )

        if (response.responseCode == 429) {
            throw MLSAPIError.RateLimited()
        }

        if (response.responseCode !in 200..299) {
            throw MLSAPIError.HttpError(
                statusCode = response.responseCode,
                message = "Failed to fetch messages"
            )
        }

        val root = response.data?.jsonObject
            ?: throw MLSAPIError.InvalidResponse(message = "Failed to decode messages response")

        val messages = root["messages"]
            ?.jsonArray
            ?.map { element -> element.jsonObject.toMessageView() }
            .orEmpty()
        val lastSeq = messages.maxOfOrNull { it.seq }

        Log.d(TAG, "Fetched ${messages.size} messages, lastSeq: $lastSeq")
        return Triple(messages, lastSeq, null)
    }

    /**
     * Send an encrypted message to an MLS conversation using Petrel client
     *
     * @param convoId Conversation identifier
     * @param msgId Message identifier (client-generated)
     * @param ciphertext MLS encrypted message ciphertext bytes (MUST be padded to paddedSize, actual size encrypted inside)
     * @param epoch MLS epoch number when message was encrypted
     * @param paddedSize Padded ciphertext size (bucket size: 512, 1024, 2048, 4096, 8192, or multiples of 8192)
     * @param senderDid DID of the message sender
     * @param idempotencyKey Optional client-generated UUID for idempotent retries (auto-generated if null)
     * @return Quad of messageId, receivedAt timestamp, server-assigned seq, and echoed epoch
     * @throws MLSAPIError on failure
     *
     * Note: For metadata privacy, only paddedSize is sent. Actual message size is encrypted inside the MLS ciphertext.
     *       Server now returns real seq and epoch for immediate cache updates (no placeholder seq=0).
     */
    suspend fun sendMessage(
        convoId: String,
        msgId: String,
        ciphertext: ByteArray,
        epoch: Int,
        paddedSize: Int,
        senderDid: String,
        idempotencyKey: String? = null,
        confirmationTag: String? = null
    ): SendMessageResult {
        val startTime = System.currentTimeMillis()
        // Generate idempotency key if not provided
        val idemKey = idempotencyKey ?: UUID.randomUUID().toString().lowercase()
        Log.i(TAG, "🌐 [sendMessage] START - convoId: $convoId, msgId: $msgId, epoch: $epoch, ciphertext: ${ciphertext.size} bytes, paddedSize: $paddedSize (actual size hidden), idempotencyKey: $idemKey")

        val request = SendMessageRequest(
            convoId = convoId,
            msgId = msgId,
            ciphertext = Bytes(data = ciphertext),
            epoch = epoch,
            paddedSize = paddedSize,
            delivery = "persistent",
            confirmationTag = confirmationTag
        )

        Log.d(TAG, "📍 [sendMessage] Calling API...")
        val (responseCode, output, errorBody) = performSendMessageRequest(request)

        if (responseCode == 409) {
            val ms = System.currentTimeMillis() - startTime
            val error = parse409Error(errorBody)
            Log.w(TAG, "⚠️ [sendMessage] 409 ${error::class.simpleName} after ${ms}ms — $errorBody")
            throw error
        }

        if (responseCode != 200 || output == null) {
            val ms = System.currentTimeMillis() - startTime
            Log.e(TAG, "❌ [sendMessage] HTTP $responseCode after ${ms}ms")
            throw MLSAPIError.HttpError(statusCode = responseCode, message = "Failed to send message")
        }

        val ms = System.currentTimeMillis() - startTime
        Log.i(TAG, "✅ [sendMessage] SUCCESS - msgId: ${output.messageId}, seq: ${output.seq}, epoch: ${output.epoch} in ${ms}ms")
        return SendMessageResult(
            messageId = output.messageId,
            receivedAt = output.receivedAt.toString(),
            seq = output.seq,
            epoch = output.epoch
        )
    }

    /**
     * Report a recovery failure to the server (spec §8.6).
     * Best-effort — does not throw on failure.
     */
    suspend fun reportRecoveryFailure(
        convoId: String,
        failureType: String = "external_commit_exhausted"
    ) {
        Log.i(TAG, "[reportRecoveryFailure] convoId=$convoId, type=$failureType")
        try {
            val body = kotlinx.serialization.json.buildJsonObject {
                put("convoId", kotlinx.serialization.json.JsonPrimitive(convoId))
                put("failureType", kotlinx.serialization.json.JsonPrimitive(failureType))
            }
            client.networkService.performRequest<JsonElement>(
                method = "POST",
                endpoint = "blue.catbird.mlsChat.reportRecoveryFailure",
                body = kotlinx.serialization.json.Json.encodeToString(body),
                headers = mapOf("Content-Type" to "application/json")
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to report recovery failure for $convoId: ${e.message}")
        }
    }

    /**
     * Send an ephemeral typing indicator event to a conversation.
     *
     * Uses v2 sendMessage with `delivery=ephemeral` and action:
     * - "typing" for typing start
     * - "typingStop" for typing stop
     */
    suspend fun sendTypingIndicator(
        convoId: String,
        isTyping: Boolean
    ) {
        // Rate limit typing indicators at the API level
        val now = System.currentTimeMillis()
        if (isTyping && now - lastTypingIndicatorSentAt < TYPING_MIN_INTERVAL_MS) {
            Log.d(TAG, "Skipping typing indicator (rate limited locally)")
            return
        }

        val action = if (isTyping) "typing" else "typingStop"
        val msgId = UUID.randomUUID().toString().lowercase()
        Log.d(TAG, "Sending typing indicator for $convoId: action=$action")

        val request = SendMessageRequest(
            convoId = convoId,
            msgId = msgId,
            ciphertext = Bytes(data = TYPING_NOOP_CIPHERTEXT),
            epoch = 0,
            paddedSize = TYPING_NOOP_CIPHERTEXT_SIZE,
            delivery = "ephemeral",
            action = action
        )

        val (responseCode, output, _) = performSendMessageRequest(request)
        if (responseCode != 200 || output == null) {
            throw MLSAPIError.HttpError(
                statusCode = responseCode,
                message = "Failed to send typing indicator"
            )
        }

        lastTypingIndicatorSentAt = now
    }

    /**
     * Send a reaction to a message in a conversation.
     *
     * Reactions are sent as ephemeral messages via sendMessage with action "reaction"
     * or "reactionRemove", matching the iOS/catmos implementation.
     *
     * @param conversationId Conversation ID
     * @param messageId Message ID to react to
     * @param emoji Emoji string (e.g. "👍")
     * @param action "add" or "remove"
     */
    suspend fun sendReaction(
        conversationId: String,
        messageId: String,
        emoji: String,
        action: String
    ) {
        val reactionAction = if (action == "remove") "reactionRemove" else "reaction"
        val msgId = UUID.randomUUID().toString().lowercase()
        Log.d(TAG, "Sending reaction for $conversationId: msg=$messageId, emoji=$emoji, action=$action")

        // Encode reaction payload as ciphertext placeholder (server routes by action, not content)
        val payloadJson = """{"messageId":"$messageId","emoji":"$emoji","action":"$action"}"""
        val ciphertext = payloadJson.toByteArray()

        val request = SendMessageRequest(
            convoId = conversationId,
            msgId = msgId,
            ciphertext = Bytes(data = ciphertext),
            epoch = 0,
            paddedSize = ciphertext.size,
            delivery = "ephemeral",
            action = reactionAction
        )

        val (responseCode, output, _) = performSendMessageRequest(request)
        if (responseCode != 200 || output == null) {
            throw MLSAPIError.HttpError(
                statusCode = responseCode,
                message = "Failed to send reaction"
            )
        }
    }

    /**
     * Android's generated sendMessage input serializes ByteArray ciphertext as a JSON number array.
     * Use the raw request path with Petrel's Bytes wrapper so the wire format is ATProto `$bytes`.
     */
    private suspend fun performSendMessageRequest(
        request: SendMessageRequest
    ): Triple<Int, BlueCatbirdMlsChatSendMessageOutput?, String?> {
        val response = client.networkService.performRequest<BlueCatbirdMlsChatSendMessageOutput>(
            method = "POST",
            endpoint = "blue.catbird.mlsChat.sendMessage",
            headers = mapOf(
                "Content-Type" to "application/json",
                "Accept" to "application/json"
            ),
            body = kotlinx.serialization.json.Json.encodeToString(request)
        )

        return Triple(response.responseCode, response.data, response.errorBody)
    }

    // MARK: Key Packages

    /**
     * Publish an MLS key package using Petrel client
     *
     * @param keyPackage Base64-encoded MLS key package
     * @param cipherSuite Cipher suite of the key package (e.g., "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519")
     * @param expiresAt Optional expiration timestamp
     * @param idempotencyKey Optional client-generated UUID for idempotent retries (auto-generated if null)
     * @throws MLSAPIError on failure
     */
    suspend fun publishKeyPackage(
        keyPackage: ByteArray,
        cipherSuite: String,
        expiresAt: Instant? = null,
        idempotencyKey: String? = null
    ) {
        // Generate idempotency key if not provided
        val idemKey = idempotencyKey ?: UUID.randomUUID().toString().lowercase()
        Log.d(TAG, "Publishing key package with cipher suite: $cipherSuite, ${keyPackage.size} bytes, idempotencyKey: $idemKey")

        // Bytes type handles base64 encoding internally during serialization.
        val keyPackageBytes = Bytes(keyPackage)

        val input = BlueCatbirdMlsChatPublishKeyPackagesInput(
            action = "publish",
            keyPackages = listOf(
                BlueCatbirdMlsChatPublishKeyPackagesKeyPackageItem(
                    keyPackage = keyPackageBytes,
                    cipherSuite = cipherSuite,
                    expires = ATProtocolDate(expiresAt?.toString() ?: Date().toISOString())
                )
            )
        )

        val (responseCode, _) = client.blue.catbird.mlschat.publishKeyPackages(input)

        if (responseCode != 200) {
            throw MLSAPIError.HttpError(statusCode = responseCode, message = "Failed to publish key package")
        }

        Log.d(TAG, "Published key package successfully")
    }

    /**
     * Get key packages for one or more DIDs using Petrel client
     *
     * @param dids Array of DIDs to fetch key packages for
     * @param cipherSuite Optional filter by cipher suite (e.g., "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519")
     * @return Pair of available key packages and missing DIDs
     * @throws MLSAPIError on failure
     */
    suspend fun getKeyPackages(
        dids: List<String>,
        cipherSuite: String? = DEFAULT_CIPHER_SUITE
    ): Pair<List<BlueCatbirdMlsChatDefsKeyPackageRef>, List<String>?> {
        Log.i(TAG, "🌐 [getKeyPackages] START - dids: ${dids.size}, cipherSuite: ${cipherSuite ?: "omitted"}")

        val queryItems = buildList {
            dids.forEach { did -> add("dids" to did) }
            cipherSuite?.let { add("cipherSuite" to it) }
        }

        Log.d(TAG, "📍 [getKeyPackages] Calling API...")
        val response = client.networkService.performRequest<BlueCatbirdMlsChatGetKeyPackagesOutput>(
            method = "GET",
            endpoint = "blue.catbird.mlsChat.getKeyPackages",
            queryItems = queryItems,
            headers = mapOf("Accept" to "application/json")
        )
        val responseCode = response.responseCode
        val output = response.data

        if (responseCode != 200 || output == null) {
            Log.e(TAG, "❌ [getKeyPackages] HTTP $responseCode")
            throw MLSAPIError.HttpError(statusCode = responseCode, message = "Failed to fetch key packages")
        }

        // 🛡️ Deduplicate identical key package payloads (same DID + identical bundle)
        val seenPackages = mutableSetOf<String>()
        val dedupedPackages = output.keyPackages.filter { kp ->
            val signature = "${kp.did}#${kp.keyPackage}"
            if (seenPackages.contains(signature)) {
                Log.w(TAG, "⚠️ [getKeyPackages] Duplicate key package payload detected for DID: ${kp.did}")
                false
            } else {
                seenPackages.add(signature)
                true
            }
        }

        val duplicateCount = output.keyPackages.size - dedupedPackages.size
        if (duplicateCount > 0) {
            Log.w(TAG, "⚠️ [getKeyPackages] Removed $duplicateCount duplicate payload(s); retained ${dedupedPackages.size}")
        }

        Log.i(TAG, "✅ [getKeyPackages] SUCCESS - ${dedupedPackages.size} unique packages after deduplication, missing: ${output.missing?.size ?: 0}")
        return Pair(dedupedPackages, output.missing?.map { it.toString() })
    }

    /**
     * Get statistics about published key packages using Petrel client
     *
     * @return Key package stats
     * @throws MLSAPIError on failure
     */
    suspend fun getKeyPackageStats(): KeyPackageStats {
        Log.d(TAG, "Fetching key package stats")
        val (responseCode, output) = client.blue.catbird.mlschat.publishKeyPackages(
            BlueCatbirdMlsChatPublishKeyPackagesInput(action = "stats")
        )

        if (responseCode != 200 || output == null) {
            throw MLSAPIError.HttpError(statusCode = responseCode, message = "Failed to fetch key package stats")
        }

        val stats = output.stats

        return KeyPackageStats(
            available = stats.available.toInt(),
            total = stats.published.toInt(),
            threshold = 10
        )
    }

    /**
     * Get the server-side key package count for a specific registered device.
     *
     * @param deviceId Device ID returned from registerDevice
     * @return Key package count for this device, or null if the device is not registered server-side
     * @throws MLSAPIError on failure
     */
    suspend fun getDeviceKeyPackageCount(deviceId: String): Int? {
        Log.d(TAG, "Fetching key package count for device: $deviceId")

        val (responseCode, output) = client.blue.catbird.mlschat.listDevices(
            BlueCatbirdMlsChatListDevicesParameters()
        )

        if (responseCode != 200 || output == null) {
            throw MLSAPIError.HttpError(
                statusCode = responseCode,
                message = "Failed to fetch registered devices"
            )
        }

        return output.devices.firstOrNull { it.deviceId == deviceId }?.keyPackageCount?.toInt()
    }

    suspend fun registerDevice(
        deviceName: String,
        deviceUUID: String?,
        keyPackages: List<BlueCatbirdMlsChatRegisterDeviceKeyPackageItem>,
        signaturePublicKey: ByteArray,
        pushToken: String? = null
    ): Pair<Int, BlueCatbirdMlsChatRegisterDeviceOutput?> {
        val request = RegisterDeviceRequest(
            deviceName = deviceName,
            deviceUUID = deviceUUID,
            keyPackages = keyPackages,
            signaturePublicKey = Bytes(data = signaturePublicKey),
            pushToken = pushToken
        )

        val response = client.networkService.performRequest<BlueCatbirdMlsChatRegisterDeviceOutput>(
            method = "POST",
            endpoint = "blue.catbird.mlsChat.registerDevice",
            headers = mapOf(
                "Content-Type" to "application/json",
                "Accept" to "application/json"
            ),
            body = kotlinx.serialization.json.Json.encodeToString(request)
        )

        return response.responseCode to response.data
    }

    /**
     * Publish a batch of MLS key packages using Petrel client
     *
     * @param packages List of key packages to publish
     * @return Batch upload result
     * @throws MLSAPIError on failure
     */
    suspend fun publishKeyPackagesBatch(
        packages: List<MLSKeyPackageUploadData>,
        deviceId: String? = null
    ): UploadKeyPackagesBatchResult {
        Log.i(TAG, "🌐 [publishKeyPackagesBatch] START - packages: ${packages.size}, deviceId: ${deviceId ?: "none"}")

        val input = BlueCatbirdMlsChatPublishKeyPackagesInput(
            action = if (packages.size > 1) "publishBatch" else "publish",
            deviceId = deviceId,
            keyPackages = packages.map { pkg ->
                BlueCatbirdMlsChatPublishKeyPackagesKeyPackageItem(
                    keyPackage = Bytes(android.util.Base64.decode(pkg.keyPackage, android.util.Base64.NO_WRAP)),
                    cipherSuite = pkg.cipherSuite,
                    expires = ATProtocolDate(pkg.expires ?: Date().toISOString())
                )
            }
        )

        Log.d(TAG, "📍 [publishKeyPackagesBatch] Calling API...")
        val (responseCode, output) = client.blue.catbird.mlschat.publishKeyPackages(input)

        if (responseCode != 200 || output == null) {
            Log.e(TAG, "❌ [publishKeyPackagesBatch] HTTP $responseCode")
            throw MLSAPIError.HttpError(statusCode = responseCode, message = "Failed to publish key packages batch")
        }

        val succeeded = output.publishResult?.succeeded ?: 0
        val failed = output.publishResult?.failed ?: 0
        Log.i(TAG, "✅ [publishKeyPackagesBatch] SUCCESS - succeeded: $succeeded, failed: $failed")
        return UploadKeyPackagesBatchResult(
            succeeded = succeeded,
            failed = failed
        )
    }

    data class SubscriptionTicketResult(
        val ticket: String,
        val endpoint: String?,
        val expiresAt: String
    )

    suspend fun getSubscriptionTicket(convoIds: List<String>? = null): SubscriptionTicketResult {
        val input = BlueCatbirdMlsChatGetSubscriptionTicketInput(convoIds = convoIds)
        val (responseCode, output) = client.blue.catbird.mlschat.getSubscriptionTicket(input)
        if (responseCode != 200 || output == null) {
            throw MLSAPIError.HttpError(
                statusCode = responseCode,
                message = "Failed to get subscription ticket"
            )
        }

        return SubscriptionTicketResult(
            ticket = output.ticket,
            endpoint = output.endpoint?.toString(),
            expiresAt = output.expiresAt.toString()
        )
    }

    /**
     * Subscribe to real-time events via WebSocket.
     * Returns a Flow of typed realtime messages from petrel-kotlin.
     *
     * @param cursor Optional cursor to resume from
     * @param websocketClient Optional HttpClient with WebSocket support
     */
    fun subscribeRealtimeEvents(
        cursor: String? = null,
        websocketClient: HttpClient? = null
    ): Flow<MlsChatRealtimeMessage> {
        return client.blue.catbird.mlschat.subscribeEvents(
            convoIds = null,
            cursor = cursor,
            websocketClient = websocketClient
        )
    }

    suspend fun updateCursor(
        convoId: String,
        cursor: String? = null,
        messageId: String? = null,
        markRead: Boolean = false
    ) {
        // updateCursor now only takes convoId and cursor (both required).
        // messageId and markRead are no longer supported by the generated type.
        val cursorValue = cursor ?: messageId ?: "0"
        val input = BlueCatbirdMlsChatUpdateCursorInput(
            convoId = convoId,
            cursor = cursorValue
        )
        val (responseCode, output) = client.blue.catbird.mlschat.updateCursor(input)
        if (responseCode != 200 || output == null) {
            throw MLSAPIError.HttpError(
                statusCode = responseCode,
                message = "Failed to update cursor"
            )
        }
    }

    // MARK: Read Receipts

    /**
     * Send a read receipt for a conversation up to a specific message.
     * Uses the updateCursor endpoint with markRead=true.
     *
     * @param conversationId Conversation identifier
     * @param messageId The last message ID the user has read
     */
    suspend fun sendReadReceipt(conversationId: String, messageId: String) {
        Log.d(TAG, "Sending read receipt for $conversationId, messageId: $messageId")
        updateCursor(
            convoId = conversationId,
            messageId = messageId,
            markRead = true
        )
    }

    // MARK: Epoch Synchronization

    /**
     * Get the current epoch for a conversation
     *
     * @param convoId Conversation identifier
     * @return Current epoch number
     * @throws MLSAPIError on failure
     */
    suspend fun getEpoch(convoId: String): Int {
        Log.d(TAG, "Fetching epoch for conversation: $convoId")

        val input = BlueCatbirdMlsChatGetGroupStateParameters(
            convoId = convoId,
            include = "epoch"
        )

        val (responseCode, output) = client.blue.catbird.mlschat.getGroupState(input)
        val currentEpoch = output?.epoch

        if (responseCode != 200 || currentEpoch == null) {
            throw MLSAPIError.HttpError(statusCode = responseCode, message = "Failed to fetch epoch")
        }

        Log.d(TAG, "Current epoch for $convoId: $currentEpoch")
        return currentEpoch
    }

    /**
     * Get commit messages within an epoch range
     *
     * @param convoId Conversation identifier
     * @param fromEpoch Starting epoch (inclusive)
     * @param toEpoch Ending epoch (inclusive), defaults to current epoch if null
     * @return List of commit messages
     * @throws MLSAPIError on failure
     */
    suspend fun getCommits(
        convoId: String,
        fromEpoch: Int,
        toEpoch: Int? = null
    ): List<BlueCatbirdMlsGetCommitsCommitMessage> {
        Log.d(TAG, "Fetching commits for $convoId from epoch $fromEpoch to ${toEpoch ?: "current"}")
        throw MLSAPIError.InvalidResponse(
            message = "getCommits is not supported by blue.catbird.mlsChat; use getMessages(type = \"commit\") instead."
        )
    }

    /**
     * Get Welcome message for joining a conversation
     *
     * @param convoId Conversation identifier
     * @return Welcome message data
     * @throws MLSAPIError on failure
     */
    suspend fun getWelcome(convoId: String): ByteArray {
        Log.d(TAG, "Fetching Welcome message for conversation: $convoId")

        val input = BlueCatbirdMlsChatGetGroupStateParameters(
            convoId = convoId,
            include = "welcome"
        )

        val (responseCode, output) = client.blue.catbird.mlschat.getGroupState(input)
        val welcomeBase64 = output?.welcome

        if (responseCode != 200) {
            throw MLSAPIError.HttpError(statusCode = responseCode, message = "Failed to fetch Welcome message")
        }

        val welcomeData = welcomeBase64?.data
        if (welcomeData == null || welcomeData.isEmpty()) {
            Log.i(TAG, "Welcome not yet available for conversation: $convoId")
            throw MLSAPIError.WelcomePending(
                message = "Welcome is not yet available for conversation $convoId"
            )
        }

        Log.d(TAG, "Fetched Welcome message for $convoId, ${welcomeData.size} bytes")
        return welcomeData
    }

    suspend fun getGroupInfo(convoId: String, maxRetries: Int = 3): GroupStateSnapshot {
        Log.d(TAG, "Fetching GroupInfo for conversation: $convoId")

        var lastError: Exception? = null

        for (attempt in 1..maxRetries) {
            val response = client.networkService.performRequest<JsonElement>(
                method = "GET",
                endpoint = "blue.catbird.mlsChat.getGroupState",
                queryParams = mapOf(
                    "convoId" to convoId,
                    "include" to "groupInfo,epoch"
                ),
                headers = mapOf("Accept" to "application/json")
            )

            // Check for transient server errors that warrant retry (matching Swift: 502, 503, 504)
            val isTransient = response.responseCode in listOf(502, 503, 504)
            if (isTransient && attempt < maxRetries) {
                val delaySec = attempt.toLong()
                Log.w(TAG, "⚠️ [getGroupInfo] Transient error ${response.responseCode} on attempt $attempt, retrying in ${delaySec}s...")
                kotlinx.coroutines.delay(delaySec * 1000)
                continue
            }

            if (response.responseCode == 429) {
                val retryAfter = response.data?.jsonObject?.get("retryAfter")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                throw MLSAPIError.RateLimited(retryAfterSeconds = retryAfter)
            }

            if (response.responseCode != 200) {
                throw MLSAPIError.HttpError(
                    statusCode = response.responseCode,
                    message = "Failed to fetch GroupInfo for conversation $convoId (HTTP ${response.responseCode})"
                )
            }

            val output = response.data?.jsonObject
                ?: throw MLSAPIError.InvalidResponse(
                    message = "Missing JSON body in getGroupState response for conversation $convoId"
                )

            val groupInfoBase64 = output.stringOrNull("groupInfo")
            if (groupInfoBase64.isNullOrBlank()) {
                throw MLSAPIError.InvalidResponse(
                    message = "Missing groupInfo in getGroupState response for conversation $convoId"
                )
            }

            val groupInfo = try {
                android.util.Base64.decode(groupInfoBase64, android.util.Base64.NO_WRAP)
            } catch (_: IllegalArgumentException) {
                try {
                    android.util.Base64.decode(
                        groupInfoBase64,
                        android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE
                    )
                } catch (e: IllegalArgumentException) {
                    throw MLSAPIError.InvalidResponse(
                        message = "Invalid base64 in groupInfo response for conversation $convoId"
                    )
                }
            }

            val epoch = output["epoch"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
            val expiresAt = output.stringOrNull("expiresAt")

            Log.d(
                TAG,
                "✅ [getGroupInfo] Success on attempt $attempt - epoch=${epoch ?: -1}, size=${groupInfo.size} bytes"
            )

            return GroupStateSnapshot(
                groupInfo = groupInfo,
                epoch = epoch,
                expiresAt = expiresAt
            )
        }

        // All retries exhausted (only reachable for transient errors)
        throw lastError
            ?: MLSAPIError.HttpError(statusCode = 500, message = "All $maxRetries retry attempts failed for $convoId")
    }

    /**
     * Confirm successful or failed processing of Welcome message (two-phase commit)
     *
     * @param convoId Conversation identifier
     * @param success Whether Welcome was processed successfully
     * @param errorMessage Optional error details if success=false
     * @param maxRetries Maximum number of retries for transient errors (default: 3)
     * @throws MLSAPIError on failure
     */
    suspend fun confirmWelcome(
        convoId: String,
        success: Boolean,
        errorMessage: String? = null,
        maxRetries: Int = 3
    ) {
        Log.i(TAG, "📤 [confirmWelcome] START - convoId: $convoId, success: $success")
        throw MLSAPIError.InvalidResponse(
            message = "confirmWelcome has no blue.catbird.mlsChat equivalent endpoint."
        )
    }

    /**
     * Request to rejoin an MLS conversation after local state loss
     *
     * @param convoId Conversation identifier to rejoin
     * @param keyPackage Fresh MLS KeyPackage string for re-adding to the group
     * @param reason Optional reason for rejoin request
     * @return Pair of request ID and pending status
     * @throws MLSAPIError on failure
     */
    suspend fun rejoin(
        convoId: String,
        keyPackage: String,
        reason: String? = null
    ): Pair<String, Boolean> {
        Log.i(TAG, "📤 [rejoin] Requesting rejoin for conversation: $convoId")

        val idempotencyKey = reason ?: UUID.randomUUID().toString()
        val input = BlueCatbirdMlsChatCommitGroupChangeInput(
            convoId = convoId,
            action = "rejoin",
            commit = Bytes(android.util.Base64.decode(keyPackage, android.util.Base64.NO_WRAP)),
            idempotencyKey = idempotencyKey
        )

        val response = client.blue.catbird.mlschat.commitGroupChange(input)
        val (responseCode, output, errorBody) = response

        if (responseCode == 409) {
            Log.w(TAG, "⚠️ [rejoin] 409 for $convoId — $errorBody")
            throw parse409Error(errorBody)
        }

        if (responseCode != 200 || output == null || !output.success) {
            Log.e(TAG, "❌ [rejoin] Failed with HTTP $responseCode")
            throw MLSAPIError.HttpError(statusCode = responseCode, message = "rejoin failed")
        }

        Log.i(TAG, "✅ [rejoin] SUCCESS - idempotencyKey: $idempotencyKey")
        return Pair(idempotencyKey, false)
    }

    /**
     * Get list of expected conversations for auto-rejoin detection
     *
     * @param deviceId Optional device ID to check (defaults to current device from auth)
     * @return Output containing conversations user should be in but may be missing locally
     * @throws MLSAPIError on failure
     */
    suspend fun getExpectedConversations(
        deviceId: String? = null
    ): BlueCatbirdMlsGetExpectedConversationsOutput {
        Log.i(TAG, "📤 [getExpectedConversations] Fetching expected conversations")

        if (deviceId != null) {
            Log.w(TAG, "⚠️ [getExpectedConversations] deviceId filter is not supported by mlsChat.getConvos")
        }

        val input = BlueCatbirdMlsChatGetConvosParameters(filter = "expected")
        val (responseCode, output) = client.blue.catbird.mlschat.getConvos(input)

        if (responseCode != 200 || output == null) {
            Log.e(TAG, "❌ [getExpectedConversations] Failed with HTTP $responseCode")
            throw MLSAPIError.HttpError(statusCode = responseCode, message = "getExpectedConversations failed")
        }

        val mappedOutput = BlueCatbirdMlsGetExpectedConversationsOutput(
            conversations = output.conversations.map { convo ->
                BlueCatbirdMlsGetExpectedConversationsExpectedConversation(
                    convoId = convo.conversationId,
                    name = convo.metadata?.name ?: convo.groupId,
                    memberCount = convo.members.size,
                    shouldBeInGroup = true,
                    lastActivity = convo.lastMessageAt,
                    needsRejoin = true,
                    deviceInGroup = null
                )
            }
        )

        Log.i(TAG, "✅ [getExpectedConversations] SUCCESS - found ${mappedOutput.conversations.size} conversations")
        return mappedOutput
    }

    // MARK: - Admin Operations

    /**
     * Remove a member from conversation (admin-only operation)
     *
     * @param convoId Conversation identifier
     * @param targetDid DID of member to remove
     * @param reason Optional reason for removal
     * @param idempotencyKey Optional client-generated UUID for idempotent retries (auto-generated if null)
     * @return Pair of success status and epoch hint
     * @throws MLSAPIError on failure
     */
    suspend fun removeMember(
        convoId: String,
        targetDid: String,
        reason: String? = null,
        idempotencyKey: String? = null
    ): Pair<Boolean, Int> {
        val idemKey = idempotencyKey ?: UUID.randomUUID().toString().lowercase()
        Log.i(TAG, "🌐 [removeMember] START - convoId: $convoId, targetDid: $targetDid, idempotencyKey: $idemKey")

        val input = BlueCatbirdMlsChatLeaveConvoInput(
            convoId = convoId,
            targetDid = DID.parse(targetDid)
        )

        val (responseCode, output) = client.blue.catbird.mlschat.leaveConvo(input)

        if (responseCode != 200 || output == null) {
            Log.e(TAG, "❌ [removeMember] HTTP $responseCode")
            throw MLSAPIError.HttpError(statusCode = responseCode, message = "Failed to remove member")
        }

        Log.i(TAG, "✅ [removeMember] SUCCESS - newEpoch: ${output.newEpoch}")
        return Pair(output.success, output.newEpoch)
    }

    /**
     * Send an MLS external commit used for manual rejoin / resync flows.
     *
     * @param convoId Conversation identifier
     * @param commit Serialized MLS external commit data, already base64 encoded
     * @param idempotencyKey Optional client-generated UUID for idempotent retries (auto-generated if null)
     * @return New epoch after processing the external commit
     * @throws MLSAPIError on failure
     */
    suspend fun sendCommit(
        convoId: String,
        commit: String,
        confirmationTag: String? = null,
        idempotencyKey: String? = null
    ): Long {
        val idemKey = idempotencyKey ?: UUID.randomUUID().toString().lowercase()
        Log.i(TAG, "🌐 [sendCommit] START - convoId: $convoId, commit: ${commit.length} bytes, idempotencyKey: $idemKey")

        val input = BlueCatbirdMlsChatCommitGroupChangeInput(
            convoId = convoId,
            action = "externalCommit",
            idempotencyKey = idemKey,
            memberDids = null,
            commit = Bytes(android.util.Base64.decode(commit, android.util.Base64.NO_WRAP)),
            welcome = null,
            keyPackageHashes = null,
            confirmationTag = confirmationTag?.let { Bytes(it.toByteArray(Charsets.UTF_8)) }
        )

        val response = client.blue.catbird.mlschat.commitGroupChange(input)
        val (responseCode, output, errorBody) = response

        if (responseCode == 409) {
            Log.w(TAG, "⚠️ [sendCommit] 409 for $convoId — $errorBody")
            throw parse409Error(errorBody)
        }

        if (responseCode != 200 || output == null) {
            throw MLSAPIError.HttpError(statusCode = responseCode, message = "Failed to send commit")
        }

        val newEpoch = output.newEpoch
            ?: throw MLSAPIError.InvalidResponse(message = "Missing newEpoch from commit response")

        Log.i(TAG, "✅ [sendCommit] SUCCESS - newEpoch: $newEpoch")
        return newEpoch.toLong()
    }

    suspend fun processExternalCommit(
        convoId: String,
        commit: ByteArray,
        confirmationTag: String? = null,
        idempotencyKey: String? = null
    ): Long {
        val commitBase64 = android.util.Base64.encodeToString(
            commit,
            android.util.Base64.NO_WRAP
        )
        return sendCommit(
            convoId = convoId,
            commit = commitBase64,
            confirmationTag = confirmationTag,
            idempotencyKey = idempotencyKey
        )
    }

    suspend fun refreshGroupInfo(convoId: String): Boolean {
        Log.i(TAG, "🌐 [refreshGroupInfo] START - convoId: $convoId")

        val requestBody = kotlinx.serialization.json.Json.encodeToString(
            BlueCatbirdMlsChatUpdateConvoInput(
                convoId = convoId,
                action = "refreshGroupInfo"
            )
        )

        val response = client.networkService.performRequest<JsonElement>(
            method = "POST",
            endpoint = "blue.catbird.mlsChat.updateConvo",
            headers = mapOf(
                "Content-Type" to "application/json",
                "Accept" to "application/json"
            ),
            body = requestBody
        )
        if (response.responseCode != 200) {
            throw MLSAPIError.HttpError(
                statusCode = response.responseCode,
                message = "Failed to refresh GroupInfo for conversation $convoId (HTTP ${response.responseCode})"
            )
        }

        val output = response.data?.jsonObject
            ?: throw MLSAPIError.InvalidResponse(
                message = "Missing JSON body in refreshGroupInfo response for conversation $convoId"
            )

        val success = output.booleanOrDefault("success", false)
        if (!success) {
            throw MLSAPIError.InvalidResponse(
                message = "refreshGroupInfo returned success=false for conversation $convoId"
            )
        }

        Log.i(TAG, "✅ [refreshGroupInfo] SUCCESS")
        return true
    }

    suspend fun publishGroupInfo(
        convoId: String,
        groupInfo: ByteArray,
        epoch: Long
    ): Boolean {
        require(epoch in 0..Int.MAX_VALUE.toLong()) {
            "Epoch $epoch is out of range for updateGroupInfo"
        }

        val groupInfoBytes = Bytes(groupInfo)

        Log.i(
            TAG,
            "🌐 [publishGroupInfo] START - convoId: $convoId, epoch: $epoch, bytes: ${groupInfo.size}"
        )

        val input = BlueCatbirdMlsChatUpdateConvoInput(
            convoId = convoId,
            action = "updateGroupInfo",
            groupInfo = groupInfoBytes,
            epoch = epoch.toInt()
        )

        val (responseCode, output) = client.blue.catbird.mlschat.updateConvo(input)
        if (responseCode != 200 || output == null) {
            throw MLSAPIError.HttpError(
                statusCode = responseCode,
                message = "Failed to publish GroupInfo for conversation $convoId"
            )
        }

        Log.i(TAG, "✅ [publishGroupInfo] SUCCESS")
        return output.success
    }

    /**
     * Promote a member to admin status
     *
     * @param convoId Conversation identifier
     * @param targetDid DID of member to promote
     * @param idempotencyKey Optional client-generated UUID for idempotent retries (auto-generated if null)
     * @return Success status
     * @throws MLSAPIError on failure
     */
    suspend fun promoteAdmin(
        convoId: String,
        targetDid: String,
        idempotencyKey: String? = null
    ): Boolean {
        val idemKey = idempotencyKey ?: UUID.randomUUID().toString().lowercase()
        Log.i(TAG, "🌐 [promoteAdmin] START - convoId: $convoId, targetDid: $targetDid, idempotencyKey: $idemKey")

        val input = BlueCatbirdMlsChatUpdateConvoInput(
            convoId = convoId,
            action = "promoteAdmin",
            targetDid = DID.parse(targetDid)
        )

        val (responseCode, output) = client.blue.catbird.mlschat.updateConvo(input)

        if (responseCode != 200 || output == null) {
            Log.e(TAG, "❌ [promoteAdmin] HTTP $responseCode")
            throw MLSAPIError.HttpError(statusCode = responseCode, message = "Failed to promote admin")
        }

        Log.i(TAG, "✅ [promoteAdmin] SUCCESS")
        return output.success
    }

    /**
     * Demote an admin to regular member status
     *
     * @param convoId Conversation identifier
     * @param targetDid DID of admin to demote
     * @param idempotencyKey Optional client-generated UUID for idempotent retries (auto-generated if null)
     * @return Success status
     * @throws MLSAPIError on failure
     */
    suspend fun demoteAdmin(
        convoId: String,
        targetDid: String,
        idempotencyKey: String? = null
    ): Boolean {
        val idemKey = idempotencyKey ?: UUID.randomUUID().toString().lowercase()
        Log.i(TAG, "🌐 [demoteAdmin] START - convoId: $convoId, targetDid: $targetDid, idempotencyKey: $idemKey")

        val input = BlueCatbirdMlsChatUpdateConvoInput(
            convoId = convoId,
            action = "demoteAdmin",
            targetDid = DID.parse(targetDid)
        )

        val (responseCode, output) = client.blue.catbird.mlschat.updateConvo(input)

        if (responseCode != 200 || output == null) {
            Log.e(TAG, "❌ [demoteAdmin] HTTP $responseCode")
            throw MLSAPIError.HttpError(statusCode = responseCode, message = "Failed to demote admin")
        }

        Log.i(TAG, "✅ [demoteAdmin] SUCCESS")
        return output.success
    }

    // MARK: - Moderation

    /**
     * Report a member for ToS violations
     *
     * @param convoId Conversation identifier
     * @param targetDid DID of member to report
     * @param reason Reason for report (e.g., "harassment", "spam", "inappropriate")
     * @param details Optional additional details about the report
     * @param idempotencyKey Optional client-generated UUID for idempotent retries (auto-generated if null)
     * @return Report ID
     * @throws MLSAPIError on failure
     */
    suspend fun reportMember(
        convoId: String,
        targetDid: String,
        reason: String,
        details: String? = null,
        idempotencyKey: String? = null
    ): String {
        val idemKey = idempotencyKey ?: UUID.randomUUID().toString().lowercase()
        Log.i(TAG, "🌐 [reportMember] START - convoId: $convoId, targetDid: $targetDid, reason: $reason, idempotencyKey: $idemKey")

        // TODO: reportMember endpoint was removed from generated types.
        // Use reportSpam as a replacement for now.
        val input = BlueCatbirdMlsChatReportSpamInput(
            convoId = convoId,
            reportedDid = DID.parse(targetDid),
            reason = details ?: reason
        )

        val (responseCode, output) = client.blue.catbird.mlschat.reportSpam(input)
        val reportId = output?.id

        if (responseCode != 200 || reportId == null) {
            Log.e(TAG, "❌ [reportMember] HTTP $responseCode")
            throw MLSAPIError.HttpError(statusCode = responseCode, message = "Failed to report member")
        }

        Log.i(TAG, "✅ [reportMember] SUCCESS - reportId: $reportId")
        return reportId
    }

    /**
     * Get moderation reports for a conversation (admin-only)
     *
     * @param convoId Conversation identifier
     * @param limit Maximum number of reports to return (1-100, default: 50)
     * @param cursor Pagination cursor from previous response
     * @return Pair of reports list and optional next cursor
     * @throws MLSAPIError on failure
     */
    suspend fun getReports(
        convoId: String,
        limit: Int = 50,
        cursor: String? = null
    ): Pair<List<BlueCatbirdMlsGetReportsReportView>, String?> {
        Log.i(TAG, "🌐 [getReports] START - convoId: $convoId, limit: $limit")

        // TODO: getReports endpoint was removed from generated types.
        // Returning empty results until a replacement endpoint is available.
        Log.w(TAG, "⚠️ [getReports] Endpoint no longer available in generated types")
        val mappedReports = emptyList<BlueCatbirdMlsGetReportsReportView>()

        Log.i(TAG, "✅ [getReports] Returning empty (endpoint removed) - 0 reports")
        return Pair(mappedReports, null)
    }

    /**
     * Resolve a moderation report (admin-only)
     *
     * @param reportId Report identifier
     * @param action Action taken (e.g., "removed", "warned", "dismissed")
     * @param notes Optional notes about the resolution
     * @param idempotencyKey Optional client-generated UUID for idempotent retries (auto-generated if null)
     * @return Success status
     * @throws MLSAPIError on failure
     */
    suspend fun resolveReport(
        reportId: String,
        action: String,
        notes: String? = null,
        idempotencyKey: String? = null
    ): Boolean {
        val idemKey = idempotencyKey ?: UUID.randomUUID().toString().lowercase()
        Log.i(TAG, "🌐 [resolveReport] START - reportId: $reportId, action: $action, idempotencyKey: $idemKey")
        throw MLSAPIError.InvalidResponse(
            message = "resolveReport requires convoId in blue.catbird.mlsChat.report; legacy signature cannot be migrated safely."
        )
    }

    // MARK: - Blocking

    /**
     * Check block relationships between users before creating conversations
     *
     * @param dids Array of DIDs to check for blocks
     * @return Block relationship information
     * @throws MLSAPIError on failure
     */
    suspend fun checkBlocks(dids: List<String>): BlueCatbirdMlsCheckBlocksOutput {
        Log.i(TAG, "🌐 [checkBlocks] START - dids: ${dids.size}")

        val input = BlueCatbirdMlsChatBlocksInput(
            action = "check",
            dids = dids.map { DID.parse(it) }
        )

        val (responseCode, output) = client.blue.catbird.mlschat.blocks(input)

        if (responseCode != 200 || output == null) {
            Log.e(TAG, "❌ [checkBlocks] HTTP $responseCode")
            throw MLSAPIError.HttpError(statusCode = responseCode, message = "Failed to check blocks")
        }

        val mappedBlocks = output.blocks?.map { block ->
            BlueCatbirdMlsCheckBlocksBlockRelationship(
                blockerDid = block.blockerDid,
                blockedDid = block.blockedDid,
                createdAt = block.createdAt,
                blockUri = block.blockUri?.toString()
            )
        } ?: emptyList()

        val checkedAt = output.checkedAt ?: ATProtocolDate(Instant.now().toString())
        Log.i(TAG, "✅ [checkBlocks] SUCCESS - ${mappedBlocks.size} blocks found")
        return BlueCatbirdMlsCheckBlocksOutput(blocks = mappedBlocks, checkedAt = checkedAt)
    }

    /**
     * Get block status for members in a conversation
     *
     * @param convoId Conversation identifier
     * @return List of block statuses
     * @throws MLSAPIError on failure
     */
    suspend fun getBlockStatus(convoId: String): List<BlueCatbirdMlsCheckBlocksBlockRelationship> {
        Log.i(TAG, "🌐 [getBlockStatus] START - convoId: $convoId")

        val input = BlueCatbirdMlsChatBlocksInput(
            action = "getStatus",
            convoId = convoId
        )

        val (responseCode, output) = client.blue.catbird.mlschat.blocks(input)

        if (responseCode != 200 || output == null) {
            Log.e(TAG, "❌ [getBlockStatus] HTTP $responseCode")
            throw MLSAPIError.HttpError(statusCode = responseCode, message = "Failed to get block status")
        }

        val mappedBlocks = output.blocks?.map { block ->
            BlueCatbirdMlsCheckBlocksBlockRelationship(
                blockerDid = block.blockerDid,
                blockedDid = block.blockedDid,
                createdAt = block.createdAt,
                blockUri = block.blockUri?.toString()
            )
        } ?: emptyList()

        Log.i(TAG, "✅ [getBlockStatus] SUCCESS - ${mappedBlocks.size} blocks")
        return mappedBlocks
    }

    /**
     * Handle block/unblock change from Bluesky, updating conversations automatically
     *
     * @param blockerDid DID of the user who blocked/unblocked
     * @param blockedDid DID that was blocked or unblocked
     * @param action Action taken ("block" or "unblock")
     * @return List of affected conversation IDs
     * @throws MLSAPIError on failure
     */
    suspend fun handleBlockChange(
        blockerDid: String,
        blockedDid: String,
        action: String
    ): List<BlueCatbirdMlsHandleBlockChangeAffectedConvo> {
        Log.i(TAG, "🌐 [handleBlockChange] START - blockerDid: $blockerDid, blockedDid: $blockedDid, action: $action")

        val normalizedAction = when (action.lowercase()) {
            "block" -> "create"
            "unblock" -> "delete"
            else -> action
        }

        val input = BlueCatbirdMlsChatBlocksInput(
            action = "handleChange",
            did = DID.parse(blockerDid),
            blockRecord = BlueCatbirdMlsChatBlocksBlockChangeRecord(
                action = normalizedAction,
                blockerDid = DID.parse(blockerDid),
                blockedDid = DID.parse(blockedDid)
            )
        )

        val (responseCode, output) = client.blue.catbird.mlschat.blocks(input)

        if (responseCode != 200 || output == null) {
            Log.e(TAG, "❌ [handleBlockChange] HTTP $responseCode")
            throw MLSAPIError.HttpError(statusCode = responseCode, message = "Failed to handle block change")
        }

        val mappedChanges = output.changes?.map { change ->
            BlueCatbirdMlsHandleBlockChangeAffectedConvo(
                convoId = change.convoId,
                action = change.action,
                adminNotified = false,
                notificationSentAt = null
            )
        } ?: emptyList()

        if (mappedChanges.isNotEmpty()) {
            Log.w(TAG, "⚠️ [handleBlockChange] mlsChat.blocks omits admin notification metadata; using defaults")
        }

        Log.i(TAG, "✅ [handleBlockChange] SUCCESS - ${mappedChanges.size} conversations affected")
        return mappedChanges
    }



    /**
     * Get detailed key package status including consumption history (Phase 3)
     *
     * @param limit Maximum number of consumed packages to return in history (1-100, default: 20)
     * @param cursor Pagination cursor from previous response
     * @return Key package status with available/consumed counts and history
     * @throws MLSAPIError on failure
     */
    suspend fun getKeyPackageStatus(
        limit: Int = 20,
        cursor: String? = null
    ): BlueCatbirdMlsGetKeyPackageStatusOutput {
        Log.i(TAG, "🌐 [getKeyPackageStatus] START - limit: $limit, cursor: ${cursor ?: "none"}")

        val input = BlueCatbirdMlsChatGetKeyPackageStatusParameters(
            limit = limit,
            cursor = cursor
        )

        val (responseCode, output) = client.blue.catbird.mlschat.getKeyPackageStatus(input)

        if (responseCode != 200 || output == null) {
            Log.e(TAG, "❌ [getKeyPackageStatus] HTTP $responseCode")
            throw MLSAPIError.HttpError(statusCode = responseCode, message = "Failed to get key package status")
        }

        // Output structure changed: stats contains totalAvailable/totalConsumed,
        // status is a list of individual package items, history is a list of history items.
        val stats = output.stats
        val available = stats?.totalAvailable ?: 0
        val consumed = stats?.totalConsumed ?: 0

        val mappedOutput = BlueCatbirdMlsGetKeyPackageStatusOutput(
            totalUploaded = available + consumed,
            available = available,
            consumed = consumed,
            reserved = null,
            consumedPackages = null,
            cursor = output.cursor
        )

        Log.i(TAG, "✅ [getKeyPackageStatus] SUCCESS - available: ${mappedOutput.available}/${mappedOutput.totalUploaded}, consumed: ${mappedOutput.consumed}, reserved: ${mappedOutput.reserved ?: 0}")
        return mappedOutput
    }

    // MARK: - Key Package Synchronization (NoMatchingKeyPackage Prevention)

    /**
     * Synchronize key packages between client and server to prevent NoMatchingKeyPackage errors.
     *
     * This is the primary method to prevent the NoMatchingKeyPackage bug:
     * - Compares local key package hashes against server-side available packages
     * - Deletes any "orphaned" server packages that no longer have local private keys
     * - Returns sync status including deleted orphan count
     *
     * MULTI-DEVICE SUPPORT:
     * deviceId is REQUIRED. Only syncs key packages belonging to that specific device.
     * This prevents Device A from accidentally deleting Device B's packages.
     *
     * Should be called:
     * - On app launch after device registration
     * - After account switch
     * - When recovering from storage corruption
     *
     * @param localHashes SHA256 hex hashes of key packages in local storage
     * @param deviceId Device ID (REQUIRED) - the deviceId returned from registerDevice
     * @return SyncKeyPackagesResult with sync stats
     * @throws MLSAPIError on failure
     */
    /**
     * Synchronize key packages between client and server using Petrel client
     *
     * @param deviceId Device identifier to scope the sync
     * @param localHashes SHA256 hex hashes of locally available key packages
     * @return Sync results
     * @throws MLSAPIError on failure
     */
    suspend fun syncKeyPackages(
        localHashes: List<String>,
        deviceId: String
    ): SyncKeyPackagesResult {
        Log.i(TAG, "🌐 [syncKeyPackages] START - deviceId: $deviceId, localHashes: ${localHashes.size}")

        // syncKeyPackages is now consolidated into publishKeyPackages with action="sync"
        val input = BlueCatbirdMlsChatPublishKeyPackagesInput(
            action = "sync",
            localHashes = localHashes,
            deviceId = deviceId
        )

        Log.d(TAG, "📍 [syncKeyPackages] Calling API via publishKeyPackages(action=sync)...")
        val (responseCode, output) = client.blue.catbird.mlschat.publishKeyPackages(input)

        if (responseCode != 200 || output == null) {
            Log.e(TAG, "❌ [syncKeyPackages] HTTP $responseCode")
            throw MLSAPIError.HttpError(statusCode = responseCode, message = "Failed to sync key packages")
        }

        val syncResult = output.syncResult
        Log.i(TAG, "✅ [syncKeyPackages] SUCCESS")
        Log.i(TAG, "   - Orphaned: ${syncResult?.orphanedCount ?: 0}")
        Log.i(TAG, "   - Deleted: ${syncResult?.deletedCount ?: 0}")
        Log.i(TAG, "   - Remaining: ${syncResult?.remainingAvailable ?: syncResult?.serverHashes?.size ?: 0}")

        return SyncKeyPackagesResult(
            orphanedCount = syncResult?.orphanedCount ?: 0,
            deletedCount = syncResult?.deletedCount ?: 0,
            remainingAvailable = syncResult?.remainingAvailable ?: syncResult?.serverHashes?.size ?: 0
        )
    }

    /**
     * Query current key package inventory from server (simplified wrapper for upload logic)
     *
     * @return Pair of (available packages on server, replenishment threshold)
     * @throws MLSAPIError if query fails
     */
    suspend fun queryKeyPackageInventory(): Pair<Int, Int> {
        Log.i(TAG, "🔍 [queryInventory] Querying server key package inventory")

        val stats = getKeyPackageStats()
        val available = stats.available
        val threshold = stats.threshold

        Log.i(TAG, "📊 [queryInventory] Server inventory - available: $available, threshold: $threshold")
        return Pair(available, threshold)
    }



    /**
     * Get admin statistics for a conversation (admin-only)
     *
     * @param convoId Conversation identifier
     * @return Admin statistics including member counts, message activity, and moderation metrics
     * @throws MLSAPIError on failure
     */
    suspend fun getAdminStats(convoId: String): BlueCatbirdMlsGetAdminStatsOutput {
        Log.i(TAG, "🌐 [getAdminStats] START - convoId: $convoId")
        throw MLSAPIError.InvalidResponse(
            message = "getAdminStats has no blue.catbird.mlsChat equivalent endpoint."
        )
    }

    // MARK: - Blob Operations

    /**
     * Upload an encrypted blob for image DM attachments.
     *
     * The blob bytes are opaque encrypted data — the server never sees plaintext.
     * The uploader must be an active member of the target conversation.
     *
     * @param data Encrypted blob data (application/octet-stream)
     * @param convoId Conversation ID the blob is for
     * @return BlobUploadResult with blobId and size
     * @throws MLSAPIError on failure
     */
    suspend fun uploadBlob(data: ByteArray, convoId: String): BlobUploadResult {
        Log.i(TAG, "🌐 [uploadBlob] START - ${data.size} bytes for convoId: $convoId")

        val response = client.networkService.performRequest<BlueCatbirdMlsChatUploadBlobOutput>(
            method = "POST",
            endpoint = "blue.catbird.mlsChat.uploadBlob",
            queryParams = mapOf("convoId" to convoId),
            headers = mapOf(
                "Content-Type" to "application/octet-stream",
                "Accept" to "application/json"
            ),
            body = data
        )

        if (response.responseCode !in 200..299) {
            val errorMsg = when (response.responseCode) {
                413 -> "Storage quota exceeded or blob too large"
                403 -> "Not a member of the conversation"
                else -> "Failed to upload blob"
            }
            Log.e(TAG, "❌ [uploadBlob] HTTP ${response.responseCode}")
            throw MLSAPIError.HttpError(statusCode = response.responseCode, message = errorMsg)
        }
        val responseData = response.data
            ?: throw MLSAPIError.HttpError(
                statusCode = response.responseCode,
                message = "Failed to upload blob"
            )

        Log.i(TAG, "✅ [uploadBlob] SUCCESS - blobId: ${responseData.blobId}")
        return BlobUploadResult(
            blobId = responseData.blobId,
            size = responseData.size
        )
    }

    /**
     * Download an encrypted blob by ID.
     *
     * @param blobId The blob identifier
     * @return Encrypted blob data
     * @throws MLSAPIError on failure
     */
    suspend fun getBlob(blobId: String): ByteArray {
        Log.d(TAG, "🌐 [getBlob] START - blobId: $blobId")

        val response = client.networkService.performRequest<ByteArray>(
            method = "GET",
            endpoint = "blue.catbird.mlsChat.getBlob",
            queryParams = mapOf("blobId" to blobId),
            headers = mapOf("Accept" to "application/octet-stream")
        )

        if (response.responseCode !in 200..299) {
            Log.e(TAG, "❌ [getBlob] HTTP ${response.responseCode}")
            throw MLSAPIError.HttpError(statusCode = response.responseCode, message = "Failed to download blob")
        }
        val responseData = response.data
            ?: throw MLSAPIError.HttpError(
                statusCode = response.responseCode,
                message = "Failed to download blob"
            )

        Log.d(TAG, "✅ [getBlob] SUCCESS - ${responseData.size} bytes")
        return responseData
    }

    // NOTE: Text-only PostgreSQL architecture (no CloudKit/R2 dependencies)
    // Message embeds are now fully encrypted within the ciphertext payload
    // Supported embed types (encrypted in MLSMessagePayload):
    //   - recordEmbed: Bluesky post quote embeds (AT-URI references)
    //   - linkEmbed: External link previews
    //   - gifEmbed: Tenor GIF embeds (MP4 format)
    //   - imageEmbed: E2E encrypted image attachments (via uploadBlob/getBlob)
    // See blue.catbird.mls.message.defs#payloadView for encrypted structure

    // MARK: - Bluesky Post Embeds

    /**
     * Fetch a Bluesky post by AT-URI and convert to PostEmbed.
     */
    suspend fun getPost(uri: String): Result<PostEmbed> {
        return try {
            val params = AppBskyFeedGetPostsParameters(
                uris = listOf(blue.catbird.petrel.core.types.ATProtocolURI(uri))
            )
            val response = client.app.bsky.feed.getPosts(params)
            val postView = response.data?.posts?.firstOrNull()
                ?: return Result.failure(Exception("Post not found"))

            Result.success(postViewToEmbed(postView))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to fetch post: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Resolve a bsky.app URL to an AT-URI, then fetch the post.
     * Handles URLs like: https://bsky.app/profile/handle/post/rkey
     */
    suspend fun resolvePostUrl(url: String): Result<PostEmbed> {
        return try {
            val regex = Regex("""bsky\.app/profile/([^/]+)/post/([^/?#]+)""")
            val match = regex.find(url)
                ?: return Result.failure(Exception("Invalid bsky.app URL"))

            val handleOrDid = match.groupValues[1]
            val rkey = match.groupValues[2]

            // Resolve handle to DID if needed
            val did = if (handleOrDid.startsWith("did:")) {
                handleOrDid
            } else {
                val resolveParams = ComAtprotoIdentityResolveHandleParameters(handle = blue.catbird.petrel.core.types.Handle(handleOrDid))
                val resolveResponse = client.com.atproto.identity.resolveHandle(resolveParams)
                resolveResponse.data?.did?.toString()
                    ?: return Result.failure(Exception("Could not resolve handle: $handleOrDid"))
            }

            val atUri = "at://$did/app.bsky.feed.post/$rkey"
            getPost(atUri)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to resolve post URL: ${e.message}", e)
            Result.failure(e)
        }
    }

    private fun postViewToEmbed(postView: AppBskyFeedDefsPostView): PostEmbed {
        val author = postView.author
        val record = postView.record

        // Extract text from record (it's a JsonElement)
        val text = try {
            val recordJson = kotlinx.serialization.json.Json.encodeToString(
                kotlinx.serialization.json.JsonElement.serializer(), record
            )
            val obj = org.json.JSONObject(recordJson)
            obj.optString("text", "")
        } catch (_: Exception) { "" }

        // Extract images from embeds
        val images = mutableListOf<PostEmbedImage>()
        try {
            val embed = postView.embed
            if (embed != null) {
                val embedJson = kotlinx.serialization.json.Json.encodeToString(
                    AppBskyFeedDefsPostViewEmbedUnion.serializer(),
                    embed
                )
                val embedObject = org.json.JSONObject(embedJson)
                val imagesArray = findEmbedImagesArray(embedObject)

                if (imagesArray != null) {
                    for (index in 0 until imagesArray.length()) {
                        val imageObject = imagesArray.optJSONObject(index) ?: continue
                        val thumb = imageObject.optString("thumb")
                        if (thumb.isBlank()) continue

                        images.add(
                            PostEmbedImage(
                                thumb = thumb,
                                alt = imageObject.optString("alt", "")
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {}

        return PostEmbed(
            uri = postView.uri.toString(),
            cid = postView.cid.toString(),
            authorDid = author.did.toString(),
            authorHandle = author.handle.value,
            authorDisplayName = author.displayName,
            authorAvatarUrl = author.avatar?.toString(),
            text = text,
            createdAt = postView.indexedAt.toString(),
            likeCount = postView.likeCount ?: 0,
            replyCount = postView.replyCount ?: 0,
            repostCount = postView.repostCount ?: 0,
            images = images
        )
    }

    private fun findEmbedImagesArray(embedObject: org.json.JSONObject): org.json.JSONArray? {
        return optJSONArrayByPath(embedObject, "images")
            ?: optJSONArrayByPath(embedObject, "value", "images")
            ?: optJSONArrayByPath(embedObject, "value", "value", "images")
            ?: optJSONArrayByPath(embedObject, "media", "images")
            ?: optJSONArrayByPath(embedObject, "media", "value", "images")
            ?: optJSONArrayByPath(embedObject, "value", "media", "images")
            ?: optJSONArrayByPath(embedObject, "value", "media", "value", "images")
    }

    private fun optJSONArrayByPath(
        root: org.json.JSONObject,
        vararg path: String
    ): org.json.JSONArray? {
        var current = root
        for (index in 0 until path.lastIndex) {
            current = current.optJSONObject(path[index]) ?: return null
        }
        return current.optJSONArray(path.last())
    }
}
