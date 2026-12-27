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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
            title = "Add to Starter Packs",
            createLabel = "New pack",
            onCreate = createNewPack,
            uiState = uiState,
            rowKey = StarterPack::uri,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            createIconSpacing = 4.dp,
            emptyContent = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "You haven't created any starter packs yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    TextButton(
                        onClick = createNewPack,
                        shape = CircleShape,
                    ) {
                        Text("Create a starter pack")
                    }
                }
            },
        ) { row ->
            val pack = row.item
            MembershipPickerRowItem(
                title = pack.name,
                subtitle = "${pack.listItemCount} members",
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
