package blue.catbird.feature.profile.live

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MimeTypes
import blue.catbird.R
import blue.catbird.services.live.LiveStatusResolver
import blue.catbird.ui.adaptive.CatbirdModalBottomSheet
import blue.catbird.ui.video.LocalFeedPlaybackCoordinator
import blue.catbird.ui.video.VideoFullscreenDialog
import blue.catbird.ui.video.pip.LocalVideoPipManager
import coil3.compose.AsyncImage
import java.time.Instant
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileLiveSurface(
    did: String,
    sheet: ProfileLiveSheet,
    onDismiss: () -> Unit,
    onUpdated: () -> Unit,
    model: ProfileLiveViewModel = hiltViewModel(key = "profile-live-$did"),
) {
    when (sheet) {
        ProfileLiveSheet.Editor -> {
            val editor by model.editorState.collectAsStateWithLifecycle()
            val presentation = rememberSaveable(did) { UUID.randomUUID().toString() }
            val state = editor.takeIf { it.presentation == presentation } ?: LiveEditorState()
            LaunchedEffect(did, presentation) { model.loadStatus(did, presentation) }
            LaunchedEffect(state.finished) {
                if (state.finished) {
                    onUpdated()
                    onDismiss()
                }
            }
            CatbirdModalBottomSheet(onDismissRequest = { if (!state.saving) onDismiss() }) {
                LiveStatusEditor(
                    state = state,
                    onPublish = { url, duration -> model.publish(did, url, duration) },
                    onStop = { model.stop(did) },
                    onReload = { model.loadStatus(did, presentation, reload = true) },
                )
            }
        }
        ProfileLiveSheet.Videos -> {
            val state by model.listState.collectAsStateWithLifecycle()
            var playing by rememberSaveable(did) { mutableStateOf<String?>(null) }
            LaunchedEffect(did) { model.loadRecordings(did, refresh = true) }
            CatbirdModalBottomSheet(onDismissRequest = onDismiss) {
                StreamplaceVideoList(
                    state = state,
                    onMore = { model.loadRecordings(did) },
                    onRefresh = { model.loadRecordings(did, refresh = true) },
                    onPlay = { playing = it.uri },
                )
            }
            state.rows.firstOrNull { it.uri == playing }?.let { video ->
                val playback = LocalFeedPlaybackCoordinator.current
                val pip = LocalVideoPipManager.current
                DisposableEffect(video.uri) {
                    onDispose {
                        if (pip?.state?.value?.let { it.inPip || it.handoffPending } != true) playback.releasePlayer(video.uri)
                    }
                }
                VideoFullscreenDialog(
                    playerKey = video.uri,
                    mediaUri = video.playlist,
                    alt = video.title,
                    coordinator = playback,
                    mimeType = MimeTypes.APPLICATION_M3U8,
                    onDismiss = { playing = null },
                )
            }
        }
    }
}

@Composable
internal fun LiveStatusEditor(
    state: LiveEditorState,
    onPublish: (String, Int) -> Unit,
    onStop: () -> Unit,
    onReload: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.live_title), style = MaterialTheme.typography.headlineSmall)
        if (state.loading) {
            CircularWavyProgressIndicator()
            return@Column
        }
        state.error?.let { error ->
            Text(error, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = onReload) { Text(stringResource(R.string.live_reload)) }
        }
        if (state.mustReload) return@Column
        val active = state.previous?.isActive(Instant.now()) == true
        var url by rememberSaveable(state.previous?.cid?.value) { mutableStateOf(state.previous?.url.orEmpty()) }
        var minutes by rememberSaveable(state.previous?.cid?.value) {
            mutableStateOf(
                state.previous
                    ?.record
                    ?.durationMinutes
                    ?.toInt()
                    ?.takeIf { it in ProfileLiveRepository.durations } ?: 60,
            )
        }
        var confirmStop by rememberSaveable { mutableStateOf(false) }
        val valid = LiveStatusResolver.streamHost(url.trim()) != null
        LiveUrlField(url, valid, enabled = !state.saving) { url = it }
        LiveDurationPicker(minutes, enabled = !state.saving) { minutes = it }
        Button(onClick = { onPublish(url, minutes) }, enabled = valid && !state.saving) {
            Text(
                if (state.saving) {
                    stringResource(R.string.live_saving)
                } else if (active) {
                    stringResource(R.string.live_update)
                } else {
                    stringResource(R.string.live_publish)
                },
            )
        }
        if (active) TextButton(onClick = { confirmStop = true }, enabled = !state.saving) { Text(stringResource(R.string.live_end)) }
        if (confirmStop) {
            AlertDialog(
                onDismissRequest = { confirmStop = false },
                title = { Text(stringResource(R.string.live_end_title)) },
                text = { Text(stringResource(R.string.live_end_body)) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmStop = false
                        onStop()
                    }) { Text(stringResource(R.string.live_end_confirm)) }
                },
                dismissButton = { TextButton(onClick = { confirmStop = false }) { Text(stringResource(android.R.string.cancel)) } },
            )
        }
    }
}

