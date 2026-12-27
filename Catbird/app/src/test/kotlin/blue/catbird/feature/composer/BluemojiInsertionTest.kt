package blue.catbird.feature.composer

import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.data.repository.ResolvedLink
import blue.catbird.feature.composer.drafts.DraftMapper
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.composerReduce
import blue.catbird.feature.composer.state.insertBluemoji
import blue.catbird.feature.composer.state.removeBluemojiPlacement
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
    fun hidingLinkPreservesTheSelectedAliasAndItsUtf16Offset() {
        val url = "https://example.org/post"
        val preview = ResolvedLink.External(url, "Post", "", null)
        for (linkFirst in listOf(false, true)) {
            val before = "\n💬 :wave:  "
            val caption = if (linkFirst) "$url $before" else before
            val selected = ComposerPostDraft(text = caption, linkUrl = url).insertBluemoji(wave, caption.length, caption.length).draft
            val post = if (linkFirst) selected else selected.copy(text = selected.text + url)
            val edit = checkNotNull(post.linkTextEdit(preview))
            val state = ComposerThreadState(posts = listOf(post))
            val hidden = composerReduce(state, ComposerAction.UpdateText(post.id, edit.text, edit.cursor)).activePost
            val placement = hidden.bluemojiPlacements.single()
            assertEquals(if (linkFirst) " $before:wave: " else "$before:wave: ", hidden.text)
            assertEquals(hidden.text.lastIndexOf(":wave:"), placement.start)
            assertEquals(":wave:", hidden.text.substring(placement.start, placement.end))
            assertEquals(wave, placement.item)
            assertEquals(url, hidden.linkUrl)
        }
    }

    @Test
    fun treatsOnlyCatalogAliasesAsBoundariesWhenTheyTouchTheLink() {
        val url = "https://example.org/post"
        val preview = ResolvedLink.External(url, "Post", "", null)
        val selected = ComposerPostDraft(text = url, linkUrl = url).insertBluemoji(wave, url.length, url.length).draft
        val joined = "$url:wave: $url"
        val state = ComposerThreadState(posts = listOf(selected))
        val adjacent = composerReduce(state, ComposerAction.UpdateText(selected.id, "$url:wave: ", url.length))
        val post = composerReduce(adjacent, ComposerAction.UpdateText(selected.id, joined, joined.length)).activePost
        val edit = checkNotNull(post.linkTextEdit(preview))
        val hidden = composerReduce(ComposerThreadState(posts = listOf(post)), ComposerAction.UpdateText(post.id, edit.text, edit.cursor))
        assertEquals(":wave: $url", hidden.activePost.text)
        assertEquals(
            0,
            hidden.activePost.bluemojiPlacements
                .single()
                .start,
        )
        assertEquals(
            wave,
            hidden.activePost.bluemojiPlacements
                .single()
                .item,
        )
        assertEquals("$url:wave: ", post.copy(bluemojiPlacements = emptyList()).linkTextEdit(preview)?.text)
        assertTrue(post.copy(linkUrl = "$url:wave").cardOnlyLink)
    }

    @Test
    fun replacesReversedSelectionAndKeepsUnicodeAroundIt() {
        val text = "🦢 hi 世界"
        val result = ComposerPostDraft(text = text).insertBluemoji(wave, 5, 3)
        assertEquals("🦢 :wave: 世界", result.draft.text)
        assertEquals("🦢 :wave:".length, result.cursor)
        assertEquals(
            wave,
            result.draft.bluemojiPlacements
                .single()
                .item,
        )
        val json = Json.encodeToString(result.draft)
        assertEquals(result.draft, Json.decodeFromString<ComposerPostDraft>(json))
    }

    @Test
    fun insertingBesideHashtagsLeavesEachTagSeparate() {
        val initial = ComposerPostDraft(text = "#birds#swans")
        val post = initial.insertBluemoji(wave, 6, 6).draft
        assertEquals("#birds :wave: #swans", post.text)
        val placement = post.bluemojiPlacements.single()
        assertEquals(wave.name, post.text.substring(placement.start, placement.end))
    }

    @Test
    fun sameShortcodesCanReferToDifferentItemsAndTypedTextStaysPlain() {
        val first = ComposerPostDraft(text = "keep :wave:").insertBluemoji(wave, 100, 100)
        val other = wave.copy(uri = wave.uri + "2")
        val second = first.draft.insertBluemoji(other, first.cursor, first.cursor)
        val third = second.draft.insertBluemoji(wave, second.cursor, second.cursor)
        assertEquals("keep :wave: :wave: :wave: :wave: ", third.draft.text)
        assertEquals(listOf(wave, other, wave), third.draft.bluemojiPlacements.map { it.item })
        assertEquals(listOf(12, 19, 26), third.draft.bluemojiPlacements.map { it.start })
    }

    @Test
    fun typedCopyBeforeInsertionAndDeletionAfterItKeepOnlySelectedInstance() {
        val initial = ComposerThreadState()
        val post = initial.activePost.insertBluemoji(wave, 0, 0).draft
        val inserted = composerReduce(initial, ComposerAction.InsertBluemoji(post))
        val more = composerReduce(inserted, ComposerAction.UpdateText(post.id, ":wave: :wave: ", 7))
        assertEquals(
            7,
            more.activePost.bluemojiPlacements
                .single()
                .start,
        )
        val less = composerReduce(more, ComposerAction.UpdateText(post.id, ":wave: ", 7))
        assertTrue(less.activePost.bluemojiPlacements.isEmpty())
    }

    @Test
    fun onlyBindsTheEditedThreadPostAndDropsDeletedAliases() {
        val initial = ComposerThreadState(posts = listOf(ComposerPostDraft(id = "a"), ComposerPostDraft(id = "b")))
        val inserted =
            composerReduce(
                initial,
                ComposerAction.InsertBluemoji(
                    initial.posts
                        .last()
                        .insertBluemoji(wave, 0, 0)
                        .draft,
                ),
            )
        assertTrue(inserted.isDirty)
        assertTrue(
            inserted.posts
                .first()
                .bluemojiPlacements
                .isEmpty(),
        )
        assertEquals(
            wave,
            inserted.posts
                .last()
                .bluemojiPlacements
                .single()
                .item,
        )
        val edited = composerReduce(inserted, ComposerAction.UpdateText("b", "hello"))
        assertTrue(
            edited.posts
                .last()
                .bluemojiPlacements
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

    @Test
    fun serverDraftRoundTripKeepsReadableFallbacksWithoutInventingSelections() {
        val inline = ComposerPostDraft(text = "Hi").insertBluemoji(wave, 2, 2).draft
        val sticker = ComposerPostDraft(bluemojiSticker = wave)
        val captioned = sticker.copy(text = "Hello there")
        val named = sticker.copy(text = "Hello :wave:")
        val state = ComposerThreadState(posts = listOf(inline, sticker, captioned, named))
        val (draft, _) = DraftMapper.toServerDraft(state, "dev-1", "Pixel 9")
        val restored = DraftMapper.fromServerDraft(draft, emptyMap())
        assertEquals(listOf("Hi :wave:", ":wave:", "Hello there :wave:", "Hello :wave:"), restored.posts.map { it.text.trim() })
        assertTrue(restored.posts.all { it.bluemojiPlacements.isEmpty() && it.bluemojiSticker == null })
    }

    @Test
    fun removeBluemojiPlacementDeletesShortcodeAndPreservesSurroundingText() {
        val initial = ComposerPostDraft(text = "Morning light over the harbor #photography")
        val inserted = initial.insertBluemoji(wave, 29, 29).draft
        assertEquals("Morning light over the harbor :wave: #photography", inserted.text)
        val placement = inserted.bluemojiPlacements.single()

        val removed = inserted.removeBluemojiPlacement(placement)
        assertEquals("Morning light over the harbor #photography", removed.draft.text)
        assertTrue(removed.draft.bluemojiPlacements.isEmpty())
        assertEquals(30, removed.cursor)
    }

    @Test
    fun removeBluemojiPlacementShiftsLaterPlacementsCleanly() {
        val other = wave.copy(uri = wave.uri + "2", name = ":spark:")
        val first = ComposerPostDraft(text = "Hello").insertBluemoji(wave, 5, 5)
        val second = first.draft.insertBluemoji(other, first.cursor, first.cursor)
        val third = second.draft.insertBluemoji(wave, second.cursor, second.cursor)
        assertEquals("Hello :wave: :spark: :wave: ", third.draft.text)
        assertEquals(3, third.draft.bluemojiPlacements.size)

        val removedFirst = third.draft.removeBluemojiPlacement(third.draft.bluemojiPlacements[0]).draft
        assertEquals("Hello :spark: :wave: ", removedFirst.text)
        assertEquals(2, removedFirst.bluemojiPlacements.size)
        for (p in removedFirst.bluemojiPlacements) {
            assertEquals(p.item.name, removedFirst.text.substring(p.start, p.end))
        }

        val removedLast = removedFirst.removeBluemojiPlacement(removedFirst.bluemojiPlacements[1]).draft
        assertEquals("Hello :spark: ", removedLast.text)
        val remaining = removedLast.bluemojiPlacements.single()
        assertEquals(other, remaining.item)
        assertEquals(":spark:", removedLast.text.substring(remaining.start, remaining.end))
    }

    @Test
    fun removeBluemojiActionClearsSolePlacementAndMarksDirty() {
        val initial = ComposerThreadState()
        val insertedDraft = initial.activePost.insertBluemoji(wave, 0, 0).draft
        val inserted = composerReduce(initial, ComposerAction.InsertBluemoji(insertedDraft))
        val placement = inserted.activePost.bluemojiPlacements.single()

        val removed = composerReduce(inserted, ComposerAction.RemoveBluemoji(inserted.activePost.id, placement))
        assertTrue(removed.isDirty)
        assertEquals("", removed.activePost.text)
        assertTrue(removed.activePost.bluemojiPlacements.isEmpty())
    }
}
