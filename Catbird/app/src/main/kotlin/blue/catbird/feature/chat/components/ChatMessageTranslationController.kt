package blue.catbird.feature.chat.components

import blue.catbird.services.translation.TranslationService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 * Shared message translation delegate for Bluesky DM and encrypted MLS ViewModels.
 * Namespaces translation keys by protocol and conversation ID and runs on-device ML Kit
 * translation with automatic language detection (`sourceLangHints = emptyList()`).
 */
internal class ChatMessageTranslationController(
    private val keyPrefix: String,
    private val conversationId: String,
    private val translationService: TranslationService?,
    private val scope: CoroutineScope,
) {
    private fun translationKey(messageId: String): String = "$keyPrefix:$conversationId:$messageId"

    fun observe(messageId: String): Flow<TranslationService.TranslationState> =
        translationService?.observeState(translationKey(messageId))
            ?: flowOf(TranslationService.TranslationState.Idle)

    fun translate(
        messageId: String,
        text: String,
    ) {
        val service = translationService
        if (text.isBlank() || service == null) return
        scope.launch {
            service.translate(
                key = translationKey(messageId),
                text = text,
                sourceLangHints = emptyList(),
            )
        }
    }

    fun clear(messageId: String) {
        translationService?.clear(translationKey(messageId))
    }
}
