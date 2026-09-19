package blue.catbird.services.translation

import android.content.Context
import blue.catbird.feature.composer.LanguageIdentifierProvider
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import timber.log.Timber
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TranslationService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val languageIdentifierProvider: LanguageIdentifierProvider? = null,
) {
    sealed interface TranslationState {
        data object Idle : TranslationState
        data object Loading : TranslationState
        data class Success(val translatedText: String, val sourceLang: String) : TranslationState
        data class Error(val message: String) : TranslationState
    }

    private val states = ConcurrentHashMap<String, MutableStateFlow<TranslationState>>()
    private val translators = ConcurrentHashMap<String, Translator>()

    fun stateFor(key: String): StateFlow<TranslationState> {
        return states.getOrPut(key) { MutableStateFlow(TranslationState.Idle) }.asStateFlow()
    }

    suspend fun translate(
        key: String,
        text: String,
        targetLang: String = Locale.getDefault().language.ifBlank { "en" },
        sourceLangHints: List<String> = emptyList(),
    ) {
        val stateFlow = states.getOrPut(key) { MutableStateFlow(TranslationState.Idle) }
        stateFlow.value = TranslationState.Loading

        try {
            val sourceLang = resolveSourceLang(text, sourceLangHints)
            val mlKitSource = TranslateLanguage.fromLanguageTag(sourceLang)
            val mlKitTarget = TranslateLanguage.fromLanguageTag(targetLang)

            if (mlKitSource == null || mlKitTarget == null) {
                stateFlow.value = TranslationState.Error("Language not supported for on-device translation")
                return
            }

            if (mlKitSource == mlKitTarget) {
                stateFlow.value = TranslationState.Success(translatedText = text, sourceLang = sourceLang)
                return
            }

            val translatorKey = "$mlKitSource->$mlKitTarget"
            val translator = translators.getOrPut(translatorKey) {
                val options = TranslatorOptions.Builder()
                    .setSourceLanguage(mlKitSource)
                    .setTargetLanguage(mlKitTarget)
                    .build()
                Translation.getClient(options)
            }

            val conditions = DownloadConditions.Builder().build()
            translator.downloadModelIfNeeded(conditions).awaitTask()

            val translated = translator.translate(text).awaitTask()
            stateFlow.value = TranslationState.Success(translatedText = translated, sourceLang = sourceLang)
        } catch (e: Exception) {
            Timber.e(e, "Translation failed for key $key")
            stateFlow.value = TranslationState.Error(e.message ?: "Translation failed")
        }
    }

    fun clear(key: String) {
        states[key]?.value = TranslationState.Idle
    }

    fun googleTranslateUrl(
        text: String,
        targetLang: String = Locale.getDefault().language.ifBlank { "en" }
    ): String {
        val encoded = try {
            URLEncoder.encode(text, "UTF-8")
        } catch (e: Exception) {
            text
        }
        return "https://translate.google.com/?sl=auto&tl=$targetLang&text=$encoded&op=translate"
    }

    private suspend fun resolveSourceLang(text: String, hints: List<String>): String {
        val hint = hints.firstOrNull { it.isNotBlank() }
        if (hint != null) {
            val normalized = hint.take(2).lowercase()
            if (TranslateLanguage.fromLanguageTag(normalized) != null) {
                return normalized
            }
        }
        if (languageIdentifierProvider != null) {
            try {
                val detected = languageIdentifierProvider.identifyLanguage(text)?.first
                if (!detected.isNullOrBlank() && detected != "und") {
                    val normalized = detected.take(2).lowercase()
                    if (TranslateLanguage.fromLanguageTag(normalized) != null) {
                        return normalized
                    }
                }
            } catch (e: Exception) {
                Timber.w(e, "Language identification failed")
            }
        }
        return "en"
    }

    private suspend fun <T> Task<T>.awaitTask(): T =
        suspendCancellableCoroutine { cont ->
            addOnSuccessListener { result -> cont.resumeWith(Result.success(result)) }
            addOnFailureListener { error -> cont.resumeWith(Result.failure(error)) }
            addOnCanceledListener { cont.cancel() }
        }
}