@Composable
private fun LiveUrlField(
    url: String,
    valid: Boolean,
    enabled: Boolean,
    onChange: (String) -> Unit,
) {
    val invalid = url.isNotBlank() && !valid
    val help = if (invalid) stringResource(R.string.live_link_error) else LiveStatusResolver.DEFAULT_ALLOWED_DOMAINS.joinToString(", ")
    OutlinedTextField(
        value = url,
        onValueChange = onChange,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text(stringResource(R.string.live_link)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        isError = invalid,
        supportingText = { Text(help) },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LiveDurationPicker(
    selected: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
) {
    Text(stringResource(R.string.live_duration), style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ProfileLiveRepository.durations.forEach { duration ->
            val minutes = duration < 60
            val unit = if (minutes) R.string.live_minutes else R.string.live_hours
            val count = if (minutes) duration else duration / 60
            FilterChip(
                selected = duration == selected,
                onClick = { onSelect(duration) },
                enabled = enabled,
                label = { Text(stringResource(unit, count)) },
            )
        }
    }
}

@Composable
internal fun StreamplaceVideoList(
    state: RecordingListState,
    onMore: () -> Unit,
    onRefresh: () -> Unit,
    onPlay: (StreamRecording) -> Unit,
) {
    LazyColumn(Modifier.fillMaxWidth()) {
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    stringResource(R.string.streamplace_videos),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.headlineSmall,
                )
                TextButton(onClick = onRefresh, enabled = !state.loading) { Text(stringResource(R.string.streamplace_refresh)) }
            }
        }
        items(state.rows, key = { it.uri }) { video ->
            ListItem(
                headlineContent = { Text(video.title.ifBlank { stringResource(R.string.streamplace_untitled) }) },
                supportingContent = {
                    Column {
                        video.durationSeconds?.let {
                            Text(
                                android.text.format.DateUtils
                                    .formatElapsedTime(it),
                            )
                        }
                        video.description?.takeIf { it.isNotBlank() }?.let { Text(it, maxLines = 2) }
                    }
                },
                leadingContent =
                    video.thumbnail?.let { url ->
                        {
                            AsyncImage(
                                url,
                                null,
                                modifier = Modifier.size(64.dp).clip(MaterialTheme.shapes.small),
                                contentScale = ContentScale.Crop,
                            )
                        }
                    },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { onPlay(video) },
            )
        }
        item {
            Column(Modifier.padding(16.dp)) {
                when {
                    state.loading -> CircularWavyProgressIndicator()
                    state.error != null -> {
                        Text(state.error, color = MaterialTheme.colorScheme.error)
                        val retry = if (state.rows.isEmpty() || state.cursor == null) onRefresh else onMore
                        TextButton(onClick = retry) { Text(stringResource(R.string.streamplace_retry)) }
                    }
                    state.loaded && state.rows.isEmpty() && state.cursor == null -> Text(stringResource(R.string.streamplace_empty))
                    state.cursor != null -> TextButton(onClick = onMore) { Text(stringResource(R.string.streamplace_more)) }
                }
            }
        }
    }
}
