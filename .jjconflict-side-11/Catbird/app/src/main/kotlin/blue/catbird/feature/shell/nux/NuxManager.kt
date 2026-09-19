package blue.catbird.feature.shell.nux

import blue.catbird.data.settings.SettingsRepository
import javax.inject.Inject
import javax.inject.Singleton

enum class NuxItem(
    val key: String,
    val title: String,
    val description: String,
    val emoji: String,
) {
    BOOKMARKS(
        key = "nux_bookmarks",
        title = "Bookmarks",
        description = "Save posts to your private bookmarks list to read or reference later.",
        emoji = "🔖",
    ),
    INVITE_FRIENDS(
        key = "nux_invite_friends",
        title = "Invite Friends",
        description = "Share your profile QR code or invite link to bring your friends to Bluesky.",
        emoji = "👥",
    ),
    GROUP_CHATS(
        key = "nux_group_chats",
        title = "Group Chats",
        description = "Chat with multiple people at once in encrypted group conversations.",
        emoji = "💬",
    ),
}

@Singleton
class NuxManager @Inject constructor(
    private val settingsRepository: SettingsRepository,
) {
    companion object {
        private const val SNOOZE_DURATION_MS = 3 * 60 * 60 * 1000L // 3 hours
    }

    fun getNextEligibleNux(): NuxItem? {
        val now = System.currentTimeMillis()
        if (now < settingsRepository.nuxSnoozeUntil) {
            return null
        }

        val completed = settingsRepository.completedNuxs
        return NuxItem.entries.firstOrNull { item ->
            !completed.contains(item.key)
        }
    }

    fun markNuxCompleted(item: NuxItem) {
        val completed = settingsRepository.completedNuxs + item.key
        settingsRepository.completedNuxs = completed
        snoozeNuxs()
    }

    fun dismissNux(item: NuxItem) {
        markNuxCompleted(item)
    }

    fun snoozeNuxs() {
        val now = System.currentTimeMillis()
        settingsRepository.nuxSnoozeUntil = now + SNOOZE_DURATION_MS
    }
}
