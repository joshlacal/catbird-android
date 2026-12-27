package blue.catbird.feature.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import blue.catbird.R
import java.util.Locale

@Composable
fun DetectedLanguagesBanner(
    languageCodes: List<String>,
    currentLangFilter: String?,
    onSelectLanguage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (languageCodes.isEmpty()) return
    if (currentLangFilter != null && languageCodes.contains(currentLangFilter)) return
    val displayLocale = LocalConfiguration.current.locales[0]
    Card(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
            ),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
        ) {
            Text(
                text = stringResource(R.string.search_are_you_searching_for_posts_in),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                languageCodes.forEach { code ->
                    val displayName =
                        Locale
                            .forLanguageTag(code)
                            .getDisplayLanguage(displayLocale)
                            .ifBlank { code }
                            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(displayLocale) else it.toString() }
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier =
                            Modifier
                                .clickable { onSelectLanguage(code) }
                                .padding(vertical = 4.dp, horizontal = 6.dp),
                    )
                }
            }
        }
    }
}
