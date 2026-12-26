package blue.catbird.feature.composer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.bluemoji.BLUEMOJI_CREATE_SCOPE
import blue.catbird.data.bluemoji.BluemojiCatalog
import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.data.bluemoji.BluemojiPage
import blue.catbird.data.bluemoji.BluemojiUploadAccess
import blue.catbird.data.bluemoji.BluemojiUploadException
import blue.catbird.data.bluemoji.BluemojiUploadFailure
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.util.InAppBrowser
import coil3.compose.AsyncImage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import javax.inject.Inject

@HiltViewModel
class BluemojiPickerViewModel
    @Inject
    constructor(
        val catalog: BluemojiCatalog,
        val auth: AuthRepository,
    ) : ViewModel()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BluemojiPickerSheet(
    did: String?,
    allowSticker: Boolean,
    onSelect: (BluemojiItem, Boolean) -> Unit,
    onDismiss: () -> Unit,
    allowUpload: Boolean = true,
    viewModel: BluemojiPickerViewModel = hiltViewModel(),
) {
    val catalog = viewModel.catalog
    val context = LocalContext.current
    var canUpload by remember(did, allowUpload) { mutableStateOf(false) }
    var uploading by remember(did, allowUpload) { mutableStateOf(false) }
    var adding by rememberSaveable(did, allowUpload) { mutableStateOf(false) }
    LaunchedEffect(did, allowUpload) {
        canUpload = allowUpload && did != null && catalog.uploadAccess(did) != BluemojiUploadAccess.UNAVAILABLE
    }
    ModalBottomSheet(
        onDismissRequest = { if (!uploading) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !uploading }),
    ) {
        if (adding && allowUpload && did != null) {
            BluemojiUploadForm(
                allowSticker = allowSticker,
                authorize = {
                    when (catalog.uploadAccess(did)) {
                        BluemojiUploadAccess.GRANTED -> true
                        BluemojiUploadAccess.REQUEST_CREATE -> {
                            check(viewModel.auth.currentAuthenticatedDidOrNull() == did)
                            val url = viewModel.auth.beginGatewayScopeUpgrade(listOf(BLUEMOJI_CREATE_SCOPE)).getOrThrow()
                            InAppBrowser.openUrl(context, url, useInApp = true)
                            false
                        }
                        BluemojiUploadAccess.UNAVAILABLE -> throw BluemojiUploadException(BluemojiUploadFailure.PERMISSION)
                    }
                },
                publish = { name, alt, image, sticker -> catalog.upload(did, name, alt, image, sticker) },
                uploading = uploading,
                onUploading = { uploading = it },
                onCancel = { adding = false },
                onPublished = onSelect,
            )
        } else {
            BluemojiPickerContent(
                did = did,
                allowSticker = allowSticker,
                search = catalog::search,
                onSelect = onSelect,
                onDismiss = onDismiss,
                onAdd = if (canUpload) ({ adding = true }) else null,
            )
        }
    }
}

