package blue.catbird.data.prefs.model

import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.generated.AppBskyActorDefsAdultContentPref
import blue.catbird.petrel.generated.AppBskyActorDefsContentLabelPref
import blue.catbird.petrel.generated.AppBskyActorDefsFeedViewPref
import blue.catbird.petrel.generated.AppBskyActorDefsHiddenPostsPref
import blue.catbird.petrel.generated.AppBskyActorDefsInterestsPref
import blue.catbird.petrel.generated.AppBskyActorDefsLabelerPrefItem
import blue.catbird.petrel.generated.AppBskyActorDefsLabelersPref
import blue.catbird.petrel.generated.AppBskyActorDefsMutedWord
import blue.catbird.petrel.generated.AppBskyActorDefsMutedWordTarget
import blue.catbird.petrel.generated.AppBskyActorDefsMutedWordsPref
import blue.catbird.petrel.generated.AppBskyActorDefsPersonalDetailsPref
import blue.catbird.petrel.generated.AppBskyActorDefsPostInteractionSettingsPref
import blue.catbird.petrel.generated.AppBskyActorDefsPreferencesPreferencesUnion
import blue.catbird.petrel.generated.AppBskyActorDefsSavedFeed
import blue.catbird.petrel.generated.AppBskyActorDefsSavedFeedsPrefV2
import blue.catbird.petrel.generated.AppBskyActorDefsThreadViewPref
import blue.catbird.petrel.generated.AppBskyActorDefsVerificationPrefs
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

object PreferencesMapper {

    val DEFAULT_HOME_FEED_PREFS = FeedViewPrefs(
        hideReplies = false,
        hideRepliesByUnfollowed = false,
        hideRepliesByLikeCount = null,
        hideReposts = false,
        hideQuotePosts = false
    )

    val DEFAULT_THREAD_VIEW_PREFS = ThreadViewPrefs(
        sort = "hotness",
        treeViewEnabled = false
    )

    val LOGGED_OUT_DEFAULTS = BskyPreferences(
        moderationPrefs = ModerationPrefs(
            adultContentEnabled = false,
            labels = mapOf(
                "nsfw" to LabelPreference.HIDE,
                "nudity" to LabelPreference.HIDE,
                "suggestive" to LabelPreference.HIDE,
                "gore" to LabelPreference.HIDE,
                "hate" to LabelPreference.HIDE,
                "spam" to LabelPreference.HIDE,
                "impersonation" to LabelPreference.HIDE
            ),
            labelersPrefs = emptyMap(),
            labelers = emptyList(),
            mutedWords = emptyList(),
            hiddenPosts = emptySet()
        ),
        savedFeeds = listOf(
            SavedFeed(
                id = "timeline",
                type = SavedFeedType.TIMELINE,
                value = "following",
                pinned = true
            )
        ),
        feedViewPrefs = DEFAULT_HOME_FEED_PREFS,
        threadViewPrefs = DEFAULT_THREAD_VIEW_PREFS,
        interests = emptyList(),
        birthDate = null,
        verificationHideBadges = false,
        postInteractionSettings = null,
        passthrough = emptyList()
    )

