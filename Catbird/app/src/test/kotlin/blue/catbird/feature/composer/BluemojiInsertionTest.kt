package blue.catbird.feature.composer

import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.composerReduce
import blue.catbird.feature.composer.state.insertBluemoji
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BluemojiInsertionTest {
    private val did = "did:plc:w5pfavrjij2ax3ur34tvbkg2"
    private val asset = "bafkreid2gz6qqan76e5ixrw2tgrwof5aqhulxj2gqptryn7j7s4og5vepm"
    private val wave =
        BluemojiItem(
            uri = "at://$did/blue.moji.collection.item/wave",
            cid = "bafyreigcbejsa3332dexqnqg5t5nx5d46g57u2nndfotuiwjsq3hvsmkfa",
            did = did,
            name = ":wave:",
            alt = "Waving hand",
            inlineFormats = mapOf("png_128" to asset),
            stickerFormats = mapOf("png_512" to asset),
        )

    @Test
    fun replacesReversedSelectionAndKeepsUnicodeAroundIt() {
        val text = "🦢 hi 世界"
        val result = ComposerPostDraft(text = text).insertBluemoji(wave, 5, 3)
        assertEquals("🦢 :wave: 世界", result.draft.text)
        assertEquals("🦢 :wave:".length, result.cursor)
        assertEquals(wave, result.draft.bluemoji[":wave:"])
        val json = Json.encodeToString(result.draft)
        assertEquals(result.draft, Json.decodeFromString<ComposerPostDraft>(json))
    }

    @Test
    fun avoidsExistingTextAndDisambiguatesDifferentRecords() {
        val first = ComposerPostDraft(text = "keep :wave:").insertBluemoji(wave, 100, 100)
        val second = first.draft.insertBluemoji(wave.copy(uri = wave.uri + "2"), first.cursor, first.cursor)
        val third = second.draft.insertBluemoji(wave, second.cursor, second.cursor)
        assertEquals("keep :wave: :wave-2: :wave-3: :wave-2: ", third.draft.text)
        assertEquals(setOf(":wave-2:", ":wave-3:"), third.draft.bluemoji.keys)
    }

    @Test
    fun onlyBindsTheEditedThreadPostAndDropsDeletedAliases() {
        val initial = ComposerThreadState(posts = listOf(ComposerPostDraft(id = "a"), ComposerPostDraft(id = "b")))
        val inserted = composerReduce(initial, ComposerAction.InsertBluemoji("b", wave, 0, 0))
        assertTrue(inserted.isDirty)
        assertTrue(
            inserted.posts
                .first()
                .bluemoji
                .isEmpty(),
        )
        assertEquals(mapOf(":wave:" to wave), inserted.posts.last().bluemoji)
        val edited = composerReduce(inserted, ComposerAction.UpdateText("b", "hello"))
        assertTrue(
            edited.posts
                .last()
                .bluemoji
                .isEmpty(),
        )
    }

    @Test
    fun stickerIsAStandaloneAttachmentThatCanBeRemoved() {
        val initial = ComposerThreadState()
        val id = initial.activePost.id
        val attached = composerReduce(initial, ComposerAction.SetSticker(id, wave))
        assertFalse(attached.activePost.isEmpty)
        assertTrue(attached.activePost.hasMedia)
        assertFalse(attached.activePost.canAddSticker)
        assertEquals(attached, composerReduce(attached, ComposerAction.AttachLink(id, "https://example.test")))
        val removed = composerReduce(attached, ComposerAction.SetSticker(id, null))
        assertTrue(removed.activePost.isEmpty)
        val linked = composerReduce(initial, ComposerAction.AttachLink(id, "https://example.test"))
        assertNull(composerReduce(linked, ComposerAction.SetSticker(id, wave)).activePost.bluemojiSticker)
    }
}
