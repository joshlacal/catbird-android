package blue.catbird.feature.shell.nux

import blue.catbird.data.auth.AccountManager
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
class NuxManager internal constructor(
    private val settingsRepository: SettingsRepository,
    private val activeDidProvider: () -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Inject
    constructor(
        settingsRepository: SettingsRepository,
        accountManager: AccountManager,
    ) : this(
        settingsRepository = settingsRepository,
        activeDidProvider = { accountManager.currentDid.value },
    )

    constructor(settingsRepository: SettingsRepository) : this(
        settingsRepository = settingsRepository,
        activeDidProvider = { null },
    )

    companion object {
        internal const val SNOOZE_DURATION_MS = 3 * 60 * 60 * 1000L // 3 hours
    }

    fun getNextEligibleNux(): NuxItem? {
        val did = activeDidProvider()
        val now = clock()
        if (now < settingsRepository.getNuxSnoozeUntil(did)) {
            return null
        }

        val completed = settingsRepository.getCompletedNuxs(did)
        return NuxItem.entries.firstOrNull { item ->
            !completed.contains(item.key)
        }
    }

    fun markNuxCompleted(item: NuxItem) {
        val did = activeDidProvider()
        val completed = settingsRepository.getCompletedNuxs(did) + item.key
        settingsRepository.setCompletedNuxs(did, completed)
        snoozeNuxs()
    }

    fun dismissNux(
        @Suppress("UNUSED_PARAMETER") item: NuxItem,
    ) {
        snoozeNuxs()
    }

    fun snoozeNuxs() {
        val did = activeDidProvider()
        val now = clock()
        settingsRepository.setNuxSnoozeUntil(did, now + SNOOZE_DURATION_MS)
    }
}
