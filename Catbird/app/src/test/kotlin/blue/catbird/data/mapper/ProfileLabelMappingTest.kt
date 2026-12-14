package blue.catbird.data.mapper

import blue.catbird.petrel.core.types.ATProtocolDate
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.core.types.URI
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewDetailed
import blue.catbird.petrel.generated.ComAtprotoLabelDefsLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileLabelMappingTest {
    @Test
    fun toDomainPreservesRichAtprotoLabelsIncludingSrcExpAndNeg() {
        val positive =
            ComAtprotoLabelDefsLabel(
                src = DID.parse("did:web:intel.catbird.blue"),
                uri = URI.parse("did:plc:expostoo"),
                `val` = "automated-funnel",
                cts = ATProtocolDate("2026-12-13T12:00:00Z"),
                exp = ATProtocolDate("2026-12-27T12:00:00Z"),
            )
        val negated =
            ComAtprotoLabelDefsLabel(
                src = DID.parse("did:web:intel.catbird.blue"),
                uri = URI.parse("did:plc:expostoo"),
                `val` = "automated-funnel",
                neg = true,
                cts = ATProtocolDate("2026-12-13T13:00:00Z"),
            )
        val detailed =
            AppBskyActorDefsProfileViewDetailed(
                did = DID.parse("did:plc:expostoo"),
                handle = Handle("expostoo.bsky.social"),
                labels = listOf(positive, negated),
            )

        val domain = detailed.toDomain()

        assertEquals(2, domain.labelValues.size)
        assertEquals("automated-funnel", domain.labelValues[0].value)
        assertEquals("did:web:intel.catbird.blue", domain.labelValues[0].src)
        assertEquals("did:plc:expostoo", domain.labelValues[0].uri)
        assertEquals("2026-12-27T12:00:00Z", domain.labelValues[0].exp)
        assertFalse(domain.labelValues[0].neg)
        assertTrue(domain.labelValues[1].neg)
    }
}
