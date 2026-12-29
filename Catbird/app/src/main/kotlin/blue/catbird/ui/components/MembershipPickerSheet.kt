package blue.catbird.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import blue.catbird.R

internal const val MEMBERSHIP_PICKER_LOADING_MORE_TAG = "membership_picker_loading_more"

/**
 * Body of the "Add to Lists" / "Add to Starter Packs" bottom sheets: title row with a create
 * button, error line, then a loading box, the caller's [emptyContent], or the checkbox rows.
 * Each caller keeps its own `ModalBottomSheet` and spacing so the two sheets render exactly
 * as before.
 */
@Composable
fun <T> MembershipPickerSheetContent(
    title: String,
    createLabel: String,
    onCreate: () -> Unit,
    uiState: MembershipPickerUiState<T>,
    rowKey: (T) -> String,
    contentPadding: PaddingValues,
    createIconSpacing: Dp,
    emptyContent: @Composable BoxScope.() -> Unit,
    onLoadMore: () -> Unit = {},
    rowContent: @Composable (MembershipPickerRow<T>) -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            FilledTonalButton(
                onClick = onCreate,
                shape = CircleShape,
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(createIconSpacing))
                Text(createLabel)
            }
        }

        if (uiState.error != null) {
            Text(
                text = uiState.error,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        val canContinue = uiState.hasMore && uiState.cursor != null
        val showContinueButton =
            canContinue &&
                (uiState.error != null || uiState.rows.isEmpty()) &&
                !uiState.isLoading &&
                !uiState.isLoadingMore

        if ((uiState.isLoading || uiState.isLoadingMore) && uiState.rows.isEmpty()) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(200.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        } else if (uiState.rows.isEmpty() && !canContinue) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(160.dp),
                contentAlignment = Alignment.Center,
                content = emptyContent,
            )
        } else if (uiState.rows.isNotEmpty()) {
            MembershipPickerRowsList(
                rows = uiState.rows,
                isLoadingMore = uiState.isLoadingMore,
                rowKey = rowKey,
                onLoadMore = onLoadMore,
                rowContent = rowContent,
            )
        }

        if (showContinueButton) {
            MembershipPickerContinueButton(
                hasError = uiState.error != null,
                onLoadMore = onLoadMore,
            )
        }
    }
}

@Composable
private fun <T> MembershipPickerRowsList(
    rows: List<MembershipPickerRow<T>>,
    isLoadingMore: Boolean,
    rowKey: (T) -> String,
    onLoadMore: () -> Unit,
    rowContent: @Composable (MembershipPickerRow<T>) -> Unit,
) {
    val listState = rememberLazyListState()
    LazyListLoadMoreEffect(listState = listState, onLoadMore = onLoadMore)
    LazyColumn(
        state = listState,
        modifier =
            Modifier
                .fillMaxWidth()
                .height(300.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(rows, key = { rowKey(it.item) }) { row -> rowContent(row) }
        if (isLoadingMore) {
            item(key = MEMBERSHIP_PICKER_LOADING_MORE_TAG) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp)
                            .testTag(MEMBERSHIP_PICKER_LOADING_MORE_TAG),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.5.dp,
                    )
                }
            }
        }
    }
}

@Composable
private fun MembershipPickerContinueButton(
    hasError: Boolean,
    onLoadMore: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        FilledTonalButton(
            onClick = onLoadMore,
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(
                stringResource(
                    if (hasError) R.string.common_retry else R.string.common_more,
                ),
            )
        }
    }
}

/** Tappable membership row: leading badge, title, subtitle and a checkbox mirroring [checked]. */
@Composable
fun MembershipPickerRowItem(
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: () -> Unit,
    cornerRadius: Dp,
    containerColor: Color,
    titleWeight: FontWeight,
    leading: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(cornerRadius),
        color = containerColor,
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(cornerRadius))
                .toggleable(
                    value = checked,
                    role = Role.Checkbox,
                    onValueChange = { onToggle() },
                ),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading()

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = titleWeight,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Checkbox(
                checked = checked,
                onCheckedChange = null,
            )
        }
    }
}
