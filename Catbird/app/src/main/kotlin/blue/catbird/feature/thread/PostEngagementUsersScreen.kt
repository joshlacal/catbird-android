package blue.catbird.feature.thread

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.ui.components.AvatarImage
import kotlinx.coroutines.flow.StateFlow

@Composable
fun PostLikedByScreen(
    onBack: () -> Unit,
    onUserClick: (String) -> Unit = {},
    viewModel: PostEngagementViewModel = hiltViewModel(),
) {
    PostEngagementUsersScreen(
        kind = EngagementKind.LIKES,
        stateFlow = viewModel.likedBy,
        didOf = { it.did },
        handleOf = { it.handle },
        displayNameOf = { it.displayName },
        avatarUrlOf = { it.avatarUrl },
        onBack = onBack,
        onUserClick = onUserClick,
        viewModel = viewModel,
    )
}

@Composable
fun PostRepostedByScreen(
    onBack: () -> Unit,
    onUserClick: (String) -> Unit = {},
    viewModel: PostEngagementViewModel = hiltViewModel(),
) {
    PostEngagementUsersScreen(
        kind = EngagementKind.REPOSTS,
        stateFlow = viewModel.repostedBy,
        didOf = { it.did },
        handleOf = { it.handle },
        displayNameOf = { it.displayName },
        avatarUrlOf = { it.avatarUrl },
        onBack = onBack,
        onUserClick = onUserClick,
        viewModel = viewModel,
    )
}

@Composable
private fun <T> PostEngagementUsersScreen(
    kind: EngagementKind,
    stateFlow: StateFlow<EngagementUiState<T>>,
    didOf: (T) -> String,
    handleOf: (T) -> String,
    displayNameOf: (T) -> String?,
    avatarUrlOf: (T) -> String?,
    onBack: () -> Unit,
    onUserClick: (String) -> Unit,
    viewModel: PostEngagementViewModel,
) {
    val uiState by stateFlow.collectAsStateWithLifecycle()
    EngagementList(
        kind = kind,
        state = uiState,
        viewModel = viewModel,
        onBack = onBack,
        key = didOf,
    ) { user ->
        val did = didOf(user)
        val handle = handleOf(user)
        val label = displayNameOf(user)?.takeIf { it.isNotBlank() } ?: handle
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable { onUserClick(did) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AvatarImage(
                avatarUrl = avatarUrlOf(user),
                contentDescription = label,
                displayName = label,
                size = 48.dp,
                modifier =
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "@$handle",
                    style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        )
    }
}
