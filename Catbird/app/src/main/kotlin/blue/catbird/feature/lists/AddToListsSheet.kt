package blue.catbird.feature.lists

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.ListPurpose
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import blue.catbird.ui.components.MembershipPickerRowItem
import blue.catbird.ui.components.MembershipPickerSheetContent
import coil3.compose.AsyncImage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToListsSheet(
    targetDid: String,
    onDismiss: () -> Unit,
    viewModel: AddToListsViewModel = hiltViewModel(),
) {
    val sheetState = rememberModalBottomSheetState()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showCreateSheet by remember { mutableStateOf(false) }

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        MembershipPickerSheetContent(
            title = stringResource(R.string.lists_add_to_lists),
            createLabel = stringResource(R.string.lists_new_list),
            onCreate = { showCreateSheet = true },
            uiState = uiState,
            rowKey = AppList::uri,
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            createIconSpacing = 6.dp,
            emptyContent = {
                Text(
                    text = stringResource(R.string.lists_empty_sheet),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            onLoadMore = viewModel::loadMore,
        ) { row ->
            val list = row.item
            MembershipPickerRowItem(
                title = list.name,
                subtitle = list.purpose.displayName,
                checked = row.isMember,
                onToggle = { viewModel.toggle(list.uri) },
                cornerRadius = 16.dp,
                containerColor =
                    if (row.isMember) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                titleWeight = FontWeight.Medium,
            ) {
                ListBadge(list)
            }
        }
    }

    if (showCreateSheet) {
        CreateEditListSheet(
            onDismiss = { showCreateSheet = false },
            onSubmit = { _, _, _, _, _ ->
                showCreateSheet = false
                viewModel.loadLists()
            },
        )
    }
}

@Composable
private fun ListBadge(list: AppList) {
    if (list.avatarUrl != null) {
        AsyncImage(
            model = list.avatarUrl,
            contentDescription = list.name,
            modifier =
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp)),
            contentScale = ContentScale.Crop,
        )
    } else {
        val isModList = list.purpose == ListPurpose.MOD_LIST
        Surface(
            modifier = Modifier.size(40.dp),
            shape = RoundedCornerShape(10.dp),
            color = if (isModList) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
        ) {
            Icon(
                imageVector = if (isModList) Icons.Default.Shield else Icons.AutoMirrored.Filled.List,
                contentDescription = null,
                modifier = Modifier.padding(10.dp),
                tint = if (isModList) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}