    fun fromUnion(raw: List<AppBskyActorDefsPreferencesPreferencesUnion>): BskyPreferences {
        var adultContentEnabled = false
        val globalLabels = mutableMapOf<String, LabelPreference>()
        val labelerLabels = mutableMapOf<String, MutableMap<String, LabelPreference>>()
        val labelers = mutableListOf<String>()
        val mutedWords = mutableListOf<MutedWord>()
        val hiddenPosts = mutableSetOf<String>()
        val savedFeeds = mutableListOf<SavedFeed>()
        var feedViewPrefs = DEFAULT_HOME_FEED_PREFS
        var threadViewPrefs = DEFAULT_THREAD_VIEW_PREFS
        val interests = mutableListOf<String>()
        var birthDate: Instant? = null
        var verificationHideBadges = false
        var postInteractionSettings: AppBskyActorDefsPostInteractionSettingsPref? = null
        val passthrough = mutableListOf<AppBskyActorDefsPreferencesPreferencesUnion>()

        for (item in raw) {
            when (item) {
                is AppBskyActorDefsPreferencesPreferencesUnion.AdultContentPref -> {
                    adultContentEnabled = item.value.enabled
                }
                is AppBskyActorDefsPreferencesPreferencesUnion.ContentLabelPref -> {
                    val pref = LabelPreference.fromWire(item.value.visibility)
                    val labelerDidStr = item.value.labelerDid?.toString()
                    if (labelerDidStr == null) {
                        globalLabels[item.value.label] = pref
                    } else {
                        labelerLabels.getOrPut(labelerDidStr) { mutableMapOf() }[item.value.label] = pref
                    }
                }
                is AppBskyActorDefsPreferencesPreferencesUnion.SavedFeedsPrefV2 -> {
                    for (feedItem in item.value.items) {
                        val parsedType = SavedFeedType.fromWire(feedItem.type)
                        if (parsedType == SavedFeedType.UNKNOWN) {
                            // Filtered out of parsed domain model
                        } else {
                            savedFeeds.add(
                                SavedFeed(
                                    id = feedItem.id,
                                    type = parsedType,
                                    value = feedItem.value,
                                    pinned = feedItem.pinned
                                )
                            )
                        }
                    }
                }
                is AppBskyActorDefsPreferencesPreferencesUnion.SavedFeedsPref -> {
                    // Legacy v1 saved feeds goes to passthrough untouched
                    passthrough.add(item)
                }
                is AppBskyActorDefsPreferencesPreferencesUnion.FeedViewPref -> {
                    if (item.value.feed == "home") {
                        feedViewPrefs = FeedViewPrefs(
                            hideReplies = item.value.hideReplies ?: false,
                            hideRepliesByUnfollowed = item.value.hideRepliesByUnfollowed ?: false,
                            hideRepliesByLikeCount = item.value.hideRepliesByLikeCount,
                            hideReposts = item.value.hideReposts ?: false,
                            hideQuotePosts = item.value.hideQuotePosts ?: false
                        )
                    } else {
                        passthrough.add(item)
                    }
                }
                is AppBskyActorDefsPreferencesPreferencesUnion.ThreadViewPref -> {
                    threadViewPrefs = ThreadViewPrefs(
                        sort = item.value.sort ?: "hotness",
                        treeViewEnabled = false
                    )
                }
                is AppBskyActorDefsPreferencesPreferencesUnion.InterestsPref -> {
                    interests.addAll(item.value.tags)
                }
                is AppBskyActorDefsPreferencesPreferencesUnion.MutedWordsPref -> {
                    for (mw in item.value.items) {
                        val targets = mw.targets.map { target ->
                            when (target) {
                                AppBskyActorDefsMutedWordTarget.CONTENT -> MutedWordTarget.CONTENT
                                AppBskyActorDefsMutedWordTarget.TAG -> MutedWordTarget.TAG
                            }
                        }.toMutableSet()

                        var cleanVal = mw.value
                        if (cleanVal.startsWith("#")) {
                            cleanVal = cleanVal.removePrefix("#")
                            targets.add(MutedWordTarget.TAG)
                        }

                        val expiresInstant = mw.expiresAt?.value?.let { parseInstant(it) }

                        mutedWords.add(
                            MutedWord(
                                id = mw.id,
                                value = cleanVal,
                                targets = targets.ifEmpty { setOf(MutedWordTarget.CONTENT) },
                                actorTarget = mw.actorTarget,
                                expiresAt = expiresInstant
                            )
                        )
                    }
                }
                is AppBskyActorDefsPreferencesPreferencesUnion.HiddenPostsPref -> {
                    hiddenPosts.addAll(item.value.items.map { it.value })
                }
                is AppBskyActorDefsPreferencesPreferencesUnion.LabelersPref -> {
                    for (l in item.value.labelers) {
                        labelers.add(l.did.toString())
                    }
                }
                is AppBskyActorDefsPreferencesPreferencesUnion.PersonalDetailsPref -> {
                    birthDate = item.value.birthDate?.value?.let { parseInstant(it) }
                }
                is AppBskyActorDefsPreferencesPreferencesUnion.VerificationPrefs -> {
                    verificationHideBadges = item.value.hideBadges ?: false
                }
                is AppBskyActorDefsPreferencesPreferencesUnion.PostInteractionSettingsPref -> {
                    postInteractionSettings = item.value
                }
                is AppBskyActorDefsPreferencesPreferencesUnion.DeclaredAgePref,
                is AppBskyActorDefsPreferencesPreferencesUnion.BskyAppStatePref,
                is AppBskyActorDefsPreferencesPreferencesUnion.LiveEventPreferences,
                is AppBskyActorDefsPreferencesPreferencesUnion.Unexpected -> {
                    passthrough.add(item)
                }
            }
        }

        return BskyPreferences(
            moderationPrefs = ModerationPrefs(
                adultContentEnabled = adultContentEnabled,
                labels = globalLabels,
                labelersPrefs = labelerLabels,
                labelers = labelers,
                mutedWords = mutedWords,
                hiddenPosts = hiddenPosts
            ),
            savedFeeds = savedFeeds,
            feedViewPrefs = feedViewPrefs,
            threadViewPrefs = threadViewPrefs,
            interests = interests,
            birthDate = birthDate,
            verificationHideBadges = verificationHideBadges,
            postInteractionSettings = postInteractionSettings,
            passthrough = passthrough
        )
    }

