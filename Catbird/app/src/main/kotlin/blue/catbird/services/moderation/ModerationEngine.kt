package blue.catbird.services.moderation

import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.prefs.PreferencesRepository
import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.data.repository.toFeedPost
import blue.catbird.domain.model.LabelValue
import blue.catbird.domain.model.toDomainModel
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.ComAtprotoLabelDefsLabel
import javax.inject.Inject
import javax.inject.Singleton

data class ViewerRelation(
    val muted: Boolean = false,
    val mutedByList: Boolean = false,
    val blocking: String? = null,
    val blockedBy: Boolean = false,
    val following: String? = null,
)

data class ModerationSubjectPost(
    val uri: String,
    val authorDid: String,
    val text: String,
    val tags: List<String> = emptyList(),
    val altTexts: List<String> = emptyList(),
    val labels: List<LabelValue> = emptyList(),
    val authorLabels: List<LabelValue> = emptyList(),
    val authorViewer: ViewerRelation? = null,
    val isFollowingAuthor: Boolean = authorViewer?.following != null,
    val embedAuthorDid: String? = null,
)

data class ModerationSubjectProfile(
    val did: String,
    val handle: String? = null,
    val displayName: String? = null,
    val description: String? = null,
    val labels: List<ComAtprotoLabelDefsLabel> = emptyList(),
    val viewer: ViewerRelation? = null,
)

data class ModerationSubjectNotification(
    val author: ModerationSubjectProfile,
    val reasonSubject: ModerationSubjectPost?,
    val labels: List<ComAtprotoLabelDefsLabel> = emptyList(),
)

data class ModerationSubjectFeedGenerator(
    val uri: String,
    val creator: ModerationSubjectProfile,
    val labels: List<ComAtprotoLabelDefsLabel> = emptyList(),
)

data class ModerationSubjectUserList(
    val uri: String,
    val creator: ModerationSubjectProfile,
    val labels: List<ComAtprotoLabelDefsLabel> = emptyList(),
)

