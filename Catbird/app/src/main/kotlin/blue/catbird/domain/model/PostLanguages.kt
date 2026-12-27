package blue.catbird.domain.model

import java.util.IllformedLocaleException
import java.util.Locale

internal const val MAX_POST_LANGUAGES = 3

/** Keep preference order (including region/script subtags), repairing older comma-joined snapshots. */
internal fun postLanguageTags(codes: List<String>): List<String> =
    codes
        .flatMap { it.split(',') }
        .mapNotNull { code ->
            try {
                Locale
                    .Builder()
                    .setLanguageTag(code.trim())
                    .build()
                    .takeIf { it.language.isNotEmpty() }
                    ?.toLanguageTag()
            } catch (_: IllformedLocaleException) {
                null
            }
        }.distinct()
        .take(MAX_POST_LANGUAGES)
