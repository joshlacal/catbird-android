package blue.catbird.feature.composer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.feature.composer.state.VideoCaption
import blue.catbird.feature.composer.state.VideoCaptionRules
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import java.util.Locale

/** "CC" chip beside ALT on the composer video card; opens [VideoCaptionsSheet]. */
@Composable
internal fun CaptionBadgeChip(
    captionCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasCaptions = captionCount > 0
    val containerColor =
        if (hasCaptions) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        }
    val contentColor =
        if (hasCaptions) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        }
    Box(
        modifier =
            modifier
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .clickable(
                    role = Role.Button,
                    onClickLabel = if (hasCaptions) "Edit captions ($captionCount)" else "Add captions",
                    onClick = onClick,
                ).minimumInteractiveComponentSize(),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = containerColor,
            contentColor = contentColor,
        ) {
            Text(
                text = if (hasCaptions) stringResource(R.string.composer_cc, captionCount) else stringResource(R.string.composer_cc_2),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = contentColor,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

/**
 * Lists a video's caption tracks and attaches new WebVTT files. The caller launches the
 * document picker from [onPickFile] with the language the user entered.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun VideoCaptionsSheet(
    captions: List<VideoCaption>,
    defaultLanguage: String,
    error: String?,
    onPickFile: (lang: String) -> Unit,
    onRemove: (lang: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var language by rememberSaveable { mutableStateOf(defaultLanguage) }
    val atLimit = captions.size >= VideoCaptionRules.MAX_CAPTIONS

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.composer_video_captions),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(R.string.composer_webvtt_vtt_files_up_to_20, VideoCaptionRules.MAX_CAPTIONS),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            captions.forEach { caption ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .testTag("caption_row_${caption.lang}"),
                ) {
                    Icon(
                        Icons.Default.ClosedCaption,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "${displayLanguage(caption.lang)} (${caption.lang})",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { onRemove(caption.lang) }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Remove ${caption.lang} captions")
                    }
                }
            }

            OutlinedTextField(
                value = language,
                onValueChange = { language = it.trim() },
                label = { Text(stringResource(R.string.composer_language_bcp_47_e_g_en)) },
                singleLine = true,
                enabled = !atLimit,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .testTag("caption_language_field"),
            )
            if (error != null) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("caption_error"),
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { onPickFile(language) },
                    enabled = !atLimit && language.isNotBlank(),
                    shape = CircleShape,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("caption_add_button"),
                ) {
                    Text(stringResource(R.string.composer_add_vtt_file))
                }
                Button(onClick = onDismiss, shape = CircleShape, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.common_done))
                }
            }
        }
    }
}

private fun displayLanguage(tag: String): String = Locale.forLanguageTag(tag).displayName.ifBlank { tag }
