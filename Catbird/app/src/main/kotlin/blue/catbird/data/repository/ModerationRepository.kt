package blue.catbird.data.repository

import blue.catbird.BuildConfig
import blue.catbird.data.auth.AccountManager
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.domain.model.ModerationProfile
import blue.catbird.domain.model.ProfilePage
import blue.catbird.domain.model.ReportModToolMeta
import blue.catbird.domain.model.ReportSubject
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.generated.AppBskyActorDefsProfileView
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyGraphGetBlocksParameters
import blue.catbird.petrel.generated.AppBskyGraphGetMutesParameters
import blue.catbird.petrel.generated.AppBskyGraphMuteActorInput
import blue.catbird.petrel.generated.AppBskyGraphMuteActorListInput
import blue.catbird.petrel.generated.AppBskyGraphMuteThreadInput
import blue.catbird.petrel.generated.AppBskyGraphUnmuteActorInput
import blue.catbird.petrel.generated.AppBskyGraphUnmuteActorListInput
import blue.catbird.petrel.generated.AppBskyGraphUnmuteThreadInput
import blue.catbird.petrel.generated.ComAtprotoAdminDefsRepoRef
import blue.catbird.petrel.generated.ComAtprotoModerationCreateReportInput
import blue.catbird.petrel.generated.ComAtprotoModerationCreateReportInputSubjectUnion
import blue.catbird.petrel.generated.ComAtprotoModerationCreateReportModTool
import blue.catbird.petrel.generated.ComAtprotoModerationCreateReportOutput
import blue.catbird.petrel.generated.ComAtprotoModerationDefsReasonType
import blue.catbird.petrel.generated.ComAtprotoRepoCreateRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoStrongRef
import blue.catbird.petrel.generated.createRecord
import blue.catbird.petrel.generated.createReport
import blue.catbird.petrel.generated.deleteRecord
import blue.catbird.petrel.generated.getBlocks
import blue.catbird.petrel.generated.getMutes
import blue.catbird.petrel.generated.muteActor
import blue.catbird.petrel.generated.muteActorList
import blue.catbird.petrel.generated.muteThread
import blue.catbird.petrel.generated.unmuteActor
import blue.catbird.petrel.generated.unmuteActorList
import blue.catbird.petrel.generated.unmuteThread
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

interface ModerationRepository {
    companion object {
        const val CATBIRD_FIRST_PARTY_LABELER_DID = "did:web:api.catbird.blue#atproto_labeler"
        const val CATBIRD_CHAT_REPORT_REASON = "Catbird encrypted chat report"

        fun catbirdCircleReportReason(space: String): String = "Catbird Circle report. Circle: $space"
    }

    suspend fun createReport(
        reasonType: ComAtprotoModerationDefsReasonType,
        subject: ReportSubject,
        reason: String?,
        labelerDid: String? = null,
        modToolMeta: ReportModToolMeta? = null,
    ): Result<Unit>

    suspend fun createReport(
        reasonType: String,
        subject: ReportSubject,
        reason: String?,
        labelerDid: String? = null,
    ): Result<Unit>

    suspend fun getMutedAccounts(cursor: String? = null): Result<ProfilePage>

    suspend fun getBlockedAccounts(cursor: String? = null): Result<ProfilePage>

    suspend fun muteActor(did: String): Result<Unit>

    suspend fun unmuteActor(did: String): Result<Unit>

    suspend fun blockActor(did: String): Result<String> // returns block record URI

    suspend fun unblockActor(blockUri: String): Result<Unit>

    suspend fun muteThread(rootUri: String): Result<Unit>

    suspend fun unmuteThread(rootUri: String): Result<Unit>

    suspend fun muteActorList(listUri: String): Result<Unit>

    suspend fun unmuteActorList(listUri: String): Result<Unit>

    suspend fun blockList(listUri: String): Result<String> // listblock record URI

    suspend fun unblockList(listblockUri: String): Result<Unit>
}

