package blue.catbird.feature.chat.components

import android.content.Context
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.composer.LanguageIdentifierProvider
import blue.catbird.services.translation.TranslationService
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatMessageTranslationControllerTest {
    private fun createService(
        languageIdentifierProvider: LanguageIdentifierProvider? = null,
        targetLang: String = "en",
    ): TranslationService {
        val settings = mockk<SettingsRepository> { every { primaryLanguage } returns targetLang }
        return TranslationService(
            context = mockk<Context>(relaxed = true),
            languageIdentifierProvider = languageIdentifierProvider,
            settingsRepository = settings,
        )
    }

    @Test
    fun `two controllers sharing a service stay isolated for the same IDs and dispose clears entries`() =
        runTest {
            val service = createService()
            val firstController =
                ChatMessageTranslationController(
                    keyPrefix = "bsky_dm",
                    accountDid = "did:plc:alice",
                    conversationId = "convo-1",
                    translationService = service,
                    scope = this,
                )

            firstController.translate("msg-1", "Hello there")
            advanceUntilIdle()
            assertEquals(
                TranslationService.TranslationState.Success("Hello there", "en"),
                firstController.observe("msg-1").first(),
            )
            assertEquals(1, service.states.value.size)

            // A second controller for the exact same IDs sharing the singleton service starts Idle.
            val secondController =
                ChatMessageTranslationController(
                    keyPrefix = "bsky_dm",
                    accountDid = "did:plc:alice",
                    conversationId = "convo-1",
                    translationService = service,
                    scope = this,
                )
            assertEquals(
                TranslationService.TranslationState.Idle,
                secondController.observe("msg-1").first(),
            )

            // Disposing the first controller removes its entries from the shared service.
            firstController.dispose()
            assertTrue("Disposing controller must clear singleton entries", service.states.value.isEmpty())
            assertEquals(
                TranslationService.TranslationState.Idle,
                secondController.observe("msg-1").first(),
            )
        }

    @Test
    fun `controllers for different accounts sharing a service are isolated and dispose independently`() =
        runTest {
            val service = createService()
            val aliceController =
                ChatMessageTranslationController(
                    keyPrefix = "mls_dm",
                    accountDid = "did:plc:alice",
                    conversationId = "group-1",
                    translationService = service,
                    scope = this,
                )
            val bobController =
                ChatMessageTranslationController(
                    keyPrefix = "mls_dm",
                    accountDid = "did:plc:bob",
                    conversationId = "group-1",
                    translationService = service,
                    scope = this,
                )

            aliceController.translate("msg-1", "Alice secret")
            advanceUntilIdle()
            assertEquals(
                TranslationService.TranslationState.Success("Alice secret", "en"),
                aliceController.observe("msg-1").first(),
            )
            assertEquals(
                TranslationService.TranslationState.Idle,
                bobController.observe("msg-1").first(),
            )

            bobController.translate("msg-1", "Bob message")
            advanceUntilIdle()
            assertEquals(
                TranslationService.TranslationState.Success("Bob message", "en"),
                bobController.observe("msg-1").first(),
            )

            aliceController.dispose()
            assertEquals(1, service.states.value.size)
            assertEquals(
                TranslationService.TranslationState.Success("Bob message", "en"),
                bobController.observe("msg-1").first(),
            )

            bobController.dispose()
            assertTrue(service.states.value.isEmpty())
        }

    @Test
    fun `late completion following dispose does not re-insert state or affect a new controller`() =
        runTest {
            val gate = CompletableDeferred<Pair<String, Float>?>()
            val identifier =
                mockk<LanguageIdentifierProvider> {
                    coEvery { identifyLanguage(any()) } coAnswers {
                        withContext(NonCancellable) { gate.await() }
                    }
                }
            val service = createService(languageIdentifierProvider = identifier)
            val firstController =
                ChatMessageTranslationController(
                    keyPrefix = "bsky_dm",
                    accountDid = "did:plc:alice",
                    conversationId = "convo-1",
                    translationService = service,
                    scope = this,
                )

            firstController.translate("msg-1", "Private DM")
            advanceUntilIdle()
            assertEquals(
                TranslationService.TranslationState.Loading,
                firstController.observe("msg-1").first(),
            )

            firstController.dispose()
            assertTrue("dispose() must immediately clear in-flight entry", service.states.value.isEmpty())

            val secondController =
                ChatMessageTranslationController(
                    keyPrefix = "bsky_dm",
                    accountDid = "did:plc:alice",
                    conversationId = "convo-1",
                    translationService = service,
                    scope = this,
                )

            // Simulate the in-flight translation completing late after cleanup.
            gate.complete("en" to 1.0f)
            advanceUntilIdle()

            assertTrue(
                "Late completion after dispose must not re-insert entry",
                service.states.value.isEmpty(),
            )
            assertEquals(
                TranslationService.TranslationState.Idle,
                firstController.observe("msg-1").first(),
            )
            assertEquals(
                TranslationService.TranslationState.Idle,
                secondController.observe("msg-1").first(),
            )
        }

    @Test
    fun `clear cancels in-flight translation and ignores late completion`() =
        runTest {
            val gate = CompletableDeferred<Pair<String, Float>?>()
            val identifier =
                mockk<LanguageIdentifierProvider> {
                    coEvery { identifyLanguage(any()) } coAnswers { gate.await() }
                }
            val service = createService(languageIdentifierProvider = identifier)
            val controller =
                ChatMessageTranslationController(
                    keyPrefix = "mls_dm",
                    accountDid = "did:plc:alice",
                    conversationId = "group-1",
                    translationService = service,
                    scope = this,
                )

            controller.translate("msg-1", "Private MLS message")
            advanceUntilIdle()
            assertEquals(
                TranslationService.TranslationState.Loading,
                controller.observe("msg-1").first(),
            )

            controller.clear("msg-1")
            gate.complete("en" to 1.0f)
            advanceUntilIdle()

            assertTrue(service.states.value.isEmpty())
            assertEquals(
                TranslationService.TranslationState.Idle,
                controller.observe("msg-1").first(),
            )
        }

    @Test
    fun `translate after dispose is ignored`() =
        runTest {
            val service = createService()
            val controller =
                ChatMessageTranslationController(
                    keyPrefix = "bsky_dm",
                    accountDid = "did:plc:alice",
                    conversationId = "convo-1",
                    translationService = service,
                    scope = this,
                )

            controller.dispose()
            controller.translate("msg-1", "Should not translate")
            advanceUntilIdle()

            assertTrue(service.states.value.isEmpty())
            assertEquals(
                TranslationService.TranslationState.Idle,
                controller.observe("msg-1").first(),
            )
        }
}
