package blue.catbird.services.translation

import android.content.Context
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.composer.LanguageIdentifierProvider
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TranslationServiceTest {
    @Test
    fun `observing untranslated keys allocates zero map entries and clear removes entries`() =
        runTest {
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

    @Test
    fun `default translation target is the primary language setting`() {
        val settings = mockk<SettingsRepository> { every { primaryLanguage } returns "es" }
        val service =
            TranslationService(
                context = mockk(relaxed = true),
                languageIdentifierProvider = null,
                settingsRepository = settings,
            )
        assertTrue(service.googleTranslateUrl("hello").contains("&tl=es&"))

        every { settings.primaryLanguage } returns "ja"
        assertTrue("target follows later setting changes", service.googleTranslateUrl("hi").contains("&tl=ja&"))
        assertTrue("explicit target wins", service.googleTranslateUrl("hi", targetLang = "fr").contains("&tl=fr&"))
    }

    @Test
    fun `cancelling in-flight translation removes Loading state without writing Error`() =
        runTest {
            val gate = CompletableDeferred<Pair<String, Float>?>()
            val identifier =
                mockk<LanguageIdentifierProvider> {
                    coEvery { identifyLanguage(any()) } coAnswers { gate.await() }
                }
            val service =
                TranslationService(
                    context = mockk(relaxed = true),
                    languageIdentifierProvider = identifier,
                )

            val job =
                launch {
                    service.translate(key = "msg-1", text = "Hello", targetLang = "en")
                }
            advanceUntilIdle()
            assertEquals(TranslationService.TranslationState.Loading, service.currentState("msg-1"))

            job.cancel()
            advanceUntilIdle()

            assertTrue("Cancelled translation must not leave entries", service.states.value.isEmpty())
            assertEquals(TranslationService.TranslationState.Idle, service.currentState("msg-1"))
        }

    @Test
    fun `late completion after clear does not re-insert entry`() =
        runTest {
            val gate = CompletableDeferred<Pair<String, Float>?>()
            val identifier =
                mockk<LanguageIdentifierProvider> {
                    coEvery { identifyLanguage(any()) } coAnswers {
                        withContext(NonCancellable) { gate.await() }
                    }
                }
            val service =
                TranslationService(
                    context = mockk(relaxed = true),
                    languageIdentifierProvider = identifier,
                )

            val job =
                launch {
                    service.translate(key = "msg-1", text = "Hello", targetLang = "en")
                }
            advanceUntilIdle()
            assertEquals(TranslationService.TranslationState.Loading, service.currentState("msg-1"))

            service.clear("msg-1")
            assertTrue(service.states.value.isEmpty())

            gate.complete("en" to 1.0f)
            job.join()

            assertTrue("Late completion after clear must not re-insert entry", service.states.value.isEmpty())
            assertEquals(TranslationService.TranslationState.Idle, service.currentState("msg-1"))
        }

    @Test
    fun `clearAll removes entries and ignores in-flight completions`() =
        runTest {
            val gate = CompletableDeferred<Pair<String, Float>?>()
            val identifier =
                mockk<LanguageIdentifierProvider> {
                    coEvery { identifyLanguage(any()) } coAnswers {
                        withContext(NonCancellable) { gate.await() }
                    }
                }
            val service =
                TranslationService(
                    context = mockk(relaxed = true),
                    languageIdentifierProvider = identifier,
                )

            service.translate(key = "done", text = "hello", targetLang = "en", sourceLangHints = listOf("en"))
            val inFlight =
                launch {
                    service.translate(key = "pending", text = "world", targetLang = "en")
                }
            advanceUntilIdle()
            assertEquals(2, service.states.value.size)

            service.clearAll()
            assertTrue(service.states.value.isEmpty())

            gate.complete("en" to 1.0f)
            inFlight.join()

            assertTrue(service.states.value.isEmpty())
        }

    @Test
    fun `googleTranslateUrl encodes multi-word and non-ASCII post text`() {
        val service =
            TranslationService(
                context = mockk(relaxed = true),
                languageIdentifierProvider = null,
            )

        val url = service.googleTranslateUrl("こんにちは 世界! a&b=c?", targetLang = "en")
        val expectedEncoded = "%E3%81%93%E3%82%93%E3%81%AB%E3%81%A1%E3%81%AF+%E4%B8%96%E7%95%8C%21+a%26b%3Dc%3F"
        assertEquals(
            "https://translate.google.com/?sl=auto&tl=en&text=$expectedEncoded&op=translate",
            url,
        )
    }
}
