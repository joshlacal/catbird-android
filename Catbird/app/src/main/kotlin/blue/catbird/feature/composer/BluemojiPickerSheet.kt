package blue.catbird.feature.composer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import blue.catbird.data.bluemoji.BLUEMOJI_CREATE_SCOPE
import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.data.bluemoji.BluemojiPage
import blue.catbird.data.bluemoji.BluemojiPlacement
import blue.catbird.data.bluemoji.BluemojiUploadAccess
import blue.catbird.data.bluemoji.BluemojiUploadException
import blue.catbird.data.bluemoji.BluemojiUploadFailure
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.util.InAppBrowser
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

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
    LaunchedEffect(did, allowUpload) {
        canUpload = allowUpload && did != null && catalog.uploadAccess(did) != BluemojiUploadAccess.UNAVAILABLE
    }
    val guard = remember(did, allowUpload) { BluemojiUploadGuard() }
    BluemojiGuardedSheet(guard, uploading, onDismiss) {
        BluemojiPickerPages(
            did = did,
            allowUpload = allowUpload,
            upload = { account, cancel ->
                BluemojiUploadForm(
                    guard = guard,
                    allowSticker = allowSticker,
                    authorize = {
                        when (catalog.uploadAccess(account)) {
                            BluemojiUploadAccess.GRANTED -> true
                            BluemojiUploadAccess.REQUEST_CREATE -> {
                                check(viewModel.auth.currentAuthenticatedDidOrNull() == account)
                                val url = viewModel.auth.beginGatewayScopeUpgrade(listOf(BLUEMOJI_CREATE_SCOPE)).getOrThrow()
                                InAppBrowser.openUrl(context, url, useInApp = true)
                                false
                            }
                            BluemojiUploadAccess.UNAVAILABLE -> throw BluemojiUploadException(BluemojiUploadFailure.PERMISSION)
                        }
                    },
                    publish = { name, alt, image, sticker -> catalog.upload(account, name, alt, image, sticker) },
                    uploading = uploading,
                    onUploading = { uploading = it },
                    onCancel = cancel,
                    onPublished = onSelect,
                )
            },
            browse = { add ->
                BluemojiPickerContent(
                    did = did,
                    allowSticker = allowSticker,
                    search = catalog::search,
                    onSelect = onSelect,
                    onDismiss = onDismiss,
                    onAdd = if (canUpload) add else null,
                )
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BluemojiGuardedSheet(
    guard: BluemojiUploadGuard,
    uploading: Boolean,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val mayDismiss by rememberUpdatedState { !uploading && guard.mayLeave() }
    ModalBottomSheet(
        onDismissRequest = { if (mayDismiss()) onDismiss() },
        sheetState =
            rememberModalBottomSheetState(
                skipPartiallyExpanded = true,
                confirmValueChange = { it != SheetValue.Hidden || mayDismiss() },
            ),
        content = content,
    )
}

@Composable
internal fun BluemojiPickerPages(
    did: String?,
    allowUpload: Boolean,
    upload: @Composable (String, () -> Unit) -> Unit,
    browse: @Composable (() -> Unit) -> Unit,
) {
    key(did, allowUpload) {
        var adding by rememberSaveable { mutableStateOf(false) }
        val state = rememberSaveableStateHolder()
        if (adding && allowUpload && did != null) {
            upload(did) { adding = false }
        } else {
            // Preserve the search while publishing, but never restore a cancelled upload.
            state.SaveableStateProvider("browse") {
                browse { adding = true }
            }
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
            supportingText = { Text("Searches and image requests go to moji.blue.") },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (did != null) {
                ScopeChip("My collection", mine) { mine = !mine }
            }
            if (allowSticker) {
                ScopeChip("Stickers", stickers) { stickers = !stickers }
            }
        }
        key(query.trim(), repo) {
            BluemojiResults(query.trim(), repo, stickers, search, onSelect, imageModel)
        }
    }
}

@Composable
private fun ColumnScope.BluemojiResults(
    query: String,
    repo: String?,
    stickers: Boolean,
    search: suspend (String, String?, String?) -> BluemojiPage,
    onSelect: (BluemojiItem, Boolean) -> Unit,
    imageModel: (BluemojiItem) -> Any,
) {
    val focusManager = LocalFocusManager.current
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
    val duplicates =
        remember(entries, stickers) {
            visible.groupBy { it.name }.filterValues { matches -> matches.map { it.did }.distinct().size > 1 }
        }
    val tileWidth = if (duplicates.isNotEmpty() && LocalDensity.current.fontScale > 1.3f) 128.dp else 88.dp
    LazyVerticalGrid(
        columns = GridCells.Adaptive(tileWidth),
        state = grid,
        modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp).weight(1f, fill = false),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                when {
                    query.isNotBlank() -> "Search results"
                    repo != null -> "My collection"
                    else -> "Trending"
                },
                style = MaterialTheme.typography.titleMedium,
            )
        }
        items(visible, key = { it.uri }) { item ->
            val action = if (stickers) "Attach sticker" else "Choose Bluemoji"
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
                    duplicates[item.name]?.let { matches -> BluemojiCreator(item, matches) }
                }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            BluemojiPagingFooter(loading, failed, visible.isEmpty(), cursor != null, stickers) { request++ }
        }
    }
}

