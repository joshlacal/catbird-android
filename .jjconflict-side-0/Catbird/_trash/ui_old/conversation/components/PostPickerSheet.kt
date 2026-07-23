package blue.catbird.ui.conversation.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import blue.catbird.services.mls.PostEmbed
import blue.catbird.ui.components.CatbirdButton
import blue.catbird.ui.components.CatbirdButtonStyle
import blue.catbird.ui.components.CatbirdTextField
import blue.catbird.ui.theme.CatbirdTheme
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostPickerSheet(
    onPostSelected: (PostEmbed) -> Unit,
    onDismiss: () -> Unit,
    onSearch: suspend (String) -> List<PostEmbed>,
    onResolveUrl: suspend (String) -> PostEmbed?,
    modifier: Modifier = Modifier,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<PostEmbed>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val spacing = CatbirdTheme.spacing

    fun performSearch() {
        if (query.isBlank()) return
        scope.launch {
            isLoading = true
            errorMessage = null
            try {
                if (query.contains("bsky.app/")) {
                    val resolved = onResolveUrl(query)
                    results = if (resolved != null) listOf(resolved) else emptyList()
                    if (resolved == null) errorMessage = "Could not resolve post URL"
                } else {
                    results = onSearch(query)
                    if (results.isEmpty()) errorMessage = "No posts found"
                }
            } catch (e: Exception) {
                errorMessage = e.message ?: "Search failed"
                results = emptyList()
            } finally {
                isLoading = false
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.large)
                .padding(bottom = spacing.xxxLarge),
        ) {
            Text(
                text = "Embed Post",
                style = MaterialTheme.typography.titleLarge,
            )
            Spacer(modifier = Modifier.height(spacing.small))
            Text(
                text = "Search recent posts or paste a bsky.app URL to attach a post preview.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(spacing.large))

            Row(verticalAlignment = Alignment.CenterVertically) {
                CatbirdTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Search or paste bsky.app URL") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { performSearch() }),
                )

                Spacer(modifier = Modifier.width(spacing.small))

                CatbirdButton(
                    text = "Search",
                    onClick = ::performSearch,
                    enabled = query.isNotBlank() && !isLoading,
                    style = CatbirdButtonStyle.Tonal,
                )
            }

            Spacer(modifier = Modifier.height(spacing.large))

            when {
                isLoading -> {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(spacing.xxLarge),
                    )
                }
                errorMessage != null -> {
                    Text(
                        text = errorMessage!!,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(spacing.xxLarge),
                    )
                }
                results.isEmpty() && query.isBlank() -> {
                    Text(
                        text = "Search for a post to preview in your message.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = spacing.xxLarge),
                    )
                }
                else -> {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(spacing.small),
                    ) {
                        items(results) { post ->
                            PostEmbedView(
                                post = post,
                                modifier = Modifier.clickable {
                                    onPostSelected(post)
                                    scope.launch {
                                        sheetState.hide()
                                        onDismiss()
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
