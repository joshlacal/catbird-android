package blue.catbird.services.moderation

import android.content.Context
import blue.catbird.data.local.dao.LabelerDefsCacheDao
import blue.catbird.data.local.entities.LabelerDefsCacheEntity
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.di.ApplicationScope
import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.generated.AppBskyLabelerDefsLabelerViewDetailed
import blue.catbird.petrel.generated.AppBskyLabelerGetServicesOutputViewsUnion
import blue.catbird.petrel.generated.AppBskyLabelerGetServicesParameters
import blue.catbird.petrel.generated.ComAtprotoLabelDefsLabelValueDefinition
import blue.catbird.petrel.generated.getServices
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

const val BSKY_MODERATION_DID = "did:plc:ar7c4by46qjdydhdevvrndac"

@Singleton
class LabelerDefinitionsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val atProtoClient: ATProtoClient,
    private val preferencesRepository: PreferencesRepository,
    private val dao: LabelerDefsCacheDao,
    @ApplicationScope private val scope: CoroutineScope
) {
    private val _labelDefs = MutableStateFlow<Map<String, Map<String, InterpretedLabelDefinition>>>(emptyMap())
    val labelDefs: StateFlow<Map<String, Map<String, InterpretedLabelDefinition>>> = _labelDefs.asStateFlow()

    private val _labelers = MutableStateFlow<List<AppBskyLabelerDefsLabelerViewDetailed>>(emptyList())
    val labelers: StateFlow<List<AppBskyLabelerDefsLabelerViewDetailed>> = _labelers.asStateFlow()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    init {
        scope.launch {
            loadCachedDefs()
            preferencesRepository.preferences
                .map { it.moderationPrefs.labelers }
                .distinctUntilChanged()
                .collect {
                    refresh()
                }
        }
    }

    private suspend fun loadCachedDefs() {
        try {
            val cachedEntities = dao.getAll()
            val defsMap = mutableMapOf<String, Map<String, InterpretedLabelDefinition>>()
            val labelerList = mutableListOf<AppBskyLabelerDefsLabelerViewDetailed>()

            for (entity in cachedEntities) {
                try {
                    val view = json.decodeFromString<AppBskyLabelerDefsLabelerViewDetailed>(entity.rawJson)
                    labelerList.add(view)
                    val definitions = interpretPolicies(entity.labelerDid, view.policies.labelValueDefinitions ?: emptyList())
                    defsMap[entity.labelerDid] = definitions
                } catch (e: Exception) {
                    Timber.w(e, "Failed to parse cached labeler def for ${entity.labelerDid}")
                }
            }

            _labelers.value = labelerList
            _labelDefs.value = defsMap
        } catch (e: Exception) {
            Timber.w(e, "Failed to load cached labeler definitions")
        }
    }

    suspend fun refresh(): Result<Unit> {
        val subscribedDids = preferencesRepository.preferences.value.moderationPrefs.labelers
        val regionalDids = RegionalModerationAuthorities.current(context)
        val allDids = (listOf(BSKY_MODERATION_DID) + subscribedDids + regionalDids).distinct()

        return runCatching {
            val didObjects = allDids.map { DID.parse(it) }
            val resp = atProtoClient.app.bsky.labeler.getServices(
                AppBskyLabelerGetServicesParameters(
                    dids = didObjects,
                    detailed = true
                )
            )

            val data = resp.data
            if (resp.responseCode in 200..299 && data != null) {
                val views = data.views.mapNotNull {
                    when (it) {
                        is AppBskyLabelerGetServicesOutputViewsUnion.LabelerViewDetailed -> it.value
                        else -> null
                    }
                }

                val defsMap = _labelDefs.value.toMutableMap()
                for (view in views) {
                    val didStr = view.creator.did.toString()
                    val definitions = interpretPolicies(didStr, view.policies.labelValueDefinitions ?: emptyList())
                    defsMap[didStr] = definitions

                    try {
                        val rawJson = json.encodeToString(view)
                        dao.put(LabelerDefsCacheEntity(labelerDid = didStr, rawJson = rawJson, fetchedAtMs = System.currentTimeMillis()))
                    } catch (e: Exception) {
                        Timber.w(e, "Failed to cache labeler entity for $didStr")
                    }
                }

                _labelers.value = views
                _labelDefs.value = defsMap
            } else {
                Timber.w("getServices failed: ${resp.responseCode} ${resp.errorBody}")
            }
        }.onFailure { e ->
            Timber.e(e, "Failed to fetch labeler services")
        }
    }

    suspend fun fetchLabeler(did: String): Result<AppBskyLabelerDefsLabelerViewDetailed> = runCatching {
        _labelers.value.firstOrNull { it.creator.did.toString() == did }?.let { return@runCatching it }

        val resp = atProtoClient.app.bsky.labeler.getServices(
            AppBskyLabelerGetServicesParameters(
                dids = listOf(DID.parse(did)),
                detailed = true
            )
        )
        val data = resp.data ?: error("Failed to fetch labeler $did: HTTP ${resp.responseCode}")
        val view = data.views.mapNotNull {
            when (it) {
                is AppBskyLabelerGetServicesOutputViewsUnion.LabelerViewDetailed -> it.value
                else -> null
            }
        }.firstOrNull() ?: error("Labeler $did not found in getServices response")

        val subscribedDids = preferencesRepository.preferences.value.moderationPrefs.labelers
        val regionalDids = RegionalModerationAuthorities.current(context)
        val effectiveDids = (setOf(BSKY_MODERATION_DID) + subscribedDids + regionalDids)
        if (did in effectiveDids) {
            val definitions = interpretPolicies(did, view.policies.labelValueDefinitions ?: emptyList())
            _labelDefs.value = _labelDefs.value + (did to definitions)
            _labelers.value = (_labelers.value.filterNot { it.creator.did.toString() == did } + view)
        }
        view
    }

    private fun interpretPolicies(
        labelerDid: String,
        defs: List<ComAtprotoLabelDefsLabelValueDefinition>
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
                "ignore" -> LabelPreference.IGNORE
                "warn" -> LabelPreference.WARN
                "hide" -> LabelPreference.HIDE
                else -> LabelPreference.WARN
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
                definedBy = labelerDid
            )
        }
        return result
    }

    fun acceptLabelersHeaderValue(): String {
        val subscribedDids = preferencesRepository.preferences.value.moderationPrefs.labelers
            .filterNot { it == BSKY_MODERATION_DID }

        val parts = mutableListOf("$BSKY_MODERATION_DID;redact")
        parts.addAll(subscribedDids)
        return parts.joinToString(", ")
    }
}
