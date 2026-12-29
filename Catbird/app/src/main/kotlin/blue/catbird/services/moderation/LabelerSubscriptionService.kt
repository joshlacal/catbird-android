package blue.catbird.services.moderation

import android.content.Context
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.di.ApplicationScope
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.ATIdentifier
import blue.catbird.petrel.generated.AppBskyActorGetProfilesParameters
import blue.catbird.petrel.generated.getProfiles
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

class MaxLabelersException : Exception("MAX_LABELERS")

@Singleton
class LabelerSubscriptionService
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val definitionsRepository: LabelerDefinitionsRepository,
        private val preferencesRepository: PreferencesRepository,
        private val atProtoClient: ATProtoClient,
        @ApplicationScope private val scope: CoroutineScope,
    ) {
        val myLabelers: StateFlow<List<LabelerView>> =
            combine(
                definitionsRepository.labelers,
                definitionsRepository.labelDefs,
            ) { labelersList, defsMap ->
                val regionalDids = RegionalModerationAuthorities.current(context).toSet()
                val mapped =
                    labelersList.map { view ->
                        val didStr = view.creator.did.toString()
                        val defs = defsMap[didStr] ?: emptyMap()
                        LabelerViewMapper.map(view, defs, regionalDids)
                    }
                // Order: Bluesky first, then regionally mandated, then others
                mapped.sortedWith(
                    compareByDescending<LabelerView> { it.isAppLabeler }
                        .thenByDescending { it.isRegionallyMandated },
                )
            }.stateIn(scope, SharingStarted.Eagerly, emptyList())

        suspend fun refreshLabelers(): Result<Unit> = definitionsRepository.refresh()

        suspend fun getLabeler(did: String): Result<LabelerView> =
            runCatching {
                // Check if already in myLabelers
                myLabelers.value.firstOrNull { it.did == did }?.let { return@runCatching it }

                // Fetch detailed view
                val view = definitionsRepository.fetchLabeler(did).getOrThrow()
                val defs = definitionsRepository.labelDefs.value[did] ?: emptyMap()
                val regionalDids = RegionalModerationAuthorities.current(context).toSet()
                LabelerViewMapper.map(view, defs, regionalDids)
            }

        suspend fun subscribe(did: String): Result<Unit> =
            runCatching {
                val currentPrefs = preferencesRepository.preferences.value.moderationPrefs
                val currentLabelerDids = currentPrefs.labelers

                if (did in currentLabelerDids) {
                    return@runCatching
                }

                // Pruning: fetch profiles for current labeler DIDs to drop missing or non-labeler profiles
                if (currentLabelerDids.isNotEmpty()) {
                    val profilesResp =
                        atProtoClient.app.bsky.actor.getProfiles(
                            AppBskyActorGetProfilesParameters(actors = currentLabelerDids.map { ATIdentifier.parse(it) }),
                        )
                    val validProfiles = profilesResp.data?.profiles.orEmpty()
                    val validDids = validProfiles.filter { it.associated?.labeler == true }.map { it.did.toString() }.toSet()
                    val toRemove = currentLabelerDids.filterNot { it in validDids }
                    for (removeDid in toRemove) {
                        preferencesRepository.removeLabeler(removeDid)
                    }
                }

                val updatedPrefs = preferencesRepository.preferences.value.moderationPrefs
                if (updatedPrefs.labelers.size >= 20) {
                    throw MaxLabelersException()
                }

                try {
                    preferencesRepository.addLabeler(did).getOrThrow()
                } catch (e: IllegalStateException) {
                    if (e.message?.contains("20 labelers", ignoreCase = true) == true) {
                        throw MaxLabelersException()
                    } else {
                        throw e
                    }
                }
                definitionsRepository.refresh()
            }

        suspend fun unsubscribe(did: String): Result<Unit> =
            runCatching {
                if (did == BSKY_MODERATION_DID || RegionalModerationAuthorities.isNonConfigurable(did)) {
                    throw IllegalArgumentException("Cannot unsubscribe from default or regionally mandated labeler $did")
                }
                preferencesRepository.removeLabeler(did).getOrThrow()
                definitionsRepository.refresh()
            }

        suspend fun removeUnavailable(dids: List<String>): Result<Unit> =
            runCatching {
                for (did in dids) {
                    if (did != BSKY_MODERATION_DID && !RegionalModerationAuthorities.isNonConfigurable(did)) {
                        preferencesRepository.removeLabeler(did)
                    }
                }
                definitionsRepository.refresh()
            }
    }
