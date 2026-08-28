package blue.catbird.services.moderation

import blue.catbird.domain.model.ContentVisibility
import blue.catbird.domain.model.Label
import blue.catbird.domain.model.LabelPreferences
import blue.catbird.domain.model.LabelVisibility
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ContentFilterServiceTest {

    private lateinit var service: ContentFilterService

    @Before
    fun setUp() {
        service = ContentFilterService()
    }

    // --- shouldHidePost ---

    @Test
    fun `shouldHidePost returns Show for empty labels`() {
        val result = service.shouldHidePost(emptyList(), LabelPreferences.DEFAULT)
        assertEquals(ContentVisibility.Show, result)
    }

    @Test
    fun `shouldHidePost returns Show when all labels are negated`() {
        val labels = listOf(label("porn", neg = true))
        val result = service.shouldHidePost(labels, LabelPreferences.DEFAULT)
        assertEquals(ContentVisibility.Show, result)
    }

    @Test
    fun `shouldHidePost returns Hide for porn label with defaults`() {
        val labels = listOf(label("porn"))
        val result = service.shouldHidePost(labels, LabelPreferences.DEFAULT)
        assertEquals(ContentVisibility.Hide, result)
    }

    @Test
    fun `shouldHidePost returns Hide for nsfl label with defaults`() {
        val labels = listOf(label("nsfl"))
        val result = service.shouldHidePost(labels, LabelPreferences.DEFAULT)
        assertEquals(ContentVisibility.Hide, result)
    }

    @Test
    fun `shouldHidePost returns Hide for gore label with defaults`() {
        val labels = listOf(label("gore"))
        val result = service.shouldHidePost(labels, LabelPreferences.DEFAULT)
        assertEquals(ContentVisibility.Hide, result)
    }

    @Test
    fun `shouldHidePost returns Warn for sexual label with defaults`() {
        val labels = listOf(label("sexual"))
        val result = service.shouldHidePost(labels, LabelPreferences.DEFAULT)
        assertTrue(result is ContentVisibility.Warn)
        assertEquals("Sexually Suggestive", (result as ContentVisibility.Warn).message)
    }

    @Test
    fun `shouldHidePost returns Warn for nudity label with defaults`() {
        val labels = listOf(label("nudity"))
        val result = service.shouldHidePost(labels, LabelPreferences.DEFAULT)
        assertTrue(result is ContentVisibility.Warn)
    }

    @Test
    fun `shouldHidePost returns Warn for graphic-media label with defaults`() {
        val labels = listOf(label("graphic-media"))
        val result = service.shouldHidePost(labels, LabelPreferences.DEFAULT)
        assertTrue(result is ContentVisibility.Warn)
        assertEquals("Graphic Media", (result as ContentVisibility.Warn).message)
    }

    @Test
    fun `shouldHidePost returns Show for no-promote label with defaults`() {
        val labels = listOf(label("!no-promote"))
        val result = service.shouldHidePost(labels, LabelPreferences.DEFAULT)
        assertEquals(ContentVisibility.Show, result)
    }

    @Test
    fun `shouldHidePost returns Hide when any label is HIDE`() {
        val labels = listOf(label("sexual"), label("porn"))
        val result = service.shouldHidePost(labels, LabelPreferences.DEFAULT)
        assertEquals(ContentVisibility.Hide, result)
    }

    @Test
    fun `shouldHidePost respects custom preferences to show porn`() {
        val prefs = LabelPreferences(mapOf("porn" to LabelVisibility.SHOW))
        val labels = listOf(label("porn"))
        val result = service.shouldHidePost(labels, prefs)
        assertEquals(ContentVisibility.Show, result)
    }

    @Test
    fun `shouldHidePost respects custom preferences to hide sexual`() {
        val prefs = LabelPreferences(mapOf("sexual" to LabelVisibility.HIDE))
        val labels = listOf(label("sexual"))
        val result = service.shouldHidePost(labels, prefs)
        assertEquals(ContentVisibility.Hide, result)
    }

    @Test
    fun `shouldHidePost returns Hide for hide system label`() {
        val labels = listOf(label("!hide"))
        val result = service.shouldHidePost(labels, LabelPreferences.DEFAULT)
        assertEquals(ContentVisibility.Hide, result)
    }

    @Test
    fun `shouldHidePost returns Warn for warn system label`() {
        val labels = listOf(label("!warn"))
        val result = service.shouldHidePost(labels, LabelPreferences.DEFAULT)
        assertTrue(result is ContentVisibility.Warn)
    }

    @Test
    fun `shouldHidePost returns Hide for dmca-violation with defaults`() {
        val labels = listOf(label("dmca-violation"))
        val result = service.shouldHidePost(labels, LabelPreferences.DEFAULT)
        assertEquals(ContentVisibility.Hide, result)
    }

    @Test
    fun `shouldHidePost returns Hide for doxxing with defaults`() {
        val labels = listOf(label("doxxing"))
        val result = service.shouldHidePost(labels, LabelPreferences.DEFAULT)
        assertEquals(ContentVisibility.Hide, result)
    }

    @Test
    fun `shouldHidePost uses Warn for unknown labels`() {
        val labels = listOf(label("custom-label"))
        val result = service.shouldHidePost(labels, LabelPreferences.DEFAULT)
        assertTrue(result is ContentVisibility.Warn)
        assertEquals("Content Warning", (result as ContentVisibility.Warn).message)
    }

    // --- shouldBlurMedia ---

    @Test
    fun `shouldBlurMedia returns false for empty labels`() {
        assertFalse(service.shouldBlurMedia(emptyList(), LabelPreferences.DEFAULT))
    }

    @Test
    fun `shouldBlurMedia returns true for porn label`() {
        val labels = listOf(label("porn"))
        assertTrue(service.shouldBlurMedia(labels, LabelPreferences.DEFAULT))
    }

    @Test
    fun `shouldBlurMedia returns true for sexual label`() {
        val labels = listOf(label("sexual"))
        assertTrue(service.shouldBlurMedia(labels, LabelPreferences.DEFAULT))
    }

    @Test
    fun `shouldBlurMedia returns true for nudity label`() {
        val labels = listOf(label("nudity"))
        assertTrue(service.shouldBlurMedia(labels, LabelPreferences.DEFAULT))
    }

    @Test
    fun `shouldBlurMedia returns true for gore label`() {
        val labels = listOf(label("gore"))
        assertTrue(service.shouldBlurMedia(labels, LabelPreferences.DEFAULT))
    }

    @Test
    fun `shouldBlurMedia returns true for graphic-media label`() {
        val labels = listOf(label("graphic-media"))
        assertTrue(service.shouldBlurMedia(labels, LabelPreferences.DEFAULT))
    }

    @Test
    fun `shouldBlurMedia returns false for non-media labels`() {
        val labels = listOf(label("!warn"))
        assertFalse(service.shouldBlurMedia(labels, LabelPreferences.DEFAULT))
    }

    @Test
    fun `shouldBlurMedia returns false when label is set to SHOW`() {
        val prefs = LabelPreferences(mapOf("porn" to LabelVisibility.SHOW))
        val labels = listOf(label("porn"))
        assertFalse(service.shouldBlurMedia(labels, prefs))
    }

    @Test
    fun `shouldBlurMedia returns false for negated labels`() {
        val labels = listOf(label("porn", neg = true))
        assertFalse(service.shouldBlurMedia(labels, LabelPreferences.DEFAULT))
    }

    // --- getWarningMessage ---

    @Test
    fun `getWarningMessage returns null for empty labels`() {
        assertNull(service.getWarningMessage(emptyList()))
    }

    @Test
    fun `getWarningMessage returns null for negated labels`() {
        val labels = listOf(label("porn", neg = true))
        assertNull(service.getWarningMessage(labels))
    }

    @Test
    fun `getWarningMessage returns message for single label`() {
        val labels = listOf(label("porn"))
        assertEquals("Adult Content (Pornography)", service.getWarningMessage(labels))
    }

    @Test
    fun `getWarningMessage returns combined messages for multiple labels`() {
        val labels = listOf(label("porn"), label("gore"))
        val message = service.getWarningMessage(labels)!!
        assertTrue(message.contains("Adult Content (Pornography)"))
        assertTrue(message.contains("Graphic Violence (Gore)"))
    }

    @Test
    fun `getWarningMessage returns null for unknown labels`() {
        val labels = listOf(label("unknown-label"))
        assertNull(service.getWarningMessage(labels))
    }

    @Test
    fun `getWarningMessage returns spoiler for spoiler label`() {
        val labels = listOf(label("spoiler"))
        assertEquals("Spoiler", service.getWarningMessage(labels))
    }

    // --- Helpers ---

    private fun label(value: String, neg: Boolean? = null) = Label(
        value = value,
        src = "did:plc:test-labeler",
        uri = "at://did:plc:test/app.bsky.feed.post/test123",
        cts = "2024-01-01T00:00:00.000Z",
        neg = neg
    )
}
