package blue.catbird.feature.starterpacks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.RssFeed
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import blue.catbird.R
import blue.catbird.data.settings.PendingStarterPackContext
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.ui.components.AvatarImage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

sealed interface StarterPackLandingUiState {
    data object Loading : StarterPackLandingUiState
    data class Loaded(val preview: PublicStarterPackPreview) : StarterPackLandingUiState
    data object Error : StarterPackLandingUiState
}

@HiltViewModel
class StarterPackLandingViewModel @Inject constructor(
    private val publicClient: PublicStarterPackClient,
    private val settingsRepository: SettingsRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val initialUri: String? = savedStateHandle["uri"]
    private val initialShortCode: String? = savedStateHandle["shortCode"]

    private val _uiState = MutableStateFlow<StarterPackLandingUiState>(StarterPackLandingUiState.Loading)
    val uiState: StateFlow<StarterPackLandingUiState> = _uiState.asStateFlow()

    init {
        loadPreview()
    }

    fun loadPreview() {
        viewModelScope.launch {
            _uiState.value = StarterPackLandingUiState.Loading
            val result = when {
                !initialUri.isNullOrBlank() -> publicClient.fetchStarterPackPreview(initialUri, isShortCode = false)
                !initialShortCode.isNullOrBlank() -> publicClient.fetchStarterPackPreview(initialShortCode, isShortCode = true)
                else -> Result.failure(IllegalArgumentException("Missing starter pack link"))
            }
            result.fold(
                onSuccess = { preview ->
                    _uiState.value = StarterPackLandingUiState.Loaded(preview)
                },
                onFailure = { error ->
                    Timber.w(error, "Failed to load logged-out starter pack preview")
                    _uiState.value = StarterPackLandingUiState.Error
                },
            )
        }
    }

    fun savePendingContextAndProceed() {
        val loaded = (_uiState.value as? StarterPackLandingUiState.Loaded)?.preview
        settingsRepository.pendingStarterPack = PendingStarterPackContext(
            uri = loaded?.uri?.takeIf { it.isNotBlank() } ?: initialUri,
            shortCode = initialShortCode,
            name = loaded?.name,
            creatorHandle = loaded?.creatorHandle,
        )
    }
}

@Composable
fun StarterPackLandingScreen(
    onJoinStarterPack: () -> Unit,
    onSignIn: () -> Unit,
    viewModel: StarterPackLandingViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.background, tonalElevation = 2.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(
                        onClick = {
                            viewModel.savePendingContextAndProceed()
                            onJoinStarterPack()
                        },
                        modifier = Modifier
                            .widthIn(max = 680.dp)
                            .fillMaxWidth()
                            .heightIn(min = 52.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.GroupAdd,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(R.string.starter_pack_landing_join),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                    TextButton(
                        onClick = {
                            viewModel.savePendingContextAndProceed()
                            onSignIn()
                        },
                    ) {
                        Text(stringResource(R.string.entry_sign_in))
                    }
                }
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            when (val state = uiState) {
                is StarterPackLandingUiState.Loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                is StarterPackLandingUiState.Error -> {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 480.dp)
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.starter_pack_landing_title),
                            style = MaterialTheme.typography.headlineMedium,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            text = stringResource(R.string.starter_pack_landing_preview_error),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        OutlinedButton(onClick = viewModel::loadPreview) {
                            Text(stringResource(R.string.onboarding_retry))
                        }
                    }
                }
                is StarterPackLandingUiState.Loaded -> {
                    val preview = state.preview
                    LazyColumn(
                        modifier = Modifier
                            .widthIn(max = 680.dp)
                            .fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        item(key = "header") {
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(20.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.starter_pack_landing_badge),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text = preview.name,
                                        style = MaterialTheme.typography.headlineMedium,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.semantics { heading() },
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        AvatarImage(
                                            avatarUrl = preview.creatorAvatarUrl,
                                            displayName = preview.creatorDisplayName ?: preview.creatorHandle,
                                            size = 24.dp,
                                        )
                                        Text(
                                            text = stringResource(R.string.starter_pack_landing_by, preview.creatorHandle),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    preview.description?.let { desc ->
                                        Text(
                                            text = desc,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                }
                            }
                        }

                        if (preview.sampleMembers.isNotEmpty()) {
                            item(key = "members_header") {
                                Text(
                                    text = stringResource(R.string.starter_pack_landing_included_accounts),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            items(preview.sampleMembers.take(6), key = { it.did }) { member ->
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        AvatarImage(
                                            avatarUrl = member.avatarUrl,
                                            displayName = member.displayName ?: member.handle,
                                            size = 40.dp,
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = member.displayName?.takeIf { it.isNotBlank() } ?: member.handle,
                                                style = MaterialTheme.typography.titleSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = "@${member.handle}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (preview.feeds.isNotEmpty()) {
                            item(key = "feeds_header") {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = stringResource(R.string.starter_pack_landing_included_feeds),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            items(preview.feeds, key = { it.uri }) { feed ->
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.RssFeed,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                        Text(
                                            text = feed.displayName,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Resolves an authenticated `/starter-pack-short/{code}` route and forwards to
 * the canonical [blue.catbird.navigation.Routes.STARTER_PACK] screen.
 */
@HiltViewModel
class StarterPackShortResolverViewModel @Inject constructor(
    private val publicClient: PublicStarterPackClient,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val shortCode: String = savedStateHandle["code"] ?: ""

    private val _resolvedUri = MutableStateFlow<String?>(null)
    val resolvedUri: StateFlow<String?> = _resolvedUri.asStateFlow()

    private val _hasError = MutableStateFlow(false)
    val hasError: StateFlow<Boolean> = _hasError.asStateFlow()

    init {
        resolve()
    }

    fun resolve() {
        viewModelScope.launch {
            _hasError.value = false
            publicClient.resolveShortCodeToAtUri(shortCode).fold(
                onSuccess = { _resolvedUri.value = it },
                onFailure = { err ->
                    Timber.w(err, "Failed to resolve starter pack short link code=$shortCode")
                    _hasError.value = true
                },
            )
        }
    }
}

@Composable
fun StarterPackShortResolverScreen(
    onResolved: (String) -> Unit,
    onBack: () -> Unit,
    viewModel: StarterPackShortResolverViewModel = hiltViewModel(),
) {
    val resolvedUri by viewModel.resolvedUri.collectAsStateWithLifecycle()
    val hasError by viewModel.hasError.collectAsStateWithLifecycle()

    LaunchedEffect(resolvedUri) {
        resolvedUri?.let(onResolved)
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (hasError) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(24.dp),
            ) {
                Text(
                    text = stringResource(R.string.starter_pack_short_resolve_error),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onBack) { Text(stringResource(R.string.onboarding_back)) }
                    Button(onClick = viewModel::resolve) { Text(stringResource(R.string.onboarding_retry)) }
                }
            }
        } else {
            CircularProgressIndicator()
        }
    }
}
