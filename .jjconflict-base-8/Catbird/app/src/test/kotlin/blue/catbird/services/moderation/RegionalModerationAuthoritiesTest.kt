package blue.catbird.services.moderation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RegionalModerationAuthoritiesTest {

    @Test
    fun `germany gets EU and DE labelers`() {
        val labelers = RegionalModerationAuthorities.forCountry("DE")
        assertEquals(
            listOf(RegionalModerationAuthorities.EU_LABELER, RegionalModerationAuthorities.DE_LABELER),
            labelers
        )
    }

    @Test
    fun `spain gets EU and ES labelers`() {
        val labelers = RegionalModerationAuthorities.forCountry("ES")
        assertEquals(
            listOf(RegionalModerationAuthorities.EU_LABELER, RegionalModerationAuthorities.ES_LABELER),
            labelers
        )
    }

    @Test
    fun `brazil gets BR labeler`() {
        val labelers = RegionalModerationAuthorities.forCountry("BR")
        assertEquals(listOf(RegionalModerationAuthorities.BR_LABELER), labelers)
    }

    @Test
    fun `france gets EU labeler only`() {
        val labelers = RegionalModerationAuthorities.forCountry("FR")
        assertEquals(listOf(RegionalModerationAuthorities.EU_LABELER), labelers)
    }

    @Test
    fun `united states gets no regional labeler`() {
        val labelers = RegionalModerationAuthorities.forCountry("US")
        assertTrue(labelers.isEmpty())
    }

    @Test
    fun `isNonConfigurable checks BSKY and regional labelers`() {
        assertTrue(RegionalModerationAuthorities.isNonConfigurable(BSKY_MODERATION_DID))
        assertTrue(RegionalModerationAuthorities.isNonConfigurable(RegionalModerationAuthorities.DE_LABELER))
        assertFalse(RegionalModerationAuthorities.isNonConfigurable("did:plc:customlabeler"))
    }
}
