package blue.catbird.feature.thread

import android.os.Build
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.ATProtocolURI
import blue.catbird.petrel.core.types.CID
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewBasic
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.petrel.generated.AppBskyFeedPost
import blue.catbird.util.recordFixtureCid
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.TIRAMISU], application = android.app.Application::class)
class ThreadPostDecodingTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun makePostView(
        record: JsonElement,
        likeCount: Long = 0L,
    ): AppBskyFeedDefsPostView = AppBskyFeedDefsPostView(
        uri = ATProtocolURI("at://did:plc:alice/app.bsky.feed.post/1"),
        cid = CID(recordFixtureCid("post-1")),
        author = AppBskyActorDefsProfileViewBasic(
            did = DID.parse("did:plc:alice"),
            handle = Handle("alice.bsky.social"),
        ),
        record = record,
        indexedAt = ATProtocolDate("2026-08-23T12:00:00.000Z"),
        likeCount = likeCount,
    )

    @Test
    fun `decodePostRecord parses valid and unknown-field JSON and returns null for malformed JSON`() {
        val validJson = JsonObject(
            mapOf(
                "\$type" to JsonPrimitive("app.bsky.feed.post"),
                "text" to JsonPrimitive("Hello thread"),
                "createdAt" to JsonPrimitive("2026-08-23T12:34:00.000Z"),
                "unknownExtraField" to JsonPrimitive("ignored"),
            )
        )
        val decoded = decodePostRecord(makePostView(validJson))
        assertNotNull(decoded)
        assertEquals("Hello thread", decoded!!.text)
        assertEquals("2026-08-23T12:34:00.000Z", decoded.createdAt.value)

        // Malformed record (missing required fields / non-object)
        val malformed = JsonPrimitive("not-a-post-object")
        assertNull(decodePostRecord(makePostView(malformed)))
    }

    @Test
    fun `formatRootTimestamp formats valid ISO timestamp and returns null for null or invalid input`() {
        val validRecord = AppBskyFeedPost(
            text = "Hello",
            createdAt = ATProtocolDate("2026-08-23T12:34:00.000Z"),
        )
        val formatted = formatRootTimestamp(validRecord)
        assertNotNull(formatted)
        assertEquals(true, formatted!!.contains("2026"))

        assertNull(formatRootTimestamp(null))
        assertNull(formatRootTimestampString("not-a-timestamp"))
        assertNull(formatRootTimestampString(""))
    }

    @Test
    fun `memoizing decodePostRecord on post record skips decoding across viewer count recompositions`() {
        val recordJson = JsonObject(
            mapOf(
                "\$type" to JsonPrimitive("app.bsky.feed.post"),
                "text" to JsonPrimitive("Memoized body"),
                "createdAt" to JsonPrimitive("2026-08-23T12:34:00.000Z"),
            )
        )
        val decodeCalls = AtomicInteger(0)
        var likes by mutableIntStateOf(0)

        composeRule.setContent {
            val post = makePostView(record = recordJson, likeCount = likes.toLong())
            val record = remember(post.record) {
                decodeCalls.incrementAndGet()
                decodePostRecord(post)
            }
            val timestamp = remember(record) { formatRootTimestamp(record) }
            Text("${record?.text.orEmpty()} (${likes}) ${timestamp.orEmpty()}")
        }

        composeRule.waitForIdle()
        assertEquals(1, decodeCalls.get())

        // Trigger 5 recompositions with updated likeCount while post.record is unchanged
        repeat(5) {
            likes++
            composeRule.waitForIdle()
        }
        assertEquals(
            "Unchanged post.record must not re-decode across recompositions",
            1,
            decodeCalls.get(),
        )
    }
}
