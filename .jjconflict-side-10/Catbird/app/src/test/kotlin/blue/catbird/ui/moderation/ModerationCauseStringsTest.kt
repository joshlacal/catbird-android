package blue.catbird.ui.moderation

import blue.catbird.services.moderation.BSKY_MODERATION_DID
import blue.catbird.services.moderation.GlobalLabels
import blue.catbird.data.prefs.model.LabelPreference
import blue.catbird.services.moderation.LabelTarget
import blue.catbird.services.moderation.LabelerView
import blue.catbird.services.moderation.ModerationCause
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModerationCauseStringsTest {

    private fun sampleLabelerView(
        did: String = "did:plc:lab",
        handle: String = "mod.example",
        displayName: String = "Example Labeler"
    ) = LabelerView(
        uri = "at://$did/app.bsky.labeler.service/self",
        did = did,
        handle = handle,
        displayName = displayName,
        description = "Test labeler",
        avatarUrl = null,
        likeCount = 10,
        likeUri = null,
        labelValues = listOf("sexual"),
        definitions = emptyList(),
        reasonTypes = null,
        subjectTypes = null,
        subjectCollections = null,
        isAppLabeler = did == BSKY_MODERATION_DID,
        isRegionallyMandated = false
    )

    @Test
    fun `sexual label describes as Adult Content with labeler source`() {
        val cause = ModerationCause.Label(
            label = "sexual",
            labelerDid = "did:plc:lab",
            def = GlobalLabels.DEFS.getValue("sexual"),
            setting = LabelPreference.WARN,
            target = LabelTarget.CONTENT,
            priority = 7
        )
        val d = ModerationCauseStrings.describe(
            cause = cause,
            labelers = listOf(sampleLabelerView(did = "did:plc:lab", handle = "mod.example")),
            currentDid = "did:me"
        )
        assertEquals("Adult Content", d.name)
        assertEquals("@mod.example", d.source)
        assertFalse(d.isSubjectAccount)
    }

    @Test
    fun `account targeted label appends Account suffix`() {
        val cause = ModerationCause.Label(
            label = "porn",
            labelerDid = BSKY_MODERATION_DID,
            def = GlobalLabels.DEFS.getValue("porn"),
            setting = LabelPreference.HIDE,
            target = LabelTarget.ACCOUNT,
            priority = 5
        )
        val d = ModerationCauseStrings.describe(
            cause = cause,
            labelers = emptyList(),
            currentDid = "did:me"
        )
        assertEquals("Adult Content (Account)", d.name)
        assertEquals("@bsky.app", d.source)
        assertTrue(d.isSubjectAccount)
    }

    @Test
    fun `muted word describes accurately`() {
        val cause = ModerationCause.MutedWord("crypto")
        val d = ModerationCauseStrings.describe(cause)
        assertEquals("Post Hidden by Muted Word", d.name)
        assertTrue(d.description.contains("crypto"))
        assertFalse(d.isSubjectAccount)
    }

    @Test
    fun `blocking describes as user blocked`() {
        val cause = ModerationCause.Blocking("at://did:me/app.bsky.graph.block/123")
        val d = ModerationCauseStrings.describe(cause)
        assertEquals("User Blocked", d.name)
        assertTrue(d.isSubjectAccount)
    }
}
