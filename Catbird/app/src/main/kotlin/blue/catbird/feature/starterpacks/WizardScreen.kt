package blue.catbird.feature.starterpacks

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.RssFeed
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.domain.model.ListMember
import blue.catbird.domain.model.StarterPackFeed
import blue.catbird.theme.CatbirdMotionTransitions
import blue.catbird.ui.components.AvatarImage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WizardScreen(
    onBack: () -> Unit,
    onFinish: (packUri: String) -> Unit,
    viewModel: WizardViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()

    BackHandler {
        if (!viewModel.back()) {
            onBack()
        }
    }

    LaunchedEffect(state.step) {
        if (state.step == WizardStep.FEEDS) {
            viewModel.loadSuggestedFeeds()
        }
    }

    LaunchedEffect(state.limitToast) {
        state.limitToast?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            viewModel.clearLimitToast()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is WizardEvent.Created -> onFinish(event.packUri)
                is WizardEvent.Updated -> onBack()
                is WizardEvent.Toast -> Toast.makeText(context, event.message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (state.step) {
                            WizardStep.DETAILS -> if (state.editingPack != null) "Edit Starter Pack" else "New Starter Pack"
                            WizardStep.PROFILES -> "Add People (${state.profiles.size}/150)"
                            WizardStep.FEEDS -> "Add Feeds (${state.feeds.size}/3)"
                        },
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (!viewModel.back()) {
                                onBack()
                            }
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        bottomBar = {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                tonalElevation = 3.dp,
            ) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.step != WizardStep.DETAILS) {
                        OutlinedButton(onClick = { viewModel.back() }) {
                            Text("Back")
                        }
                    } else {
                        Spacer(modifier = Modifier.width(1.dp))
                    }

                    Button(
                        onClick = { viewModel.next() },
                        enabled =
                            when (state.step) {
                                WizardStep.DETAILS -> state.name.isNotBlank() && !state.processing
                                WizardStep.PROFILES -> state.profiles.isNotEmpty() && !state.processing
                                WizardStep.FEEDS -> !state.processing
                            },
                    ) {
                        if (state.processing) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = MaterialTheme.colorScheme.onPrimary)
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(
                            when (state.step) {
                                WizardStep.DETAILS -> "Next"
                                WizardStep.PROFILES -> "Next"
                                WizardStep.FEEDS -> if (state.feeds.isEmpty()) "Skip" else "Finish"
                            },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding),
        ) {
            val forwardTransform = CatbirdMotionTransitions.stepContentTransform(forward = true)
            val backwardTransform = CatbirdMotionTransitions.stepContentTransform(forward = false)
            AnimatedContent(
                targetState = state.step,
                transitionSpec = {
                    if (targetState.ordinal >= initialState.ordinal) forwardTransform else backwardTransform
                },
                label = "WizardStepTransition",
            ) { step ->
                when (step) {
                    WizardStep.DETAILS -> {
                        StepDetails(
                            name = state.name,
                            description = state.description,
                            onNameChange = { viewModel.setName(it) },
                            onDescriptionChange = { viewModel.setDescription(it) },
                        )
                    }
                    WizardStep.PROFILES -> {
                        StepProfiles(
                            profiles = state.profiles,
                            searchQuery = state.searchQuery,
                            searchResults = state.searchResults,
                            isSearching = state.isSearching,
                            onQueryChange = { viewModel.updateSearchQuery(it) },
                            onAddProfile = { viewModel.addProfile(it) },
                            onRemoveProfile = { viewModel.removeProfile(it) },
                        )
                    }
                    WizardStep.FEEDS -> {
                        StepFeeds(
                            selectedFeeds = state.feeds,
                            searchQuery = state.feedSearchQuery,
                            searchResults = state.feedSearchResults,
                            suggestedFeeds = state.suggestedFeeds,
                            isSearching = state.isSearchingFeeds,
                            isLoadingSuggested = state.isLoadingSuggestedFeeds,
                            onQueryChange = { viewModel.updateFeedSearchQuery(it) },
                            onAddFeed = { viewModel.addFeed(it) },
                            onRemoveFeed = { viewModel.removeFeed(it) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StepDetails(
    name: String,
    description: String,
    onNameChange: (String) -> Unit,
    onDescriptionChange: (String) -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Starter Pack Details",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )

        OutlinedTextField(
            value = name,
            onValueChange = onNameChange,
            label = { Text("Name") },
            placeholder = { Text("e.g. Android Devs") },
            supportingText = {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(if (name.isBlank()) "Required" else "")
                    Text("${name.length}/50")
                }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = description,
            onValueChange = onDescriptionChange,
            label = { Text("Description (Optional)") },
            placeholder = { Text("Who and what is this starter pack for?") },
            supportingText = {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Text("${description.length}/300")
                }
            },
            minLines = 3,
            maxLines = 5,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun StepProfiles(
    profiles: List<ListMember>,
    searchQuery: String,
    searchResults: List<blue.catbird.domain.model.TypeaheadProfile>,
    isSearching: Boolean,
    onQueryChange: (String) -> Unit,
    onAddProfile: (ListMember) -> Unit,
    onRemoveProfile: (String) -> Unit,
) {
    val selectedDids = profiles.map { it.did }.toSet()

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onQueryChange,
            label = { Text("Search users to add") },
            placeholder = { Text("Search by handle or display name") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Default.Close, contentDescription = "Clear")
                    }
                }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        // Selected chips horizontally
        if (profiles.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(profiles, key = { it.did }) { member ->
                    InputChip(
                        selected = true,
                        onClick = { onRemoveProfile(member.did) },
                        label = { Text(member.displayName ?: member.handle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        trailingIcon = { Icon(Icons.Default.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp)) },
                        avatar = {
                            AvatarImage(
                                avatarUrl = member.avatarUrl,
                                contentDescription = null,
                                size = 24.dp,
                            )
                        },
                    )
                }
            }
        }

        // Search results or prompt
        if (isSearching) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        } else if (searchResults.isNotEmpty()) {
            LazyColumn(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(searchResults, key = { it.did }) { profile ->
                    val isSelected = profile.did in selectedDids
                    Card(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .toggleable(value = isSelected, role = Role.Checkbox) { checked ->
                                    if (!checked) {
                                        onRemoveProfile(profile.did)
                                    } else {
                                        onAddProfile(
                                            ListMember(
                                                did = profile.did,
                                                handle = profile.handle,
                                                displayName = profile.displayName,
                                                avatarUrl = profile.avatarUrl,
                                                itemUri = "",
                                            ),
                                        )
                                    }
                                },
                        shape = RoundedCornerShape(8.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    ) {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AvatarImage(
                                avatarUrl = profile.avatarUrl,
                                contentDescription = profile.displayName ?: profile.handle,
                                size = 40.dp,
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = profile.displayName ?: profile.handle,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "@${profile.handle}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Checkbox(
                                checked = isSelected,
                                onCheckedChange = null,
                            )
                        }
                    }
                }
            }
        } else {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (searchQuery.isBlank()) "Search for people to add to this starter pack." else "No users found.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun StepFeeds(
    selectedFeeds: List<StarterPackFeed>,
    searchQuery: String,
    searchResults: List<StarterPackFeed>,
    suggestedFeeds: List<StarterPackFeed>,
    isSearching: Boolean,
    isLoadingSuggested: Boolean,
    onQueryChange: (String) -> Unit,
    onAddFeed: (StarterPackFeed) -> Unit,
    onRemoveFeed: (String) -> Unit,
) {
    val selectedUris = remember(selectedFeeds) { selectedFeeds.map { it.uri }.toSet() }
    val canAddMore = selectedFeeds.size < WizardState.MAX_FEEDS

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Search Input
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onQueryChange,
            label = { Text("Search custom feeds") },
            placeholder = { Text("e.g. Science, Art, News") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Default.Close, contentDescription = "Clear")
                    }
                }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        // Selected Feeds Summary Chips
        if (selectedFeeds.isNotEmpty()) {
            Text(
                text = "Selected Feeds (${selectedFeeds.size}/${WizardState.MAX_FEEDS})",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(selectedFeeds, key = { it.uri }) { feed ->
                    InputChip(
                        selected = true,
                        onClick = { onRemoveFeed(feed.uri) },
                        label = { Text(feed.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        trailingIcon = {
                            Icon(Icons.Default.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp))
                        },
                        avatar = {
                            if (!feed.avatarUrl.isNullOrBlank()) {
                                AvatarImage(avatarUrl = feed.avatarUrl, contentDescription = null, size = 24.dp)
                            } else {
                                Icon(Icons.Default.RssFeed, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                        },
                    )
                }
            }
        }

        // List Header
        Text(
            text = if (searchQuery.isNotBlank()) "Search Results" else "Suggested Feeds",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Feed List / Loading / Empty
        val displayFeeds = if (searchQuery.isNotBlank()) searchResults else suggestedFeeds
        val isLoading = if (searchQuery.isNotBlank()) isSearching else isLoadingSuggested

        if (isLoading) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        } else if (displayFeeds.isNotEmpty()) {
            LazyColumn(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(displayFeeds, key = { it.uri }) { feed ->
                    val isSelected = feed.uri in selectedUris
                    FeedPickerCard(
                        feed = feed,
                        isSelected = isSelected,
                        canAdd = canAddMore || isSelected,
                        onToggle = {
                            if (isSelected) onRemoveFeed(feed.uri) else onAddFeed(feed)
                        },
                    )
                }
            }
        } else {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (searchQuery.isNotBlank()) "No feeds found for \"$searchQuery\"" else "No suggested feeds available.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun FeedPickerCard(
    feed: StarterPackFeed,
    isSelected: Boolean,
    canAdd: Boolean,
    onToggle: () -> Unit,
) {
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .toggleable(value = isSelected, enabled = canAdd, role = Role.Checkbox) { onToggle() },
        shape = RoundedCornerShape(12.dp),
        colors =
            CardDefaults.cardColors(
                containerColor =
                    if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
            ),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!feed.avatarUrl.isNullOrBlank()) {
                AvatarImage(
                    avatarUrl = feed.avatarUrl,
                    contentDescription = feed.displayName,
                    size = 40.dp,
                )
            } else {
                Surface(
                    modifier = Modifier.size(40.dp),
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Icon(
                        imageVector = Icons.Default.RssFeed,
                        contentDescription = null,
                        modifier = Modifier.padding(10.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = feed.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "by @${feed.creatorHandle}${if (feed.likeCount > 0) " • \u2764\uFE0F ${feed.likeCount}" else ""}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Checkbox(
                checked = isSelected,
                onCheckedChange = null,
                enabled = canAdd,
            )
        }
    }
}
