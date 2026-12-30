package blue.catbird.feature.starterpacks

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.domain.model.StarterPack
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import blue.catbird.ui.components.MembershipPickerRowItem
import blue.catbird.ui.components.MembershipPickerSheetContent

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToStarterPacksSheet(
    targetDid: String,
    onDismiss: () -> Unit,
    onCreateNewPack: () -> Unit,
    viewModel: AddToStarterPacksViewModel = hiltViewModel(),
) {
    val sheetState = rememberModalBottomSheetState()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val createNewPack = {
        onDismiss()
        onCreateNewPack()
    }

    CatbirdModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        MembershipPickerSheetContent(
            title = stringResource(R.string.starter_packs_add_to_title),
            createLabel = stringResource(R.string.starter_packs_new_pack),
            onCreate = createNewPack,
            uiState = uiState,
            rowKey = StarterPack::uri,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            createIconSpacing = 4.dp,
            emptyContent = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = stringResource(R.string.starter_packs_empty_sheet),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    TextButton(
                        onClick = createNewPack,
                        shape = CircleShape,
                    ) {
                        Text(stringResource(R.string.starter_packs_create))
                    }
                }
            },
            onLoadMore = viewModel::loadMore,
        ) { row ->
            val pack = row.item
            MembershipPickerRowItem(
                title = pack.name,
                subtitle = pluralStringResource(R.plurals.lists_member_count, pack.listItemCount, pack.listItemCount),
                checked = row.isMember,
                onToggle = { viewModel.toggle(pack) },
                cornerRadius = 18.dp,
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                titleWeight = FontWeight.SemiBold,
            ) {
                Surface(
                    modifier = Modifier.size(40.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.padding(10.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }
    }
}
