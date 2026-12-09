package blue.catbird.feature.starterpacks

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.settings.PendingStarterPackContext
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.shell.nux.NuxItem
import blue.catbird.feature.shell.nux.NuxManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StarterPackLandingAndNuxTest {

    @Test
    fun parseBskyStarterPackLocation_acceptsHttpsBskyAppAndRejectsUnsafeTargets() {
        assertEquals(
            "at://alice.bsky.social/app.bsky.graph.starterpack/3labc",
            PublicStarterPackClient.parseBskyStarterPackLocation("https://bsky.app/starter-pack/alice.bsky.social/3labc"),
        )
        assertEquals(
            "at://did:plc:abc/app.bsky.graph.starterpack/3lxyz",
            PublicStarterPackClient.parseBskyStarterPackLocation("/start/did:plc:abc/3lxyz"),
        )
        assertNull(PublicStarterPackClient.parseBskyStarterPackLocation("http://bsky.app/starter-pack/alice/123"))
        assertNull(PublicStarterPackClient.parseBskyStarterPackLocation("https://evil.example/starter-pack/alice/123"))
        assertNull(PublicStarterPackClient.parseBskyStarterPackLocation("javascript:alert(1)"))
    }

    @Test
    fun parsePreviewJson_extractsTitleCreatorMembersAndFeeds() {
        val raw = """
            {
              "starterPack": {
                "uri": "at://did:plc:creator/app.bsky.graph.starterpack/3lpack",
                "cid": "bafyreipack",
                "record": {
                  "name": "Android Builders",
                  "description": "Great Kotlin and Compose devs"
                },
                "creator": {
                  "did": "did:plc:creator",
                  "handle": "creator.bsky.social",
                  "displayName": "Creator"
                },
                "joinedAllTimeCount": 128,
                "listItemsSample": [
                  {
                    "subject": {
                      "did": "did:plc:m1",
                      "handle": "m1.bsky.social",
                      "displayName": "Member One"
                    }
                  }
                ],
                "feeds": [
                  {
                    "uri": "at://did:plc:creator/app.bsky.feed.generator/android",
                    "displayName": "Android Feed"
                  }
                ]
              }
            }
        """.trimIndent()

        val client = PublicStarterPackClient()
        val preview = client.parsePreviewJson(raw)
        assertEquals("Android Builders", preview.name)
        assertEquals("creator.bsky.social", preview.creatorHandle)
        assertEquals(128, preview.joinedCount)
        assertEquals(1, preview.sampleMembers.size)
        assertEquals("did:plc:m1", preview.sampleMembers.first().did)
        assertEquals(1, preview.feeds.size)
        assertEquals("Android Feed", preview.feeds.first().displayName)
    }

    @Test
    fun pendingStarterPackContext_persistsAcrossRepositoryInstancesAndNuxHonorsSnooze() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo1 = SettingsRepository(context)
        val pending = PendingStarterPackContext(
            uri = "at://did:plc:creator/app.bsky.graph.starterpack/3lpack",
            name = "Android Builders",
            creatorHandle = "creator.bsky.social",
        )
        repo1.pendingStarterPack = pending

        val repo2 = SettingsRepository(context)
        assertEquals(pending, repo2.pendingStarterPack)

        repo2.pendingStarterPack = null
        assertNull(repo1.pendingStarterPack)

        // NUX manager respects completion and 3-hour snooze
        val nuxManager = NuxManager(repo2)
        val first = nuxManager.getNextEligibleNux()
        assertEquals(NuxItem.BOOKMARKS, first)
        nuxManager.markNuxCompleted(NuxItem.BOOKMARKS)
        assertNull("Snooze must suppress immediate second NUX dialog", nuxManager.getNextEligibleNux())
    }
}
