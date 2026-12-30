package blue.catbird.feature.composer

import com.google.mlkit.nl.languageid.LanguageIdentification
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

interface LanguageIdentifierProvider {
    suspend fun identifyLanguage(text: String): Pair<String, Float>?
}

@Singleton
class MlKitLanguageIdentifierProvider
    @Inject
    constructor() : LanguageIdentifierProvider {
        private val client by lazy { LanguageIdentification.getClient() }

        override suspend fun identifyLanguage(text: String): Pair<String, Float>? =
            suspendCancellableCoroutine { cont ->
                client
                    .identifyPossibleLanguages(text)
                    .addOnSuccessListener { identified ->
                        if (!cont.isActive) return@addOnSuccessListener
                        val top = identified.maxByOrNull { it.confidence }
                        if (top != null) {
                            cont.resume(Pair(top.languageTag, top.confidence))
                        } else {
                            cont.resume(null)
                        }
                    }.addOnFailureListener {
                        if (!cont.isActive) return@addOnFailureListener
                        cont.resume(null)
                    }
            }
    }

class LanguageSuggester
    @Inject
    constructor(
        private val identifier: LanguageIdentifierProvider,
    ) {
        data class Suggestion(
            val languageCode: String,
            val confidence: Float,
        )

        /**
         * Debounced detection; returns null when text < 10 chars, confidence < threshold,
         * or already selected.
         */
        suspend fun suggest(
            text: String,
            currentLanguages: List<String>,
            deviceLocales: List<String>,
        ): Suggestion? {
            if (text.length < 10) return null
            val result = identifier.identifyLanguage(text) ?: return null
            val (code, confidence) = result
            if (code == "und" || currentLanguages.contains(code)) return null

            val threshold = if (deviceLocales.contains(code)) DEVICE_LOCALE_ACCEPTANCE else ACCEPTANCE
            if (confidence >= threshold) {
                return Suggestion(languageCode = code, confidence = confidence)
            }
            return null
        }

        companion object {
            const val ACCEPTANCE = 0.9f
            const val DEVICE_LOCALE_ACCEPTANCE = 0.6f
        }
    }