    fun toUnion(prefs: BskyPreferences): List<AppBskyActorDefsPreferencesPreferencesUnion> {
        val result = mutableListOf<AppBskyActorDefsPreferencesPreferencesUnion>()

        // Adult content pref
        result.add(
            AppBskyActorDefsPreferencesPreferencesUnion.AdultContentPref(
                AppBskyActorDefsAdultContentPref(enabled = prefs.moderationPrefs.adultContentEnabled)
            )
        )

        // Global content label prefs
        for ((label, pref) in prefs.moderationPrefs.labels) {
            result.add(
                AppBskyActorDefsPreferencesPreferencesUnion.ContentLabelPref(
                    AppBskyActorDefsContentLabelPref(
                        labelerDid = null,
                        label = label,
                        visibility = pref.wireValue
                    )
                )
            )
        }

        // Per-labeler content label prefs
        for ((labelerDid, labelMap) in prefs.moderationPrefs.labelersPrefs) {
            for ((label, pref) in labelMap) {
                result.add(
                    AppBskyActorDefsPreferencesPreferencesUnion.ContentLabelPref(
                        AppBskyActorDefsContentLabelPref(
                            labelerDid = DID.parse(labelerDid),
                            label = label,
                            visibility = pref.wireValue
                        )
                    )
                )
            }
        }

        // Subscribed labelers
        if (prefs.moderationPrefs.labelers.isNotEmpty()) {
            result.add(
                AppBskyActorDefsPreferencesPreferencesUnion.LabelersPref(
                    AppBskyActorDefsLabelersPref(
                        labelers = prefs.moderationPrefs.labelers.map {
                            AppBskyActorDefsLabelerPrefItem(did = DID.parse(it))
                        }
                    )
                )
            )
        }

        // Muted words
        if (prefs.moderationPrefs.mutedWords.isNotEmpty()) {
            result.add(
                AppBskyActorDefsPreferencesPreferencesUnion.MutedWordsPref(
                    AppBskyActorDefsMutedWordsPref(
                        items = prefs.moderationPrefs.mutedWords.map { mw ->
                            AppBskyActorDefsMutedWord(
                                id = mw.id,
                                value = mw.value,
                                targets = mw.targets.map { target ->
                                    when (target) {
                                        MutedWordTarget.CONTENT -> AppBskyActorDefsMutedWordTarget.CONTENT
                                        MutedWordTarget.TAG -> AppBskyActorDefsMutedWordTarget.TAG
                                    }
                                },
                                actorTarget = mw.actorTarget,
                                expiresAt = mw.expiresAt?.let { ATProtocolDate(DateTimeFormatter.ISO_INSTANT.format(it)) }
                            )
                        }
                    )
                )
            )
        }

        // Hidden posts
        if (prefs.moderationPrefs.hiddenPosts.isNotEmpty()) {
            result.add(
                AppBskyActorDefsPreferencesPreferencesUnion.HiddenPostsPref(
                    AppBskyActorDefsHiddenPostsPref(
                        items = prefs.moderationPrefs.hiddenPosts.map { uriStr ->
                            ATProtocolURI(uriStr)
                        }
                    )
                )
            )
        }

        // Saved feeds v2
        if (prefs.savedFeeds.isNotEmpty()) {
            result.add(
                AppBskyActorDefsPreferencesPreferencesUnion.SavedFeedsPrefV2(
                    AppBskyActorDefsSavedFeedsPrefV2(
                        items = prefs.savedFeeds.map { sf ->
                            AppBskyActorDefsSavedFeed(
                                id = sf.id,
                                type = sf.type.name.lowercase(),
                                value = sf.value,
                                pinned = sf.pinned
                            )
                        }
                    )
                )
            )
        }

        // Feed view pref (home)
        result.add(
            AppBskyActorDefsPreferencesPreferencesUnion.FeedViewPref(
                AppBskyActorDefsFeedViewPref(
                    feed = "home",
                    hideReplies = prefs.feedViewPrefs.hideReplies,
                    hideRepliesByUnfollowed = prefs.feedViewPrefs.hideRepliesByUnfollowed,
                    hideRepliesByLikeCount = prefs.feedViewPrefs.hideRepliesByLikeCount,
                    hideReposts = prefs.feedViewPrefs.hideReposts,
                    hideQuotePosts = prefs.feedViewPrefs.hideQuotePosts
                )
            )
        )

        // Thread view pref
        result.add(
            AppBskyActorDefsPreferencesPreferencesUnion.ThreadViewPref(
                AppBskyActorDefsThreadViewPref(
                    sort = prefs.threadViewPrefs.sort
                )
            )
        )

        // Interests pref
        if (prefs.interests.isNotEmpty()) {
            result.add(
                AppBskyActorDefsPreferencesPreferencesUnion.InterestsPref(
                    AppBskyActorDefsInterestsPref(tags = prefs.interests)
                )
            )
        }

        // Personal details
        if (prefs.birthDate != null) {
            result.add(
                AppBskyActorDefsPreferencesPreferencesUnion.PersonalDetailsPref(
                    AppBskyActorDefsPersonalDetailsPref(
                        birthDate = ATProtocolDate(DateTimeFormatter.ISO_INSTANT.format(prefs.birthDate))
                    )
                )
            )
        }

        // Verification prefs
        if (prefs.verificationHideBadges) {
            result.add(
                AppBskyActorDefsPreferencesPreferencesUnion.VerificationPrefs(
                    AppBskyActorDefsVerificationPrefs(hideBadges = true)
                )
            )
        }

        // Post interaction settings
        prefs.postInteractionSettings?.let {
            result.add(AppBskyActorDefsPreferencesPreferencesUnion.PostInteractionSettingsPref(it))
        }

        // Passthrough entries
        result.addAll(prefs.passthrough)

        return result
    }

    private fun parseInstant(dateStr: String): Instant? {
        return try {
            Instant.parse(dateStr)
        } catch (e: DateTimeParseException) {
            try {
                java.time.LocalDate.parse(dateStr).atStartOfDay(java.time.ZoneOffset.UTC).toInstant()
            } catch (_: Exception) {
                null
            }
        }
    }
}
