package blue.catbird.services.moderation

import blue.catbird.domain.model.ContentVisibility
import blue.catbird.domain.model.Label
import blue.catbird.domain.model.LabelPreferences
import blue.catbird.domain.model.LabelVisibility
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ContentFilterService @Inject constructor() {

    private val warningMessages = mapOf(
        "porn" to "Adult Content (Pornography)",
        "sexual" to "Sexually Suggestive",
        "nudity" to "Nudity",
        "nsfl" to "Not Safe For Life",
        "gore" to "Graphic Violence (Gore)",
        "graphic-media" to "Graphic Media",
        "!hide" to "Content Hidden by Moderator",
        "!warn" to "Content Warning",
        "dmca-violation" to "DMCA Violation",
        "doxxing" to "Doxxing",
        "spoiler" to "Spoiler"
    )

    private val mediaBlurLabels = setOf(
        "porn", "sexual", "nudity", "nsfl", "gore", "graphic-media"
    )

    fun shouldHidePost(
        labels: List<Label>,
        preferences: LabelPreferences
    ): ContentVisibility {
        if (labels.isEmpty()) return ContentVisibility.Show

        val activeLabels = labels.filter { it.neg != true }
        if (activeLabels.isEmpty()) return ContentVisibility.Show

        var mostRestrictive: ContentVisibility = ContentVisibility.Show

        for (label in activeLabels) {
            val visibility = preferences.visibilityFor(label.value)
            when (visibility) {
                LabelVisibility.HIDE -> return ContentVisibility.Hide
                LabelVisibility.WARN -> {
                    if (mostRestrictive is ContentVisibility.Show) {
                        val message = getWarningForLabel(label.value)
                        mostRestrictive = ContentVisibility.Warn(message)
                    }
                }
                LabelVisibility.SHOW -> { /* no-op */ }
            }
        }

        return mostRestrictive
    }

    fun shouldBlurMedia(
        labels: List<Label>,
        preferences: LabelPreferences
    ): Boolean {
        val activeLabels = labels.filter { it.neg != true }
        return activeLabels.any { label ->
            label.value in mediaBlurLabels &&
                preferences.visibilityFor(label.value) != LabelVisibility.SHOW
        }
    }

    fun getWarningMessage(labels: List<Label>): String? {
        val activeLabels = labels.filter { it.neg != true }
        if (activeLabels.isEmpty()) return null

        val messages = activeLabels.mapNotNull { warningMessages[it.value] }
        return when {
            messages.isEmpty() -> null
            messages.size == 1 -> messages.first()
            else -> messages.joinToString(", ")
        }
    }

  /**
   * Filter a list of feed posts based on tuner settings and label preferences.
   * Mirrors the iOS ContentFilterService.filterFeedViewPosts().
   */
  fun filterPosts(
    posts: List<blue.catbird.domain.model.FeedPost>,
    settings: blue.catbird.services.feed.FeedTuner.TunerSettings,
    labelPreferences: LabelPreferences,
  ): List<blue.catbird.domain.model.FeedPost> =
    posts.filter { shouldShowPost(it, settings, labelPreferences) }

  /**
   * Determine if a single post should be shown based on all filter rules.
   * Filter order (matches iOS):
   * 1. Hidden posts / blocked users / muted users
   * 2. Reply filtering
   * 3. Repost filtering
   * 4. Content label filtering
   */
  fun shouldShowPost(
    post: blue.catbird.domain.model.FeedPost,
    settings: blue.catbird.services.feed.FeedTuner.TunerSettings,
    labelPreferences: LabelPreferences,
  ): Boolean {
    // 1. Hidden posts
    if (post.uri in settings.hiddenPosts) return false
    // Blocked users
    if (post.author.did in settings.blockedUsers) return false
    // Muted users
    if (post.author.did in settings.mutedUsers) return false

    // 2. Reply filtering
    if (settings.hideReplies && post.reply != null && post.reason == null) return false

    // 3. Repost filtering
    if (settings.hideReposts && post.reason is blue.catbird.domain.model.FeedReason.Repost) return false

    // 4. Content label filtering
    if (post.labels.isNotEmpty()) {
      for (labelValue in post.labels) {
        val visibility = labelPreferences.visibilityFor(labelValue.value)
        if (visibility == LabelVisibility.HIDE) return false
      }
    }

    return true
  }

  private fun getWarningForLabel(value: String): String =
        warningMessages[value] ?: "Content Warning"
}
