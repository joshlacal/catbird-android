package blue.catbird.services.translation

import android.content.Context
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TranslationServiceTest {

    @Test
    fun `observing untranslated keys allocates zero map entries and clear removes entries`() = runTest {
        val context = mockk<Context>(relaxed = true)
        val service = TranslationService(context = context, languageIdentifierProvider = null)

        // Simulating scrolling past 100 untranslated posts must not allocate singleton map entries
        repeat(100) { idx ->
            val key = "at://did:plc:a/app.bsky.feed.post/$idx"
            assertEquals(TranslationService.TranslationState.Idle, service.currentState(key))
            assertEquals(TranslationService.TranslationState.Idle, service.observeState(key).first())
        }
        assertTrue("Untranslated observations must leave state map empty", service.states.value.isEmpty())

        // Translating with an unsupported language tag transitions state and stores only that key
        val targetKey = "at://did:plc:a/app.bsky.feed.post/target"
        service.translate(key = targetKey, text = "hello", targetLang = "zz", sourceLangHints = listOf("zz"))
        assertEquals(1, service.states.value.size)
        assertTrue(service.currentState(targetKey) is TranslationService.TranslationState.Error)

        // Clearing removes the entry completely
        service.clear(targetKey)
        assertTrue("clear() must evict key from state map", service.states.value.isEmpty())
        assertEquals(TranslationService.TranslationState.Idle, service.currentState(targetKey))
    }
}
