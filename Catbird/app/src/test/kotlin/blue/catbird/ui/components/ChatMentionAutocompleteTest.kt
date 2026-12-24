package blue.catbird.ui.components

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatMentionAutocompleteTest {
    @Test
    fun `detectMentionToken triggers at start, after whitespace, and after opening punctuation`() {
        assertEquals(MentionToken("", 0, 1), detectMentionToken("@", 1))
        assertEquals(MentionToken("ali", 0, 4), detectMentionToken("@ali", 4))
        assertEquals(MentionToken("ali", 3, 7), detectMentionToken("hi @ali", 7))
        assertEquals(MentionToken("ali", 3, 7), detectMentionToken("hi\n@ali", 7))
        assertEquals(MentionToken("ali", 3, 7), detectMentionToken("hi\t@ali", 7))
        assertEquals(MentionToken("ali", 1, 5), detectMentionToken("(@ali", 5))
        assertEquals(MentionToken("ali", 1, 5), detectMentionToken("[@ali", 5))
        assertEquals(MentionToken("ali", 1, 5), detectMentionToken("{@ali", 5))
        assertEquals(MentionToken("ali", 1, 5), detectMentionToken("\"@ali", 5))
        assertEquals(MentionToken("ali", 1, 5), detectMentionToken("'@ali", 5))
        assertEquals(MentionToken("ali", 5, 9), detectMentionToken("hey (@ali)", 9))
    }

    @Test
    fun `detectMentionToken rejects emails, mid-word at, whitespace in query, and non-collapsed selection`() {
        assertNull(detectMentionToken("a@b.com", 7))
        assertNull(detectMentionToken("foo.bar@example.org", 19))
        assertNull(detectMentionToken("user_1@domain.com", 17))
        assertNull(detectMentionToken("@@alice", 7))
        assertNull(detectMentionToken("@alice bob", 10))
        assertNull(detectMentionToken("@alice\nbob", 10))
        assertNull(detectMentionToken("@alice\tbob", 10))
        assertNull(detectMentionToken("hello world", 5))
        assertNull(detectMentionToken(TextFieldValue("hi @alice", TextRange(3, 9))))
    }

    @Test
    fun `applyMentionReplacement inserts handle plus space and preserves trailing text and cursor`() {
        val midSentence = TextFieldValue(text = "Hi @ali world", selection = TextRange(7))
        val token = detectMentionToken(midSentence)
        assertNotNull(token)

        val updated = applyMentionReplacement(midSentence, token!!, "alice.bsky.social")
        assertEquals("Hi @alice.bsky.social  world", updated.text)
        assertEquals(TextRange(22), updated.selection)

        val inParens = TextFieldValue(text = "cc (@al)", selection = TextRange(7))
        val parenToken = detectMentionToken(inParens)!!
        val updatedParens = applyMentionReplacement(inParens, parenToken, "@alice.example")
        assertEquals("cc (@alice.example )", updatedParens.text)
        assertEquals(TextRange(19), updatedParens.selection)
    }

    @Test
    fun `filterAndRankLocalMentions excludes self, skips invalid handles, dedups devices, and ranks prefix before substring`() {
        val members =
            listOf(
                MentionSuggestion(did = "did:plc:me#device1", handle = "me.bsky.social", displayName = "Me"),
                MentionSuggestion(did = "did:plc:me#device2", handle = "me.bsky.social", displayName = "Me"),
                MentionSuggestion(did = "did:plc:blank", handle = "   ", displayName = "Blank Handle"),
                MentionSuggestion(did = "did:plc:invalid", handle = "handle.invalid", displayName = "Invalid Handle"),
                MentionSuggestion(did = "did:plc:invalid2", handle = "@HANDLE.INVALID", displayName = "Invalid Upper"),
                MentionSuggestion(did = "did:plc:raw", handle = "did:plc:raw", displayName = "Raw DID"),
                MentionSuggestion(did = "did:plc:sub", handle = "real-alice.bsky.social", displayName = "Bob"),
                MentionSuggestion(did = "did:plc:dsub", handle = "zoe.bsky.social", displayName = "Malice"),
                MentionSuggestion(did = "did:plc:dpre", handle = "charlie.bsky.social", displayName = "Alice Cooper"),
                MentionSuggestion(did = "did:plc:hpre#dev1", handle = "alice.bsky.social", displayName = null),
                MentionSuggestion(
                    did = "did:plc:hpre#dev2",
                    handle = "alice.bsky.social",
                    displayName = "Alice Smith",
                    avatarUrl = "https://img",
                ),
            )

        // Bare @ returns all 4 eligible distinct non-self members
        val bare = filterAndRankLocalMentions(members, query = "", selfDid = "did:plc:me")
        assertEquals(4, bare.size)
        assertTrue(bare.none { it.did.startsWith("did:plc:me") })
        assertTrue(bare.all { it.isLocalMember })
        val dedupedAlice = bare.single { it.did == "did:plc:hpre" }
        assertEquals("Alice Smith", dedupedAlice.displayName)
        assertEquals("https://img", dedupedAlice.avatarUrl)

        // Query "ALI" ranks: handle prefix -> displayName prefix -> handle substring -> displayName substring
        val ranked = filterAndRankLocalMentions(members, query = "ALI", selfDid = "did:plc:me#other")
        assertEquals(
            listOf(
                "alice.bsky.social",
                "charlie.bsky.social",
                "real-alice.bsky.social",
                "zoe.bsky.social",
            ),
            ranked.map { it.handle },
        )
    }

    @Test
    fun `mergeMentionSuggestions places local first and deduplicates remote by canonical DID`() {
        val local =
            listOf(
                MentionSuggestion(did = "did:plc:alice", handle = "alice.bsky.social", displayName = "Alice", isLocalMember = true),
            )
        val remote =
            listOf(
                MentionSuggestion(did = "did:plc:ALICE", handle = "alice.bsky.social", displayName = "Alice Remote", isLocalMember = false),
                MentionSuggestion(did = "did:plc:alex", handle = "alex.uno", displayName = "Alex", isLocalMember = false),
                MentionSuggestion(did = "did:plc:inv", handle = "handle.invalid", displayName = "Invalid", isLocalMember = false),
                MentionSuggestion(did = "did:plc:empty", handle = "", displayName = "Empty", isLocalMember = false),
            )

        assertNull(normalizeMentionHandle("handle.invalid"))
        assertNull(normalizeMentionHandle("@Handle.Invalid"))

        val merged = mergeMentionSuggestions(local, remote)
        assertEquals(listOf("did:plc:alice", "did:plc:alex"), merged.map { it.did })
        assertTrue(merged[0].isLocalMember)
        assertFalse(merged[1].isLocalMember)
    }

    @Test
    fun `handleMentionKey ignores keys when hidden or on keyUp`() {
        val suggestions = listOf(MentionSuggestion(did = "did:plc:a", handle = "a.bsky.social"))
        val visibleState = MentionSuggestionsState(token = MentionToken("a", 0, 2), suggestions = suggestions)
        var accepted: MentionSuggestion? = null

        assertFalse(
            handleMentionKey(Key.Enter, true, MentionSuggestionsState(), 0, {}, { accepted = it }, {}),
        )
        assertFalse(
            handleMentionKey(Key.Enter, false, visibleState, 0, {}, { accepted = it }, {}),
        )
        assertNull(accepted)
    }

    @Test
    fun `handleMentionKey handles Up Down Enter Tab and Escape when visible`() {
        val suggestions =
            listOf(
                MentionSuggestion(did = "did:plc:a", handle = "a.bsky.social"),
                MentionSuggestion(did = "did:plc:b", handle = "b.bsky.social"),
            )
        val visibleState = MentionSuggestionsState(token = MentionToken("a", 0, 2), suggestions = suggestions)
        var selectedIdx = 0
        var accepted: MentionSuggestion? = null
        var dismissed = false

        assertTrue(handleMentionKey(Key.DirectionDown, true, visibleState, selectedIdx, { selectedIdx = it }, { accepted = it }, {}))
        assertEquals(1, selectedIdx)
        assertTrue(handleMentionKey(Key.Enter, true, visibleState, selectedIdx, { selectedIdx = it }, { accepted = it }, {}))
        assertEquals("b.bsky.social", accepted?.handle)

        assertTrue(handleMentionKey(Key.DirectionUp, true, visibleState, selectedIdx, { selectedIdx = it }, { accepted = it }, {}))
        assertEquals(0, selectedIdx)
        assertTrue(handleMentionKey(Key.Tab, true, visibleState, selectedIdx, { selectedIdx = it }, { accepted = it }, {}))
        assertEquals("a.bsky.social", accepted?.handle)

        assertTrue(handleMentionKey(Key.Escape, true, visibleState, selectedIdx, {}, {}, { dismissed = true }))
        assertTrue(dismissed)
    }
}
