package blue.catbird.feature.search

import blue.catbird.domain.model.TypeaheadProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

enum class DateRangeError { INVALID_SINCE, INVALID_UNTIL, SINCE_AFTER_UNTIL }

/**
 * Since/until date handling for advanced search. Dates are calendar days (YYYY-MM-DD) and are
 * sent to searchPosts as midnight UTC (see SearchQueryParser.buildV2Parameters), matching the
 * official app. Material date pickers report UTC-midnight epoch millis, so conversion is pinned
 * to UTC to avoid off-by-one days west of Greenwich.
 */
object SearchDates {
    fun parse(value: String?): LocalDate? {
        val trimmed = value?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return try {
            LocalDate.parse(trimmed, DateTimeFormatter.ISO_LOCAL_DATE)
        } catch (_: DateTimeParseException) {
            null
        }
    }

    /** Blank fields are allowed; a non-blank field must parse, and since must not be after until. */
    fun validate(
        since: String?,
        until: String?,
    ): DateRangeError? {
        val sinceDate = parse(since)
        val untilDate = parse(until)
        return when {
            !since.isNullOrBlank() && sinceDate == null -> DateRangeError.INVALID_SINCE
            !until.isNullOrBlank() && untilDate == null -> DateRangeError.INVALID_UNTIL
            sinceDate != null && untilDate != null && sinceDate.isAfter(untilDate) -> DateRangeError.SINCE_AFTER_UNTIL
            else -> null
        }
    }

    fun fromPickerMillis(millis: Long): String =
        Instant
            .ofEpochMilli(millis)
            .atOffset(ZoneOffset.UTC)
            .toLocalDate()
            .format(DateTimeFormatter.ISO_LOCAL_DATE)

    fun toPickerMillis(value: String?): Long? = parse(value)?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
}

/**
 * Debounced handle typeahead for author/mention filter rows. Each keystroke cancels the pending
 * lookup, so a slow response for an older prefix can never overwrite newer suggestions.
 */
class HandleTypeaheadController(
    private val scope: CoroutineScope,
    private val fetch: suspend (String) -> List<TypeaheadProfile>,
    private val debounceMillis: Long = DEFAULT_DEBOUNCE_MILLIS,
) {
    private val _suggestions = MutableStateFlow<List<TypeaheadProfile>>(emptyList())
    val suggestions: StateFlow<List<TypeaheadProfile>> = _suggestions.asStateFlow()

    private var job: Job? = null

    fun onQueryChange(raw: String) {
        job?.cancel()
        val query = raw.trim().removePrefix("@")
        if (query.isEmpty()) {
            _suggestions.value = emptyList()
            return
        }
        job =
            scope.launch {
                delay(debounceMillis)
                // Network failure degrades to manual entry: no suggestions, no error.
                val result =
                    try {
                        fetch(query)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                _suggestions.value = result
            }
    }

    fun clear() {
        job?.cancel()
        _suggestions.value = emptyList()
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MILLIS = 250L
    }
}