@Composable
internal fun BluemojiPickerContent(
    did: String?,
    allowSticker: Boolean,
    search: suspend (String, String?, String?) -> BluemojiPage,
    onSelect: (BluemojiItem, Boolean) -> Unit,
    onDismiss: () -> Unit,
    onAdd: (() -> Unit)? = null,
    imageModel: (BluemojiItem) -> Any = { it.imageUrl },
) {
    var query by rememberSaveable { mutableStateOf("") }
    var mine by rememberSaveable(did) { mutableStateOf(false) }
    var stickers by rememberSaveable(allowSticker) { mutableStateOf(false) }
    val repo = did.takeIf { mine }
    val focusManager = LocalFocusManager.current
    Column(
        Modifier.fillMaxWidth().imePadding().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Bluemoji", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            if (onAdd != null) {
                IconButton(onClick = onAdd, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Add, "Publish new Bluemoji")
                }
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Close, "Close Bluemoji")
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it.take(100) },
            label = { Text("Search Bluemoji") },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
        )
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (did != null) {
                ScopeChip("My collection", mine) { mine = !mine }
            }
            if (allowSticker) {
                ScopeChip("Stickers", stickers) { stickers = !stickers }
            }
        }
        key(query.trim(), repo) {
            val grid = rememberLazyGridState()
            var entries by remember { mutableStateOf(emptyList<BluemojiItem>()) }
            var cursor by remember { mutableStateOf<String?>(null) }
            var request by remember { mutableIntStateOf(0) }
            var loading by remember { mutableStateOf(true) }
            var failed by remember { mutableStateOf(false) }
            LaunchedEffect(request) {
                loading = true
                failed = false
                if (request == 0 && query.isNotBlank()) delay(300)
                try {
                    val page = search(query.trim(), repo, cursor)
                    ensureActive()
                    entries = (entries + page.items).distinctBy { it.uri }
                    cursor = page.cursor?.takeIf { it.isNotBlank() && it != cursor }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed = true
                } finally {
                    loading = false
                }
            }
            LaunchedEffect(stickers) { grid.scrollToItem(0) }
            val visible = if (stickers) entries.filter { it.stickerUrl != null } else entries
            LazyVerticalGrid(
                columns = GridCells.Adaptive(88.dp),
                state = grid,
                modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp).weight(1f, fill = false),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        when {
                            query.isNotBlank() -> "Search results"
                            mine -> "My collection"
                            else -> "Trending"
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                items(visible, key = { it.uri }) { item ->
                    val action = if (stickers) "Attach sticker" else "Insert Bluemoji"
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Column(
                            Modifier
                                .clickable(role = Role.Button, onClickLabel = action) {
                                    focusManager.clearFocus()
                                    onSelect(item, stickers)
                                }.padding(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            AsyncImage(
                                model = imageModel(item),
                                contentDescription = item.alt,
                                modifier = Modifier.size(56.dp),
                            )
                            Text(item.name, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        when {
                            loading -> CircularProgressIndicator()
                            failed -> Text("Couldn’t load Bluemoji. Check your connection.")
                            visible.isEmpty() && cursor == null ->
                                Text(
                                    if (stickers) "No stickers here. Try another search." else "No Bluemoji found.",
                                )
                        }
                        if (!loading && (failed || cursor != null)) {
                            TextButton(
                                onClick = { request++ },
                                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                            ) { Text(if (failed) "Retry" else "Load more") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScopeChip(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(title) },
        leadingIcon = if (selected) ({ Icon(Icons.Default.Check, null) }) else null,
        modifier = Modifier.heightIn(min = 48.dp),
    )
}

@Composable
internal fun BluemojiDraftPreview(
    post: ComposerPostDraft,
    onRemoveSticker: () -> Unit,
    viewModel: BluemojiPickerViewModel = hiltViewModel(),
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (post.bluemojiPlacements.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(post.bluemojiPlacements.map { it.item }.distinctBy { it.uri }, key = { it.uri }) { emoji ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BluemojiDraftImage(viewModel.catalog, emoji, sticker = false)
                        Text(emoji.name, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        post.bluemojiSticker?.let { sticker ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BluemojiDraftImage(viewModel.catalog, sticker, sticker = true)
                IconButton(onClick = onRemoveSticker, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Close, "Remove sticker")
                }
            }
        }
        Text(
            "Saved drafts keep text only for Bluemoji. Reinsert them after reopening a draft.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun BluemojiDraftImage(
    catalog: BluemojiCatalog,
    item: BluemojiItem,
    sticker: Boolean,
) {
    // Publication can precede indexing. The catalog already has the freshly uploaded bytes.
    val bytes by produceState<ByteArray?>(null, item, sticker) {
        value =
            try {
                catalog.imageData(item, sticker)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
    }
    if (bytes == null && sticker) {
        Text(item.name, style = MaterialTheme.typography.labelMedium, modifier = Modifier.size(120.dp))
    } else {
        AsyncImage(
            model = bytes,
            contentDescription = item.alt ?: item.name,
            modifier = Modifier.size(if (sticker) 120.dp else 40.dp),
        )
    }
}