@Singleton
class ModerationRepositoryImpl
    @Inject
    constructor(
        private val atProtoClient: ATProtoClient,
        private val authRepository: AuthRepository,
        private val accountManager: AccountManager,
    ) : ModerationRepository {
        companion object {
            private const val TAG = "ModerationRepository"
            private const val BLOCK_COLLECTION = "app.bsky.graph.block"
            private const val LISTBLOCK_COLLECTION = "app.bsky.graph.listblock"
        }

        private val json =
            Json {
                ignoreUnknownKeys = true
                isLenient = true
                encodeDefaults = true
            }

        private fun getCurrentDid(): String {
            return (authRepository.authState.value as? AuthState.Authenticated)?.did
                ?: accountManager.currentDid.value
                ?: error("No active session")
        }

        override suspend fun createReport(
            reasonType: ComAtprotoModerationDefsReasonType,
            subject: ReportSubject,
            reason: String?,
            labelerDid: String?,
            modToolMeta: ReportModToolMeta?,
        ): Result<Unit> =
            runCatching {
                val subjectUnion =
                    when (subject) {
                        is ReportSubject.Post -> {
                            ComAtprotoModerationCreateReportInputSubjectUnion.StrongRef(
                                ComAtprotoRepoStrongRef(
                                    uri = ATProtocolURI(subject.uri),
                                    cid = CID(subject.cid),
                                ),
                            )
                        }
                        is ReportSubject.Account -> {
                            ComAtprotoModerationCreateReportInputSubjectUnion.RepoRef(
                                ComAtprotoAdminDefsRepoRef(
                                    did = DID.parse(subject.did),
                                ),
                            )
                        }
                        is ReportSubject.Record -> {
                            ComAtprotoModerationCreateReportInputSubjectUnion.StrongRef(
                                ComAtprotoRepoStrongRef(
                                    uri = ATProtocolURI(subject.uri),
                                    cid = CID(subject.cid),
                                ),
                            )
                        }
                        is ReportSubject.ConvoMessage -> {
                            ComAtprotoModerationCreateReportInputSubjectUnion.Unexpected(
                                buildJsonObject {
                                    if (subject.messageId.isBlank()) {
                                        put("\$type", "chat.bsky.convo.defs#convoRef")
                                        put("did", subject.senderDid)
                                        put("convoId", subject.convoId)
                                    } else {
                                        put("\$type", "chat.bsky.convo.defs#messageRef")
                                        put("did", subject.senderDid)
                                        put("convoId", subject.convoId)
                                        put("messageId", subject.messageId)
                                    }
                                },
                            )
                        }
                        is ReportSubject.ChatMessage -> {
                            ComAtprotoModerationCreateReportInputSubjectUnion.Unexpected(
                                buildJsonObject {
                                    put("\$type", "chat.bsky.convo.defs#messageRef")
                                    put("did", subject.did)
                                    put("convoId", subject.convoId)
                                    put("messageId", subject.messageId)
                                },
                            )
                        }
                    }

                val modTool =
                    if (modToolMeta != null) {
                        ComAtprotoModerationCreateReportModTool(
                            name = "bsky-app/android/${BuildConfig.APPLICATION_ID}",
                            meta =
                                buildJsonObject {
                                    put("videoTimestampSeconds", modToolMeta.videoTimestampSeconds)
                                },
                        )
                    } else {
                        null
                    }

                val input =
                    ComAtprotoModerationCreateReportInput(
                        reasonType = reasonType,
                        reason = reason,
                        subject = subjectUnion,
                        modTool = modTool,
                    )

                if (labelerDid != null) {
                    // PETREL-TODO: Generated extension cannot add per-call atproto-proxy header; using manual performRequest
                    val body = json.encodeToString(input)
                    val proxyHeader = if ('#' in labelerDid) labelerDid else "$labelerDid#atproto_labeler"
                    val response =
                        atProtoClient.networkService.performRequest<ComAtprotoModerationCreateReportOutput>(
                            method = "POST",
                            endpoint = "com.atproto.moderation.createReport",
                            headers =
                                mapOf(
                                    "Content-Type" to "application/json",
                                    "Accept" to "application/json",
                                    "atproto-proxy" to proxyHeader,
                                ),
                            body = body,
                        )
                    if (response.data == null && response.responseCode !in 200..299) {
                        throw IllegalStateException("createReport failed (HTTP ${response.responseCode}: ${response.errorBody})")
                    }
                } else {
                    val response =
                        atProtoClient.com.atproto.moderation
                            .createReport(input)
                    if (response.data == null && response.responseCode !in 200..299) {
                        throw IllegalStateException("createReport failed (HTTP ${response.responseCode}: ${response.errorBody})")
                    }
                }
                Timber.d("Report submitted: reasonType=$reasonType, labeler=$labelerDid")
            }.onFailure { e ->
                Timber.e(e, "Failed to create report")
            }

        override suspend fun createReport(
            reasonType: String,
            subject: ReportSubject,
            reason: String?,
            labelerDid: String?,
        ): Result<Unit> {
            val parsedReasonType =
                if ('#' in reasonType) {
                    ComAtprotoModerationDefsReasonType.fromValue(reasonType)
                } else {
                    // Older callers may pass the former Kotlin enum constant name.
                    ComAtprotoModerationDefsReasonType.knownValues.firstOrNull {
                        it.value
                            .replace('.', '_')
                            .replace('#', '_')
                            .equals(reasonType, ignoreCase = true)
                    } ?: ComAtprotoModerationDefsReasonType.COM_ATPROTO_MODERATION_DEFS_REASONOTHER
                }
            return createReport(
                reasonType = parsedReasonType,
                subject = subject,
                reason = reason,
                labelerDid = labelerDid,
                modToolMeta = null,
            )
        }

        override suspend fun getMutedAccounts(cursor: String?): Result<ProfilePage> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.graph.getMutes(
                        AppBskyGraphGetMutesParameters(limit = 50, cursor = cursor),
                    )
                val data = response.data ?: error("getMutes failed (HTTP ${response.responseCode})")
                ProfilePage(
                    profiles = data.mutes.map { it.toModerationProfile() },
                    cursor = data.cursor,
                )
            }.onFailure { e ->
                Timber.e(e, "Failed to get muted accounts")
            }

        override suspend fun getBlockedAccounts(cursor: String?): Result<ProfilePage> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.graph.getBlocks(
                        AppBskyGraphGetBlocksParameters(limit = 50, cursor = cursor),
                    )
                val data = response.data ?: error("getBlocks failed (HTTP ${response.responseCode})")
                ProfilePage(
                    profiles = data.blocks.map { it.toModerationProfile() },
                    cursor = data.cursor,
                )
            }.onFailure { e ->
                Timber.e(e, "Failed to get blocked accounts")
            }

        override suspend fun muteActor(did: String): Result<Unit> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.graph.muteActor(
                        AppBskyGraphMuteActorInput(actor = ATIdentifier.parse(did)),
                    )
                if (response.responseCode !in 200..299) {
                    error("muteActor failed (HTTP ${response.responseCode}: ${response.errorBody})")
                }
            }.onFailure { e ->
                Timber.e(e, "Failed to mute actor: $did")
            }

        override suspend fun unmuteActor(did: String): Result<Unit> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.graph.unmuteActor(
                        AppBskyGraphUnmuteActorInput(actor = ATIdentifier.parse(did)),
                    )
                if (response.responseCode !in 200..299) {
                    error("unmuteActor failed (HTTP ${response.responseCode}: ${response.errorBody})")
                }
            }.onFailure { e ->
                Timber.e(e, "Failed to unmute actor: $did")
            }

        override suspend fun blockActor(did: String): Result<String> =
            runCatching {
                val myDid = getCurrentDid()
                val record =
                    buildJsonObject {
                        put("\$type", BLOCK_COLLECTION)
                        put("subject", did)
                        put("createdAt", Instant.now().toString())
                    }
                val response =
                    atProtoClient.com.atproto.repo.createRecord(
                        ComAtprotoRepoCreateRecordInput(
                            repo = ATIdentifier.parse(myDid),
                            collection = NSID.parse(BLOCK_COLLECTION),
                            record = record,
                        ),
                    )
                val data = response.data ?: error("blockActor failed (HTTP ${response.responseCode}: ${response.errorBody})")
                data.uri.toString()
            }.onFailure { e ->
                Timber.e(e, "Failed to block actor: $did")
            }

        override suspend fun unblockActor(blockUri: String): Result<Unit> =
            runCatching {
                val myDid = getCurrentDid()
                val rkey = blockUri.substringAfterLast("/")
                val collection = NSID.parse(BLOCK_COLLECTION)
                val response =
                    atProtoClient.com.atproto.repo.deleteRecord(
                        ComAtprotoRepoDeleteRecordInput(
                            repo = ATIdentifier.parse(myDid),
                            collection = collection,
                            rkey = rkey,
                        ),
                    )
                if (response.responseCode !in 200..299) {
                    error("unblockActor failed (HTTP ${response.responseCode}: ${response.errorBody})")
                }
            }.onFailure { e ->
                Timber.e(e, "Failed to unblock actor with URI: $blockUri")
            }

        override suspend fun muteThread(rootUri: String): Result<Unit> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.graph.muteThread(
                        AppBskyGraphMuteThreadInput(root = ATProtocolURI(rootUri)),
                    )
                if (response.responseCode !in 200..299) {
                    error("muteThread failed (HTTP ${response.responseCode}: ${response.errorBody})")
                }
            }.onFailure { e ->
                Timber.e(e, "Failed to mute thread: $rootUri")
            }

        override suspend fun unmuteThread(rootUri: String): Result<Unit> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.graph.unmuteThread(
                        AppBskyGraphUnmuteThreadInput(root = ATProtocolURI(rootUri)),
                    )
                if (response.responseCode !in 200..299) {
                    error("unmuteThread failed (HTTP ${response.responseCode}: ${response.errorBody})")
                }
            }.onFailure { e ->
                Timber.e(e, "Failed to unmute thread: $rootUri")
            }

        override suspend fun muteActorList(listUri: String): Result<Unit> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.graph.muteActorList(
                        AppBskyGraphMuteActorListInput(list = ATProtocolURI(listUri)),
                    )
                if (response.responseCode !in 200..299) {
                    error("muteActorList failed (HTTP ${response.responseCode}: ${response.errorBody})")
                }
            }.onFailure { e ->
                Timber.e(e, "Failed to mute actor list: $listUri")
            }

        override suspend fun unmuteActorList(listUri: String): Result<Unit> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.graph.unmuteActorList(
                        AppBskyGraphUnmuteActorListInput(list = ATProtocolURI(listUri)),
                    )
                if (response.responseCode !in 200..299) {
                    error("unmuteActorList failed (HTTP ${response.responseCode}: ${response.errorBody})")
                }
            }.onFailure { e ->
                Timber.e(e, "Failed to unmute actor list: $listUri")
            }

        override suspend fun blockList(listUri: String): Result<String> =
            runCatching {
                val myDid = getCurrentDid()
                val record =
                    buildJsonObject {
                        put("\$type", LISTBLOCK_COLLECTION)
                        put("subject", listUri)
                        put("createdAt", Instant.now().toString())
                    }
                val response =
                    atProtoClient.com.atproto.repo.createRecord(
                        ComAtprotoRepoCreateRecordInput(
                            repo = ATIdentifier.parse(myDid),
                            collection = NSID.parse(LISTBLOCK_COLLECTION),
                            record = record,
                        ),
                    )
                val data = response.data ?: error("blockList failed (HTTP ${response.responseCode}: ${response.errorBody})")
                data.uri.toString()
            }.onFailure { e ->
                Timber.e(e, "Failed to block list: $listUri")
            }

        override suspend fun unblockList(listblockUri: String): Result<Unit> =
            runCatching {
                val myDid = getCurrentDid()
                val rkey = listblockUri.substringAfterLast("/")
                val collection = NSID.parse(LISTBLOCK_COLLECTION)
                val response =
                    atProtoClient.com.atproto.repo.deleteRecord(
                        ComAtprotoRepoDeleteRecordInput(
                            repo = ATIdentifier.parse(myDid),
                            collection = collection,
                            rkey = rkey,
                        ),
                    )
                if (response.responseCode !in 200..299) {
                    error("unblockList failed (HTTP ${response.responseCode}: ${response.errorBody})")
                }
            }.onFailure { e ->
                Timber.e(e, "Failed to unblock list with URI: $listblockUri")
            }
    }

private fun AppBskyActorDefsProfileView.toModerationProfile(): ModerationProfile {
    return ModerationProfile(
        did = did.toString(),
        handle = handle.toString(),
        displayName = displayName,
        avatarUrl = avatar?.toString(),
    )
}

private fun AppBskyActorDefsProfileViewBasic.toModerationProfile(): ModerationProfile {
    return ModerationProfile(
        did = did.toString(),
        handle = handle.toString(),
        displayName = displayName,
        avatarUrl = avatar?.toString(),
    )
}
