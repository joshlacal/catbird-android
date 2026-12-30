package blue.catbird.feature.composer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.feature.composer.drafts.DraftsSheet
import blue.catbird.feature.composer.drafts.IncompleteDraftDialog
import blue.catbird.feature.composer.state.ComposerAction

@Composable
internal fun ComposerContextCardsHost(
    viewModel: PostComposerViewModel,
    onSaveDraftFromError: () -> Unit,
) {
    val banners by viewModel.bannersState.collectAsStateWithLifecycle(
        initialValue = viewModel.uiState.value.toBannersState(),
    )
    banners.error?.let { errorMessage ->
        ComposerErrorBannerCard(
            errorMessage = errorMessage,
            banners = banners,
            viewModel = viewModel,
            onSaveDraftFromError = onSaveDraftFromError,
        )
    }
    ComposerTargetAndDraftBanners(banners = banners, viewModel = viewModel)
    ComposerReplyContextCard(banners = banners)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ComposerErrorBannerCard(
    errorMessage: String,
    banners: ComposerBannersState,
    viewModel: PostComposerViewModel,
    onSaveDraftFromError: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("composer_error_banner"),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Text(
                text = errorMessage,
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (banners.canPost) {
                    FilledTonalButton(
                        onClick = viewModel::publish,
                        enabled = !banners.isPosting,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(stringResource(R.string.composer_try_again), fontWeight = FontWeight.SemiBold)
                    }
                }
                if (banners.canQueueOffline && banners.canPost) {
                    Button(
                        onClick = viewModel::queuePostOffline,
                        enabled = !banners.isPosting,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(stringResource(R.string.composer_queue_offline), fontWeight = FontWeight.SemiBold)
                    }
                }
                if (!banners.hasUnresolvedPhotos && !banners.isReplying && banners.hasContent) {
                    OutlinedButton(
                        onClick = onSaveDraftFromError,
                        enabled = !banners.isSavingDraft && !banners.isPosting,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(stringResource(R.string.composer_save_draft))
                    }
                }
                TextButton(
                    onClick = viewModel::dismissError,
                    shape = CircleShape,
                ) {
                    Text(
                        text = stringResource(R.string.entry_dismiss_notice),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ComposerTargetAndDraftBanners(
    banners: ComposerBannersState,
    viewModel: PostComposerViewModel,
) {
    if (banners.targetFetchFailed) {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .testTag("composer_target_error_card"),
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = banners.targetFetchError ?: stringResource(R.string.composer_couldn_t_load_the_original_post),
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    FilledTonalButton(
                        onClick = viewModel::retryTargetFetch,
                        enabled = !banners.isLoadingTarget,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(stringResource(R.string.composer_try_again), fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = viewModel::detachUnavailableTarget,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(stringResource(R.string.composer_post_as_new_post))
                    }
                }
            }
        }
    }

    if (banners.autosaveDisabledForLimit && !banners.hasUnresolvedPhotos) {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.composer_draft_limit_reached_autosave_paused),
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = viewModel::openDrafts) {
                    Text(stringResource(R.string.composer_manage_drafts), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    if (banners.missingAltWarning) {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.composer_alt_text_is_required_for_all),
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun ComposerReplyContextCard(banners: ComposerBannersState) {
    if (banners.targetAuthorHandle != null && banners.isReplying) {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = stringResource(R.string.composer_replying_to, banners.targetAuthorHandle.orEmpty()),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                val targetText = banners.targetText
                if (!targetText.isNullOrBlank()) {
                    Text(
                        text = targetText,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun ComposerOverlaysHost(
    viewModel: PostComposerViewModel,
    captionSheetPostId: String?,
    onDismissCaptionSheet: () -> Unit,
    onPickCaptionFile: (String) -> Unit,
    editingAltTarget: AltTextTarget?,
    editingAltText: String,
    onDismissAltTarget: () -> Unit,
    pendingDraftAction: BluemojiDraftAction?,
    onClearPendingDraftAction: () -> Unit,
    showCancelPrompt: Boolean,
    onDismissCancelPrompt: () -> Unit,
    onClose: () -> Unit,
    confirmDraftAction: (String, () -> Unit, Boolean) -> Unit,
    showBluemoji: Boolean,
    onDismissBluemoji: () -> Unit,
    postToDeleteId: String?,
    onDismissPostToDelete: () -> Unit,
    showInteractionSettings: Boolean,
    onDismissInteractionSettings: () -> Unit,
    showLanguageSheet: Boolean,
    onDismissLanguageSheet: () -> Unit,
    showSelfLabelSheet: Boolean,
    onDismissSelfLabelSheet: () -> Unit,
) {
    val overlayTriggers by viewModel.overlayTriggerState.collectAsStateWithLifecycle(
        initialValue = viewModel.uiState.value.toOverlayTriggerState(),
    )

    ComposerPrimaryDialogsHost(
        viewModel = viewModel,
        editingAltTarget = editingAltTarget,
        editingAltText = editingAltText,
        onDismissAltTarget = onDismissAltTarget,
        pendingDraftAction = pendingDraftAction,
        onClearPendingDraftAction = onClearPendingDraftAction,
        showCancelPrompt = showCancelPrompt,
        onDismissCancelPrompt = onDismissCancelPrompt,
        onClose = onClose,
        hasIncompleteDraft = overlayTriggers.hasIncompleteDraft,
        postToDeleteId = postToDeleteId,
        onDismissPostToDelete = onDismissPostToDelete,
    )

    ComposerModalSheetsHost(
        viewModel = viewModel,
        captionSheetPostId = captionSheetPostId,
        onDismissCaptionSheet = onDismissCaptionSheet,
        onPickCaptionFile = onPickCaptionFile,
        showDraftsSheet = overlayTriggers.showDraftsSheet,
        confirmDraftAction = confirmDraftAction,
        showBluemoji = showBluemoji,
        onDismissBluemoji = onDismissBluemoji,
        showGifPicker = overlayTriggers.showGifPicker,
        showInteractionSettings = showInteractionSettings,
        onDismissInteractionSettings = onDismissInteractionSettings,
        showLanguageSheet = showLanguageSheet,
        onDismissLanguageSheet = onDismissLanguageSheet,
        showSelfLabelSheet = showSelfLabelSheet,
        onDismissSelfLabelSheet = onDismissSelfLabelSheet,
    )
}

@Composable
private fun ComposerPrimaryDialogsHost(
    viewModel: PostComposerViewModel,
    editingAltTarget: AltTextTarget?,
    editingAltText: String,
    onDismissAltTarget: () -> Unit,
    pendingDraftAction: BluemojiDraftAction?,
    onClearPendingDraftAction: () -> Unit,
    showCancelPrompt: Boolean,
    onDismissCancelPrompt: () -> Unit,
    onClose: () -> Unit,
    hasIncompleteDraft: Boolean,
    postToDeleteId: String?,
    onDismissPostToDelete: () -> Unit,
) {
    editingAltTarget?.let { target ->
        if (target is AltTextTarget.Image) {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            PhotoDescriptionDialog(
                thread = uiState.threadState,
                postId = target.postId,
                imageId = target.imageId,
                onSave = viewModel::dispatch,
                onDismiss = onDismissAltTarget,
            )
        } else {
            AltTextDialog(
                initialText = editingAltText,
                label = target.label,
                onSave = { alt ->
                    if (target is AltTextTarget.Video) {
                        viewModel.dispatch(ComposerAction.SetVideoAlt(target.postId, alt))
                    } else {
                        viewModel.dispatch(ComposerAction.SetGifAlt(target.postId, alt))
                    }
                    onDismissAltTarget()
                },
                onDismissRequest = onDismissAltTarget,
            )
        }
    }

    pendingDraftAction?.let { action ->
        BluemojiDraftWarning(
            label = action.label,
            switching = action.switching,
            onConfirm = {
                onClearPendingDraftAction()
                action.proceed()
            },
            onDismiss = onClearPendingDraftAction,
        )
    }

    if (showCancelPrompt) {
        ComposerCancelPromptDialog(
            viewModel = viewModel,
            onDismissCancelPrompt = onDismissCancelPrompt,
            onClose = onClose,
        )
    }

    if (hasIncompleteDraft) {
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        uiState.incompleteDraft?.let { summary ->
            IncompleteDraftDialog(
                hasText = summary.draft.posts.any { it.text.isNotBlank() },
                onCopy = viewModel::copyIncompleteDraftText,
                onCancel = viewModel::dismissIncompleteDraft,
            )
        }
    }

    postToDeleteId?.let { postId ->
        AlertDialog(
            onDismissRequest = onDismissPostToDelete,
            title = { Text(stringResource(R.string.composer_discard_post)) },
            text = { Text(stringResource(R.string.composer_this_post_has_content_that_will)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.dispatch(ComposerAction.RemovePost(postId))
                        onDismissPostToDelete()
                    },
                ) {
                    Text(stringResource(R.string.photo_import_discard), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissPostToDelete) {
                    Text(stringResource(R.string.photo_import_edit))
                }
            },
        )
    }
}

@Composable
private fun ComposerCancelPromptDialog(
    viewModel: PostComposerViewModel,
    onDismissCancelPrompt: () -> Unit,
    onClose: () -> Unit,
) {
    // Autosave can mark a draft clean while its Bluemoji selections still exist only here.
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val hasBluemoji = uiState.threadState.posts.any { it.hasBluemoji }
    val unresolved = uiState.threadState.hasUnresolvedPhotos
    when {
        unresolved -> {
            AlertDialog(
                onDismissRequest = onDismissCancelPrompt,
                title = { Text(stringResource(R.string.photo_import_exit)) },
                text = { Text(stringResource(R.string.photo_import_save)) },
                confirmButton = {
                    TextButton(onClick = onDismissCancelPrompt) { Text(stringResource(R.string.photo_import_edit)) }
                },
                dismissButton = {
                    TextButton(onClick = onClose) { Text(stringResource(R.string.photo_import_discard)) }
                },
            )
        }

        uiState.isReplying -> {
            DiscardReplyDialog(
                onDiscard = {
                    onDismissCancelPrompt()
                    onClose()
                },
                onKeepEditing = onDismissCancelPrompt,
            )
        }

        hasBluemoji -> {
            val unsaved = uiState.threadState.isDirty
            BluemojiDraftWarning(
                label = if (unsaved) "Save draft" else "Close draft",
                onConfirm = {
                    onDismissCancelPrompt()
                    if (unsaved) viewModel.saveDraft(closeOnSuccess = true) else onClose()
                },
                onDiscard = if (unsaved) onClose else null,
                onDismiss = onDismissCancelPrompt,
                saving = uiState.isSavingDraft,
            )
        }

        else -> {
            AlertDialog(
                onDismissRequest = { if (!uiState.isSavingDraft) onDismissCancelPrompt() },
                title = {
                    Text(
                        if (uiState.threadState.draftId != null) {
                            stringResource(R.string.composer_save_changes)
                        } else {
                            stringResource(R.string.composer_save_draft_2)
                        },
                    )
                },
                text = { Text(stringResource(R.string.composer_you_can_save_this_post_as)) },
                confirmButton = {
                    TextButton(
                        enabled = !uiState.isSavingDraft,
                        onClick = {
                            onDismissCancelPrompt()
                            viewModel.saveDraft(closeOnSuccess = true)
                        },
                    ) {
                        Text(
                            if (uiState.isSavingDraft) {
                                stringResource(R.string.live_saving)
                            } else {
                                stringResource(R.string.common_save)
                            },
                        )
                    }
                },
                dismissButton = {
                    TextButton(
                        enabled = !uiState.isSavingDraft,
                        onClick = {
                            onDismissCancelPrompt()
                            onClose()
                        },
                    ) {
                        Text(stringResource(R.string.photo_import_discard), color = MaterialTheme.colorScheme.error)
                    }
                },
            )
        }
    }
}

@Composable
private fun ComposerModalSheetsHost(
    viewModel: PostComposerViewModel,
    captionSheetPostId: String?,
    onDismissCaptionSheet: () -> Unit,
    onPickCaptionFile: (String) -> Unit,
    showDraftsSheet: Boolean,
    confirmDraftAction: (String, () -> Unit, Boolean) -> Unit,
    showBluemoji: Boolean,
    onDismissBluemoji: () -> Unit,
    showGifPicker: Boolean,
    showInteractionSettings: Boolean,
    onDismissInteractionSettings: () -> Unit,
    showLanguageSheet: Boolean,
    onDismissLanguageSheet: () -> Unit,
    showSelfLabelSheet: Boolean,
    onDismissSelfLabelSheet: () -> Unit,
) {
    val configuration = LocalConfiguration.current

    captionSheetPostId?.let { postId ->
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val captionVideo =
            uiState.threadState.posts
                .firstOrNull { it.id == postId }
                ?.video
        if (captionVideo != null) {
            VideoCaptionsSheet(
                captions = captionVideo.captions,
                defaultLanguage =
                    uiState.threadState.languages.firstOrNull()
                        ?: configuration.locales[0].language.ifBlank { "en" },
                error = uiState.captionError,
                onPickFile = onPickCaptionFile,
                onRemove = { lang -> viewModel.removeVideoCaption(postId, lang) },
                onDismiss = onDismissCaptionSheet,
            )
        }
    }

    if (showDraftsSheet) {
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        DraftsSheet(
            state = uiState.draftsPanelState,
            hasUnsavedEdits = uiState.hasUnsavedDraftEdits,
            pendingDraftSelection = uiState.pendingDraftSelection,
            isSavingDraft = uiState.isSavingDraft,
            onRetry = viewModel::loadDrafts,
            onDraftSelected = { draft ->
                if (uiState.hasUnsavedDraftEdits) {
                    viewModel.selectDraft(draft)
                } else {
                    viewModel.closeDrafts()
                    confirmDraftAction("Switch drafts", { viewModel.selectDraft(draft) }, true)
                }
            },
            onSaveAndSwitch = viewModel::saveAndSwitchDraft,
            onDiscardAndSwitch = viewModel::discardAndSwitchDraft,
            onCancelSwitch = viewModel::cancelPendingDraftSwitch,
            onDeleteDraft = viewModel::deleteDraft,
            onDismiss = viewModel::closeDrafts,
        )
    }

    if (showBluemoji) {
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        BluemojiPickerSheet(
            did = uiState.userDid,
            allowSticker = uiState.activePost.canAddSticker && !(uiState.isQuoting && uiState.threadState.activePostIndex == 0),
            onSelect = { item, sticker ->
                viewModel.selectBluemoji(item, sticker)
                onDismissBluemoji()
            },
            onDismiss = onDismissBluemoji,
        )
    }

    if (showGifPicker) {
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        GifPickerSheet(
            state = uiState.gifPanelState,
            onQueryChange = viewModel::onGifQueryChanged,
            onLoadMore = viewModel::loadMoreGifs,
            onRetry = viewModel::retryGifs,
            onGifSelected = viewModel::selectGif,
            onDismiss = viewModel::closeGifPicker,
        )
    }

    if (showInteractionSettings) {
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        PostInteractionSettingsSheet(
            settings = uiState.threadState.threadgate,
            quotesDisabled = uiState.threadState.quotesDisabled,
            myLists = uiState.myLists,
            isDirty = uiState.isInteractionSettingsDirty,
            replySettingsDisabled = uiState.isReplying,
            onChange = { tg, qd ->
                viewModel.dispatch(ComposerAction.SetThreadgate(tg))
                viewModel.dispatch(ComposerAction.SetQuotesDisabled(qd))
            },
            onSave = { persistAsDefault ->
                viewModel.saveInteractionSettings(persistAsDefault)
                onDismissInteractionSettings()
            },
            onDismiss = onDismissInteractionSettings,
        )
    }

    if (showLanguageSheet) {
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        LanguageSheet(
            current = uiState.threadState.languages,
            history = uiState.postLanguageHistory,
            onSave = { languages, useForNewPosts ->
                viewModel.applyLanguages(languages, useForNewPosts)
                onDismissLanguageSheet()
            },
            onDismiss = onDismissLanguageSheet,
        )
    }

    if (showSelfLabelSheet) {
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        SelfLabelSheet(
            current = uiState.activePost.labels,
            onSave = { labels ->
                viewModel.dispatch(ComposerAction.SetLabels(uiState.activePost.id, labels))
                onDismissSelfLabelSheet()
            },
            onDismiss = onDismissSelfLabelSheet,
        )
    }
}
