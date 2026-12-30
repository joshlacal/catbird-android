package blue.catbird.data.repository

import blue.catbird.domain.model.LabelerDetails
import blue.catbird.domain.model.toDisplayCount
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.generated.AppBskyLabelerGetServicesOutputViewsUnion
import blue.catbird.petrel.generated.AppBskyLabelerGetServicesParameters
import blue.catbird.petrel.generated.getServices
import blue.catbird.services.moderation.InterpretedLabelDefinition
import blue.catbird.services.moderation.LabelBlurs
import blue.catbird.services.moderation.LabelSeverity
import blue.catbird.services.moderation.LabelerDefinitionsRepository
import blue.catbird.services.moderation.interpretPolicies
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

interface LabelerRepository {
    suspend fun getLabelerDetails(did: String): Result<LabelerDetails>

    suspend fun likeLabeler(
        uri: String,
        cid: String,
    ): Result<String>

    suspend fun unlikeLabeler(likeUri: String): Result<Unit>
}

@Singleton
class LabelerRepositoryImpl
    @Inject
    constructor(
        private val atProtoClient: ATProtoClient,
        private val labelerDefinitionsRepository: LabelerDefinitionsRepository,
    ) : LabelerRepository {
        override suspend fun getLabelerDetails(did: String): Result<LabelerDetails> =
            runCatching {
                val response =
                    atProtoClient.app.bsky.labeler.getServices(
                        AppBskyLabelerGetServicesParameters(
                            dids = listOf(DID.parse(did)),
                            detailed = true,
                        ),
                    )
                if (response.responseCode !in 200..299) {
                    throw IllegalStateException("getServices failed with HTTP ${response.responseCode}")
                }
                val data = response.data ?: throw IllegalStateException("getServices returned null body")
                val view =
                    data.views.firstOrNull()
                        ?: throw IllegalStateException("No service returned for DID: $did")

                val detailedView =
                    when (view) {
                        is AppBskyLabelerGetServicesOutputViewsUnion.LabelerViewDetailed -> view.value
                        else -> throw IllegalStateException("Expected detailed labeler view but received: ${view::class.simpleName}")
                    }

                val rawValues = detailedView.policies.labelValues.map { it.value }
                val dedupedValues = rawValues.distinct().filterNot { it.startsWith("!") }

                val localDefs = interpretPolicies(did, detailedView.policies.labelValueDefinitions ?: emptyList())
                val cachedDefs = labelerDefinitionsRepository.labelDefs.value[did] ?: emptyMap()

                val labelDefs =
                    dedupedValues.map { valName ->
                        localDefs[valName] ?: cachedDefs[valName] ?: InterpretedLabelDefinition(
                            identifier = valName,
                            blurs = LabelBlurs.CONTENT,
                            severity = LabelSeverity.INFORM,
                            defaultSetting = blue.catbird.data.prefs.model.LabelPreference.WARN,
                            adultOnly = false,
                            configurable = true,
                            localizedName = valName,
                            localizedDescription = null,
                            definedBy = did,
                        )
                    }

                LabelerDetails(
                    did = did,
                    uri = detailedView.uri.value,
                    cid = detailedView.cid.value,
                    likeCount = detailedView.likeCount?.toDisplayCount() ?: 0,
                    likedByViewer = detailedView.viewer?.like?.value,
                    labelValues = labelDefs,
                )
            }

        override suspend fun likeLabeler(
            uri: String,
            cid: String,
        ): Result<String> =
            runCatching {
                val repo = atProtoClient.requireCurrentUserDid()
                atProtoClient.createSubjectRecord(
                    repo = repo,
                    collection = NSID("app.bsky.feed", "like"),
                    subjectUri = uri,
                    subjectCid = cid,
                    requireHttpSuccess = true,
                )
            }.onFailure { Timber.e(it, "likeLabeler failed") }

        override suspend fun unlikeLabeler(likeUri: String): Result<Unit> =
            runCatching {
                atProtoClient.deleteRecordByUri(
                    recordUri = likeUri,
                    collection = "app.bsky.feed.like",
                    requireHttpSuccess = true,
                )
            }.onFailure { Timber.e(it, "unlikeLabeler failed") }
    }
