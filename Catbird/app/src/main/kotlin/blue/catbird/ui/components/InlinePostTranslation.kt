package blue.catbird.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.domain.model.FeedPost
import blue.catbird.domain.model.LabelValue
import blue.catbird.domain.model.toDomainModel
import blue.catbird.petrel.generated.AppBskyFeedDefsPostView
import blue.catbird.services.translation.TranslationService

internal const val NO_UNAUTHENTICATED_LABEL = "!no-unauthenticated"

/**
 * Optional override for opening external URLs (such as Google Translate) in tests.
 * When `null` (the default in production), callers use [blue.catbird.util.InAppBrowser.openUrl].
 */
internal val LocalExternalUrlOpener = staticCompositionLocalOf<((String) -> Unit)?> { null }

internal fun isPubliclyVisibleForExternalTranslation(
    postLabels: List<LabelValue>,
    authorLabels: List<LabelValue>,
): Boolean =
    postLabels.none { it.value == NO_UNAUTHENTICATED_LABEL && it.isActive() } &&
        authorLabels.none { it.value == NO_UNAUTHENTICATED_LABEL && it.isActive() }

internal fun FeedPost.isPubliclyVisibleForExternalTranslation(): Boolean =
    isPubliclyVisibleForExternalTranslation(
        postLabels = labels,
        authorLabels = authorModeration.labels,
    )

internal fun AppBskyFeedDefsPostView.isPubliclyVisibleForExternalTranslation(): Boolean =
    isPubliclyVisibleForExternalTranslation(
        postLabels = labels?.map { it.toDomainModel() }.orEmpty(),
        authorLabels = author.labels?.map { it.toDomainModel() }.orEmpty(),
    )

/**
 * Returns the text to send to Google Translate only when visibility is explicitly known to be
 * public (`isPubliclyVisible == true`) and non-blank text/caption is available. Returns `null`
 * for sign-in-only content (`false`) and when visibility is unknown (`null`).
 */
internal fun resolveGoogleTranslateSourceText(
    primaryText: String?,
    fallbackCaption: String = "",
    isPubliclyVisible: Boolean?,
): String? {
    if (isPubliclyVisible != true) return null
    return (primaryText?.ifBlank { fallbackCaption } ?: fallbackCaption).takeIf { it.isNotBlank() }
}

/**
 * Reusable inline translation card rendered below post text on root posts, replies, and feed cards.
 * Supports [TranslationService.TranslationState.Loading], [TranslationService.TranslationState.Success]
 * (with a Hide translation control), and [TranslationService.TranslationState.Error] (with dismiss,
 * Retry, and an optional Google Translate fallback).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InlinePostTranslation(
    state: TranslationService.TranslationState,
    onHide: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenGoogleTranslate: (() -> Unit)? = null,
) {
    when (state) {
        is TranslationService.TranslationState.Idle -> Unit
        is TranslationService.TranslationState.Loading -> {
            Row(
                modifier = modifier.padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.feed_translating),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        is TranslationService.TranslationState.Success -> {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(12.dp),
                modifier =
                    modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.feed_translated_from, state.sourceLang.uppercase()),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        TextButton(
                            onClick = onHide,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.feed_hide_translation),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                    Text(
                        text = state.translatedText,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
        is TranslationService.TranslationState.Error -> {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                shape = RoundedCornerShape(12.dp),
                modifier =
                    modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
            ) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = state.message.ifBlank { stringResource(R.string.feed_translation_failed) },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = onHide,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.common_close),
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        TextButton(
                            onClick = onRetry,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.common_retry),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        if (onOpenGoogleTranslate != null) {
                            TextButton(
                                onClick = onOpenGoogleTranslate,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.feed_try_google_translate),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
