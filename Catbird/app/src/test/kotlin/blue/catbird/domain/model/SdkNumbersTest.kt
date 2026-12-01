package blue.catbird.domain.model

import blue.catbird.petrel.generated.AppBskyEmbedDefsAspectRatio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SdkNumbersTest {
    @Test
    fun wideCountsStayWithinThePresentationRange() {
        assertEquals(5, 5L.toDisplayCount())
        assertEquals(0, Long.MIN_VALUE.toDisplayCount())
        assertEquals(Int.MAX_VALUE, Long.MAX_VALUE.toDisplayCount())
        assertEquals(Int.MAX_VALUE, Int.MAX_VALUE.adjustDisplayCount(1))
        assertEquals(0, 0.adjustDisplayCount(-1))
    }

    @Test
    fun mediaDimensionsOnlyAcceptPositiveAndroidDimensions() {
        assertEquals(1280 to 720, AppBskyEmbedDefsAspectRatio(1280, 720).pixelDimensions())
        assertNull(AppBskyEmbedDefsAspectRatio(0, 20).pixelDimensions())
        assertNull(AppBskyEmbedDefsAspectRatio(20, 2_147_483_648L).pixelDimensions())
    }
}