@Composable
private fun BluemojiCreator(
    item: BluemojiItem,
    matches: List<BluemojiItem>,
) {
    val suffix = item.did.takeLast(6)
    val ambiguous = matches.any { it.did != item.did && it.did.endsWith(suffix) }
    Text(
        if (ambiguous) "#${matches.indexOf(item) + 1} …$suffix" else "…$suffix",
        style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Ltr),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.clearAndSetSemantics { contentDescription = "Creator ${item.did}" },
    )
}

@Composable
private fun BluemojiPagingFooter(
    loading: Boolean,
    failed: Boolean,
    empty: Boolean,
    hasMore: Boolean,
    stickers: Boolean,
    onRequest: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when {
            loading -> CircularProgressIndicator()
            failed -> Text("Couldn’t load Bluemoji. Check your connection.")
            empty && !hasMore ->
                Text(
                    if (stickers) "No stickers here. Try another search." else "No Bluemoji found.",
                )
        }
        if (!loading && (failed || hasMore)) {
            TextButton(
                onClick = onRequest,
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
            ) { Text(if (failed) "Retry" else "Load more") }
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
    onRemoveBluemoji: (BluemojiPlacement) -> Unit = {},
    loadImage: (suspend (BluemojiItem, Boolean) -> ByteArray)? = null,
    modifier: Modifier = Modifier,
) {
    val loader = loadImage ?: hiltViewModel<BluemojiPickerViewModel>().catalog::imageData
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (post.bluemojiPlacements.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(post.bluemojiPlacements, key = { "${it.item.uri}:${it.start}" }) { placement ->
                    InputChip(
                        selected = false,
                        onClick = { onRemoveBluemoji(placement) },
                        label = {
                            Text(
                                text = placement.item.name,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        avatar = {
                            BluemojiDraftImage(
                                item = placement.item,
                                sticker = false,
                                load = loader,
                                inlineSize = 24.dp,
                            )
                        },
                        trailingIcon = {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Remove ${placement.item.name}",
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors =
                            InputChipDefaults.inputChipColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                labelColor = MaterialTheme.colorScheme.onSurface,
                                trailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        border =
                            InputChipDefaults.inputChipBorder(
                                enabled = true,
                                selected = false,
                                borderColor = MaterialTheme.colorScheme.outlineVariant,
                            ),
                        modifier =
                            Modifier
                                .heightIn(min = 48.dp)
                                .testTag("bluemoji_chip_${placement.start}"),
                    )
                }
            }
        }
        post.bluemojiSticker?.let { sticker ->
            BluemojiDraftSticker(sticker, onRemoveSticker, loader)
        }
        Text(
            BLUEMOJI_DRAFT_NOTICE,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun BluemojiDraftSticker(
    item: BluemojiItem,
    onRemove: () -> Unit,
    load: suspend (BluemojiItem, Boolean) -> ByteArray,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f, fill = false)) {
            BluemojiDraftImage(item, sticker = true, load)
        }
        IconButton(onClick = onRemove, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Default.Close, "Remove sticker")
        }
    }
}

@Composable
private fun BluemojiDraftImage(
    item: BluemojiItem,
    sticker: Boolean,
    load: suspend (BluemojiItem, Boolean) -> ByteArray,
    inlineSize: Dp = 40.dp,
) {
    // Publication can precede indexing. The catalog already has the freshly uploaded bytes.
    val result by produceState<Result<ByteArray>?>(null, item, sticker) {
        value =
            runCatching { load(item, sticker) }
                .onFailure { if (it is CancellationException || it !is Exception) throw it }
    }
    when {
        sticker && result == null ->
            Box(Modifier.size(120.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp))
            }
        sticker && result?.isFailure == true ->
            Text(
                item.name,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
            )
        else ->
            AsyncImage(
                model = result?.getOrNull(),
                contentDescription = item.alt ?: item.name,
                modifier = Modifier.size(if (sticker) 120.dp else inlineSize),
            )
    }
}
