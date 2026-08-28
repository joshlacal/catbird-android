package blue.catbird.data.repository

import blue.catbird.domain.model.LabelerDetails
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.generated.AppBskyLabelerDefsLabelerViewDetailed
import blue.catbird.petrel.generated.AppBskyLabelerGetServicesOutputViewsUnion
import blue.catbird.petrel.generated.AppBskyLabelerGetServicesParameters
import blue.catbird.petrel.generated.ComAtprotoLabelDefsLabelValueDefinition
import blue.catbird.petrel.generated.getServices
import blue.catbird.services.moderation.InterpretedLabelDefinition
import blue.catbird.services.moderation.LabelBlurs
import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.services.moderation.LabelSeverity
import blue.catbird.services.moderation.LabelerDefinitionsRepository
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

interface LabelerRepository {
    suspend fun getLabelerDetails(did: String): Result<LabelerDetails>
}

@Singleton
class LabelerRepositoryImpl @Inject constructor(
    private val atProtoClient: ATProtoClient,
    private val labelerDefinitionsRepository: LabelerDefinitionsRepository,
) : LabelerRepository {

    override suspend fun getLabelerDetails(did: String): Result<LabelerDetails> = runCatching {
        val response = atProtoClient.app.bsky.labeler.getServices(
            AppBskyLabelerGetServicesParameters(
                dids = listOf(DID.parse(did)),
                detailed = true,
            )
        )
        if (response.responseCode !in 200..299) {
            throw IllegalStateException("getServices failed with HTTP ${response.responseCode}")
        }
        val data = response.data ?: throw IllegalStateException("getServices returned null body")
        val view = data.views.firstOrNull()
            ?: throw IllegalStateException("No service returned for DID: $did")

        val detailedView = when (view) {
            is AppBskyLabelerGetServicesOutputViewsUnion.LabelerViewDetailed -> view.value
            else -> throw IllegalStateException("Expected detailed labeler view but received: ${view::class.simpleName}")
        }

        val rawValues = detailedView.policies.labelValues.map {
            when (it) {
                blue.catbird.petrel.generated.ComAtprotoLabelDefsLabelValue._HIDE -> "!hide"
                blue.catbird.petrel.generated.ComAtprotoLabelDefsLabelValue._WARN -> "!warn"
                blue.catbird.petrel.generated.ComAtprotoLabelDefsLabelValue._NO_UNAUTHENTICATED -> "!no-unauthenticated"
                blue.catbird.petrel.generated.ComAtprotoLabelDefsLabelValue.PORN -> "porn"
                blue.catbird.petrel.generated.ComAtprotoLabelDefsLabelValue.SEXUAL -> "sexual"
                blue.catbird.petrel.generated.ComAtprotoLabelDefsLabelValue.NUDITY -> "nudity"
                blue.catbird.petrel.generated.ComAtprotoLabelDefsLabelValue.GRAPHIC_MEDIA -> "graphic-media"
                blue.catbird.petrel.generated.ComAtprotoLabelDefsLabelValue.BOT -> "bot"
            }
        }
        val dedupedValues = rawValues.distinct().filterNot { it.startsWith("!") }

        val localDefs = interpretPolicies(did, detailedView.policies.labelValueDefinitions ?: emptyList())
        val cachedDefs = labelerDefinitionsRepository.labelDefs.value[did] ?: emptyMap()

        val labelDefs = dedupedValues.map { valName ->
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
            likeCount = detailedView.likeCount ?: 0,
            likedByViewer = detailedView.viewer?.like?.value,
            labelValues = labelDefs,
        )
    }

    private fun interpretPolicies(
        labelerDid: String,
        defs: List<ComAtprotoLabelDefsLabelValueDefinition>,
    ): Map<String, InterpretedLabelDefinition> {
        val currentLocale = Locale.getDefault().language
        val result = mutableMapOf<String, InterpretedLabelDefinition>()

        for (d in defs) {
            val blurs = when (d.blurs.lowercase()) {
                "content" -> LabelBlurs.CONTENT
                "media" -> LabelBlurs.MEDIA
                else -> LabelBlurs.NONE
            }
            val severity = when (d.severity.lowercase()) {
                "alert" -> LabelSeverity.ALERT
                "inform" -> LabelSeverity.INFORM
                else -> LabelSeverity.NONE
            }
            val defaultPref = when (d.defaultSetting?.lowercase()) {
                "ignore" -> blue.catbird.data.prefs.model.LabelPreference.IGNORE
                "warn" -> blue.catbird.data.prefs.model.LabelPreference.WARN
                "hide" -> blue.catbird.data.prefs.model.LabelPreference.HIDE
                else -> blue.catbird.data.prefs.model.LabelPreference.WARN
            }

            val matchingLocale = d.locales.find { it.lang.value.equals(currentLocale, ignoreCase = true) }
                ?: d.locales.find { it.lang.value.equals("en", ignoreCase = true) }
                ?: d.locales.firstOrNull()

            result[d.identifier] = InterpretedLabelDefinition(
                identifier = d.identifier,
                blurs = blurs,
                severity = severity,
                defaultSetting = defaultPref,
                adultOnly = d.adultOnly ?: false,
                configurable = true,
                localizedName = matchingLocale?.name,
                localizedDescription = matchingLocale?.description,
                definedBy = labelerDid,
            )
        }
        return result
    }
}