@Singleton
class ModerationEngine
    @Inject
    constructor(
        private val labelerDefs: LabelerDefinitionsRepository,
        private val preferencesRepository: PreferencesRepository,
        private val authRepository: AuthRepository,
    ) {
        private val myDid: String?
            get() = (authRepository.authState.value as? AuthState.Authenticated)?.did

        fun moderatePost(subject: ModerationSubjectPost): ModerationDecision {
            val isMe = subject.authorDid == myDid
            val causes = mutableListOf<ModerationCause>()
            val prefs = preferencesRepository.preferences.value.moderationPrefs

            // Hidden posts
            if (prefs.hiddenPosts.contains(subject.uri)) {
                causes.add(ModerationCause.HiddenPost)
            }

            // Viewer relation (Blocking, BlockedBy, Muted)
            subject.authorViewer?.let { viewer ->
                if (viewer.blocking != null) {
                    causes.add(ModerationCause.Blocking(viewer.blocking))
                }
                if (viewer.blockedBy) {
                    causes.add(ModerationCause.BlockedBy)
                }
                if (viewer.muted || viewer.mutedByList) {
                    causes.add(ModerationCause.Muted)
                }
            }

            // Muted words
            val matchedMutedWord =
                MutedWordMatcher.match(
                    postText = subject.text,
                    tags = subject.tags,
                    altTexts = subject.altTexts,
                    authorDid = subject.authorDid,
                    isFollowingAuthor = subject.isFollowingAuthor,
                    mutedWords = prefs.mutedWords,
                )
            if (matchedMutedWord != null) {
                causes.add(ModerationCause.MutedWord(matchedMutedWord.value))
            }

            // Labels on post
            for (label in subject.labels) {
                evaluateLabel(label, LabelTarget.CONTENT, prefs, causes)
            }

            // Labels on author
            for (label in subject.authorLabels) {
                evaluateLabel(label, LabelTarget.ACCOUNT, prefs, causes)
            }

            return ModerationDecision(causes, isMe)
        }

        fun moderateProfile(subject: ModerationSubjectProfile): ModerationDecision {
            val isMe = subject.did == myDid
            val causes = mutableListOf<ModerationCause>()
            val prefs = preferencesRepository.preferences.value.moderationPrefs

            subject.viewer?.let { viewer ->
                if (viewer.blocking != null) {
                    causes.add(ModerationCause.Blocking(viewer.blocking))
                }
                if (viewer.blockedBy) {
                    causes.add(ModerationCause.BlockedBy)
                }
                if (viewer.muted || viewer.mutedByList) {
                    causes.add(ModerationCause.Muted)
                }
            }

            for (label in subject.labels) {
                evaluateLabel(label.toDomainModel(), LabelTarget.ACCOUNT, prefs, causes)
            }

            return ModerationDecision(causes, isMe)
        }

        fun moderateUserList(subject: ModerationSubjectUserList): ModerationDecision {
            val isMe = subject.creator.did == myDid
            val causes = mutableListOf<ModerationCause>()
            val prefs = preferencesRepository.preferences.value.moderationPrefs

            subject.creator.viewer?.let { viewer ->
                if (viewer.blocking != null) {
                    causes.add(ModerationCause.Blocking(viewer.blocking))
                }
                if (viewer.blockedBy) {
                    causes.add(ModerationCause.BlockedBy)
                }
                if (viewer.muted || viewer.mutedByList) {
                    causes.add(ModerationCause.Muted)
                }
            }

            for (label in subject.labels) {
                evaluateLabel(label.toDomainModel(), LabelTarget.CONTENT, prefs, causes)
            }

            return ModerationDecision(causes, isMe)
        }

        private fun evaluateLabel(
            label: LabelValue,
            target: LabelTarget,
            prefs: blue.catbird.data.prefs.model.ModerationPrefs,
            causes: MutableList<ModerationCause>,
        ) {
            if (!label.isActive()) return
            val labelerDidStr = label.src.ifEmpty { null }
            val labelVal = label.value

            // Resolve label definition
            val customDefs = labelerDefs.labelDefs.value[labelerDidStr]
            val def =
                customDefs?.get(labelVal) ?: GlobalLabels.DEFS[labelVal] ?: InterpretedLabelDefinition(
                    identifier = labelVal,
                    blurs = LabelBlurs.CONTENT,
                    severity = LabelSeverity.INFORM,
                    defaultSetting = LabelPreference.WARN,
                    adultOnly = false,
                    configurable = true,
                    localizedName = labelVal,
                    localizedDescription = null,
                    definedBy = labelerDidStr,
                )

            // Resolve user preference for this label
            val pref = resolveUserPreference(labelVal, labelerDidStr, def, prefs)

            val priority =
                when {
                    def.identifier == "!hide" -> 1
                    def.identifier == "!warn" -> 2
                    pref == LabelPreference.HIDE -> 5
                    pref == LabelPreference.WARN -> 7
                    else -> 8
                }

            causes.add(
                ModerationCause.Label(
                    label = labelVal,
                    labelerDid = labelerDidStr,
                    def = def,
                    setting = pref,
                    target = target,
                    priority = priority,
                ),
            )
        }

        private fun resolveUserPreference(
            labelVal: String,
            labelerDid: String?,
            def: InterpretedLabelDefinition,
            prefs: blue.catbird.data.prefs.model.ModerationPrefs,
        ): LabelPreference {
            // If adult content is disabled and label is adultOnly, force HIDE
            if (def.adultOnly && !prefs.adultContentEnabled) {
                return LabelPreference.HIDE
            }

            // Check per-labeler override
            if (labelerDid != null) {
                prefs.labelersPrefs[labelerDid]?.get(labelVal)?.let { return it }
            }

            // Check global override
            prefs.labels[labelVal]?.let { return it }

            // Fall back to definition default setting
            return def.defaultSetting
        }

        // Adapters for petrel views
        fun moderatePostView(postView: AppBskyFeedDefsPostView): ModerationDecision {
            val post = requireNotNull(postView.toFeedPost(includeAuthorModeration = true, logErrors = false))
            return moderatePost(post.toModerationSubject())
        }
    }
