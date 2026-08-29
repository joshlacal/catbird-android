package blue.catbird.feature.settings

import android.os.Build
import blue.catbird.data.settings.SettingsRepository
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class NotificationPrefsTest {

    private lateinit var repository: SettingsRepository

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("catbird_settings", 0).edit().clear().commit()
        repository = SettingsRepository(context)
    }

    @Test
    fun testNotificationPrefsDefaultsToTrue() {
        assertTrue(repository.notifyLikes)
        assertTrue(repository.notifyReposts)
        assertTrue(repository.notifyFollows)
        assertTrue(repository.notifyMentions)
        assertTrue(repository.notifyReplies)
        assertTrue(repository.notifyQuotes)
        assertTrue(repository.notifyDirectMessages)
    }

    @Test
    fun testNotificationPrefsRoundTrip() {
        // Toggle everything to false
        repository.notifyLikes = false
        repository.notifyReposts = false
        repository.notifyFollows = false
        repository.notifyMentions = false
        repository.notifyReplies = false
        repository.notifyQuotes = false
        repository.notifyDirectMessages = false

        // Assert they persisted as false
        assertFalse(repository.notifyLikes)
        assertFalse(repository.notifyReposts)
        assertFalse(repository.notifyFollows)
        assertFalse(repository.notifyMentions)
        assertFalse(repository.notifyReplies)
        assertFalse(repository.notifyQuotes)
        assertFalse(repository.notifyDirectMessages)

        // Toggle back to true
        repository.notifyLikes = true
        repository.notifyReposts = true
        repository.notifyFollows = true
        repository.notifyMentions = true
        repository.notifyReplies = true
        repository.notifyQuotes = true
        repository.notifyDirectMessages = true

        // Assert they are true again
        assertTrue(repository.notifyLikes)
        assertTrue(repository.notifyReposts)
        assertTrue(repository.notifyFollows)
        assertTrue(repository.notifyMentions)
        assertTrue(repository.notifyReplies)
        assertTrue(repository.notifyQuotes)
        assertTrue(repository.notifyDirectMessages)
    }
}
