package blue.catbird.feature.onboarding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class OnboardingInterestCatalogTest {
    @Test
    fun `default onboarding interest categories match all 24 canonical Bluesky tags`() {
        val ids = DEFAULT_INTEREST_CATEGORIES.map { it.id }
        val expectedIds =
            listOf(
                "animals",
                "art",
                "books",
                "comedy",
                "comics",
                "culture",
                "dev",
                "education",
                "finance",
                "food",
                "gaming",
                "journalism",
                "movies",
                "music",
                "nature",
                "news",
                "pets",
                "photography",
                "politics",
                "science",
                "sports",
                "tech",
                "tv",
                "writers",
            )
        assertEquals(expectedIds, ids)
        assertFalse("travel" in ids)
    }
}
