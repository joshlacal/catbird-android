package blue.catbird.feature.onboarding

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.domain.model.ProfileView
import blue.catbird.domain.model.StarterPackItem
import blue.catbird.theme.CatbirdCornerShapes
import blue.catbird.theme.CatbirdMotion
import blue.catbird.theme.CatbirdMotionTransitions
import blue.catbird.theme.LocalCatbirdMaterials
import blue.catbird.ui.components.AvatarImage
import blue.catbird.ui.components.CatbirdEmptyState
import blue.catbird.ui.components.CatbirdErrorState
import blue.catbird.ui.components.CatbirdInlineErrorBanner
import blue.catbird.ui.delight.BirdMood
import blue.catbird.ui.delight.BirdRole
import blue.catbird.ui.delight.CatbirdBirdCompanion
import blue.catbird.ui.delight.FeedbackMoment
import blue.catbird.ui.delight.rememberCatbirdFeedback

@Composable
fun OnboardingScreen(
    onFinished: () -> Unit,
    viewModel: OnboardingViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(uiState.isCompleted) {
        if (uiState.isCompleted) {
            onFinished()
        }
    }

    OnboardingContent(
        state = uiState,
        onPrevious = viewModel::previousStep,
        onNext = viewModel::nextStep,
        onFinished = viewModel::finishOnboarding,
        onInterest = viewModel::toggleInterest,
        onFollow = viewModel::toggleFollowUser,
        onFollowPack = viewModel::toggleFollowStarterPack,
        onSkip = viewModel::skipOnboarding,
        onRetry = viewModel::retryCurrentStep,
        onDismissActionError = viewModel::dismissActionError,
        onSelectStep = viewModel::goToStep,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OnboardingContent(
    state: OnboardingUiState,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onFinished: () -> Unit,
    onInterest: (String) -> Unit,
    onFollow: (String) -> Unit,
    onFollowPack: (String) -> Unit,
    onSkip: () -> Unit = onFinished,
    onRetry: () -> Unit = {},
    onDismissActionError: () -> Unit = {},
    onSelectStep: ((OnboardingStep) -> Unit)? = null,
) {
    val step = state.currentStep
    val isFinalStep = step == OnboardingStep.SUGGESTED_STARTER_PACKS
    val feedback = rememberCatbirdFeedback()
    val view = LocalView.current
    var maxVisitedOrdinal by rememberSaveable { mutableIntStateOf(step.ordinal) }
    if (step.ordinal > maxVisitedOrdinal) {
        maxVisitedOrdinal = step.ordinal
    }

    val forwardTransform = CatbirdMotionTransitions.stepContentTransform(forward = true)
    val backwardTransform = CatbirdMotionTransitions.stepContentTransform(forward = false)

    val handleStepJump: (OnboardingStep) -> Unit = { target ->
        if (onSelectStep != null) {
            onSelectStep(target)
        } else if (target.ordinal == step.ordinal - 1) {
            onPrevious()
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.background) {
                Box(
                    Modifier.fillMaxWidth().navigationBarsPadding().windowInsetsPadding(
                        WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal),
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Button(
                        onClick = if (isFinalStep) onFinished else onNext,
                        enabled = !state.isSaving,
                        shape = CatbirdCornerShapes.pill,
                        modifier =
                            Modifier
                                .widthIn(max = 680.dp)
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 12.dp)
                                .heightIn(min = 56.dp)
                                .testTag("onboarding_primary_cta"),
                    ) {
                        if (state.isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Text(
                                stringResource(R.string.onboarding_saving),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(start = 10.dp),
                            )
                        } else {
                            Text(
                                stringResource(if (isFinalStep) R.string.onboarding_start else R.string.onboarding_continue),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                modifier = Modifier.padding(start = 10.dp),
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        Box(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier.widthIn(max = 680.dp).fillMaxSize(),
            ) {
                StepHeader(
                    step = step,
                    maxVisitedOrdinal = maxVisitedOrdinal,
                    onPrevious = onPrevious,
                    onSelectStep = handleStepJump,
                    onSkip = onSkip,
                    skipEnabled = !state.isSaving,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
                state.actionError?.let { actionError ->
                    CatbirdInlineErrorBanner(
                        message = actionError,
                        onDismiss = onDismissActionError,
                        dismissContentDescription = stringResource(R.string.entry_dismiss_notice),
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                    )
                }
                AnimatedContent(
                    targetState = step,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    transitionSpec = {
                        if (targetState.ordinal >= initialState.ordinal) {
                            forwardTransform
                        } else {
                            backwardTransform
                        }
                    },
                    label = "Onboarding step transition",
                ) { animatedStep ->
                    LazyColumn(
                        state = rememberLazyListState(),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item(key = "step_heading_${animatedStep.name}") {
                            Text(
                                text = stepTitle(animatedStep),
                                style = MaterialTheme.typography.displaySmall,
                                modifier = Modifier.padding(bottom = 4.dp).semantics { heading() },
                            )
                        }
                        when (animatedStep) {
                            OnboardingStep.INTERESTS -> {
                                item {
                                    Text(
                                        stringResource(R.string.onboarding_choose_interests),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodyLarge,
                                    )
                                }
                                item {
                                    FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        state.availableInterests.forEach { category ->
                                            val selected = category.id in state.selectedInterests
                                            FilterChip(
                                                modifier = Modifier.heightIn(min = 48.dp),
                                                selected = selected,
                                                onClick = { onInterest(category.id) },
                                                label = { Text("${category.emoji}  ${category.label}") },
                                                leadingIcon =
                                                    if (selected) {
                                                        {
                                                            Icon(
                                                                Icons.Filled.Check,
                                                                contentDescription = null,
                                                                modifier = Modifier.size(16.dp),
                                                            )
                                                        }
                                                    } else {
                                                        null
                                                    },
                                                shape = if (selected) MaterialTheme.shapes.medium else CircleShape,
                                            )
                                        }
                                    }
                                }
                            }
                            OnboardingStep.SUGGESTED_ACCOUNTS -> {
                                if (state.isLoading || state.error != null || state.suggestedAccounts.isEmpty()) {
                                    item {
                                        SuggestionsStatus(
                                            loading = state.isLoading,
                                            error = state.error?.let { stringResource(R.string.onboarding_error_accounts) },
                                            emptyMessage = stringResource(R.string.onboarding_accounts_empty),
                                            onRetry = onRetry,
                                        )
                                    }
                                } else {
                                    items(state.suggestedAccounts, key = { it.did }, contentType = { "account" }) { profile ->
                                        val isFollowed = profile.did in state.followedDids
                                        SuggestedAccount(
                                            profile = profile,
                                            followed = isFollowed,
                                            inFlight = profile.did in state.inFlightFollowDids,
                                        ) {
                                            if (!isFollowed) {
                                                feedback.play(FeedbackMoment.FOLLOW, view = view)
                                            }
                                            onFollow(profile.did)
                                        }
                                    }
                                }
                            }
                            OnboardingStep.SUGGESTED_STARTER_PACKS -> {
                                if (state.isLoading || state.error != null || state.suggestedStarterPacks.isEmpty()) {
                                    item {
                                        SuggestionsStatus(
                                            loading = state.isLoading,
                                            error = state.error?.let { stringResource(R.string.onboarding_error_packs) },
                                            emptyMessage = stringResource(R.string.onboarding_packs_empty),
                                            onRetry = onRetry,
                                        )
                                    }
                                } else {
                                    items(state.suggestedStarterPacks, key = { it.uri }, contentType = { "pack" }) { pack ->
                                        val isPackFollowed = pack.uri in state.followedStarterPackUris
                                        SuggestedPack(
                                            pack = pack,
                                            followed = isPackFollowed,
                                            isFollowing = pack.uri in state.followingPackUris,
                                            onFollow = {
                                                if (!isPackFollowed) {
                                                    feedback.play(FeedbackMoment.FOLLOW, view = view)
                                                }
                                                onFollowPack(pack.uri)
                                            },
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

@Composable
private fun stepTitle(step: OnboardingStep): String =
    when (step) {
        OnboardingStep.INTERESTS -> stringResource(R.string.onboarding_interests)
        OnboardingStep.SUGGESTED_ACCOUNTS -> stringResource(R.string.onboarding_accounts)
        OnboardingStep.SUGGESTED_STARTER_PACKS -> stringResource(R.string.onboarding_packs)
    }

@Composable
private fun StepHeader(
    step: OnboardingStep,
    maxVisitedOrdinal: Int,
    onPrevious: () -> Unit,
    onSelectStep: (OnboardingStep) -> Unit,
    onSkip: () -> Unit,
    skipEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val progress = stringResource(R.string.entry_step_progress, step.ordinal + 1, OnboardingStep.entries.size)
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (step != OnboardingStep.INTERESTS) {
            IconButton(onClick = onPrevious) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.onboarding_back))
            }
        }
        Row(
            modifier =
                Modifier
                    .weight(1f)
                    .progressSemantics((step.ordinal + 1f) / OnboardingStep.entries.size)
                    .semantics { stateDescription = progress }
                    .testTag("onboarding_step_progress"),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OnboardingStep.entries.forEach { segment ->
                val isCurrent = segment == step
                val isCompleted = segment.ordinal < step.ordinal
                val canJump = !isCurrent && (isCompleted || segment.ordinal <= maxVisitedOrdinal)
                val segmentWeight by animateFloatAsState(
                    targetValue = if (isCurrent) 1.6f else 1f,
                    animationSpec = CatbirdMotion.spatialFast(),
                    label = "Step segment emphasis",
                )
                val segmentHeight by animateDpAsState(
                    targetValue = if (isCurrent) 7.dp else 6.dp,
                    animationSpec = CatbirdMotion.spatialFast(),
                    label = "Step segment height",
                )
                val color by animateColorAsState(
                    targetValue =
                        when {
                            isCurrent -> MaterialTheme.colorScheme.primary
                            isCompleted -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                            else -> MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                    animationSpec = CatbirdMotion.effectsDefault(),
                    label = "Step progress color",
                )
                val jumpLabel = stringResource(R.string.onboarding_step_jump, stepTitle(segment))
                val segmentModifier =
                    if (canJump) {
                        Modifier
                            .weight(segmentWeight)
                            .heightIn(min = 48.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = { onSelectStep(segment) })
                            .semantics { contentDescription = jumpLabel }
                            .testTag("onboarding_step_segment_${segment.ordinal}")
                    } else {
                        Modifier
                            .weight(segmentWeight)
                            .heightIn(min = 48.dp)
                            .testTag("onboarding_step_segment_${segment.ordinal}")
                    }
                Box(
                    modifier = segmentModifier,
                    contentAlignment = Alignment.Center,
                ) {
                    Spacer(
                        Modifier
                            .fillMaxWidth()
                            .height(segmentHeight)
                            .background(color, CircleShape),
                    )
                }
            }
        }
        TextButton(
            onClick = onSkip,
            enabled = skipEnabled,
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(stringResource(R.string.onboarding_skip))
        }
    }
}

@Composable
private fun SuggestionsStatus(
    loading: Boolean,
    error: String?,
    emptyMessage: String,
    onRetry: () -> Unit,
) {
    when {
        loading ->
            Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        error != null ->
            CatbirdErrorState(
                title = error,
                onRetry = onRetry,
                retryLabel = stringResource(R.string.onboarding_retry),
            )
        else ->
            CatbirdEmptyState(
                title = emptyMessage,
                companionSlot = {
                    CatbirdBirdCompanion(
                        size = 64.dp,
                        role = BirdRole.COMPANION,
                        mood = BirdMood.CURIOUS,
                    )
                },
            )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SuggestedAccount(
    profile: ProfileView,
    followed: Boolean,
    inFlight: Boolean,
    onFollow: () -> Unit,
) {
    val name = profile.displayName?.takeIf(String::isNotBlank) ?: profile.handle
    val cardMaterial = LocalCatbirdMaterials.current.glassSubtle
    val cardColor by animateColorAsState(
        targetValue =
            if (followed) {
                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f)
            } else {
                cardMaterial.containerColor
            },
        animationSpec = CatbirdMotion.effectsFast(),
        label = "Suggested account card color",
    )
    val buttonCorner by animateDpAsState(
        targetValue = if (followed) 14.dp else 24.dp,
        animationSpec = CatbirdMotion.spatialFast(),
        label = "Follow button corner radius",
    )
    val buttonContainerColor by animateColorAsState(
        targetValue =
            if (followed) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.primary
            },
        animationSpec = CatbirdMotion.effectsFast(),
        label = "Follow button container color",
    )
    val buttonContentColor by animateColorAsState(
        targetValue =
            if (followed) {
                MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                MaterialTheme.colorScheme.onPrimary
            },
        animationSpec = CatbirdMotion.effectsFast(),
        label = "Follow button content color",
    )
    val cardBorder =
        when {
            cardMaterial.isOpaqueFallback && followed -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
            cardMaterial.isOpaqueFallback -> cardMaterial.borderStroke()
            followed -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
            else -> null
        }

    Surface(
        color = cardColor,
        shape = MaterialTheme.shapes.large,
        tonalElevation = cardMaterial.tonalElevation,
        border = cardBorder,
    ) {
        FlowRow(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.align(Alignment.CenterVertically).padding(end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AvatarImage(profile.avatarUrl, displayName = name, size = 44.dp)
                Column {
                    Text(name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "@${profile.handle}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            FilledTonalButton(
                onClick = onFollow,
                enabled = !inFlight,
                shape = RoundedCornerShape(buttonCorner),
                colors =
                    ButtonDefaults.filledTonalButtonColors(
                        containerColor = buttonContainerColor,
                        contentColor = buttonContentColor,
                    ),
                modifier =
                    Modifier
                        .align(Alignment.CenterVertically)
                        .heightIn(min = 48.dp)
                        .testTag("onboarding_follow_button_${profile.did}"),
            ) {
                if (followed) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(stringResource(if (followed) R.string.onboarding_following else R.string.onboarding_follow))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SuggestedPack(
    pack: StarterPackItem,
    followed: Boolean,
    isFollowing: Boolean,
    onFollow: () -> Unit,
) {
    val cardMaterial = LocalCatbirdMaterials.current.glassSubtle
    val buttonCorner by animateDpAsState(
        targetValue = if (followed) 14.dp else 24.dp,
        animationSpec = CatbirdMotion.spatialFast(),
        label = "Pack follow button corner radius",
    )
    val buttonContainerColor by animateColorAsState(
        targetValue =
            if (followed) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.primary
            },
        animationSpec = CatbirdMotion.effectsFast(),
        label = "Pack follow button container color",
    )
    val buttonContentColor by animateColorAsState(
        targetValue =
            if (followed) {
                MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                MaterialTheme.colorScheme.onPrimary
            },
        animationSpec = CatbirdMotion.effectsFast(),
        label = "Pack follow button content color",
    )

    Surface(
        color = cardMaterial.containerColor,
        shape = MaterialTheme.shapes.large,
        tonalElevation = cardMaterial.tonalElevation,
        border = if (cardMaterial.isOpaqueFallback) cardMaterial.borderStroke() else null,
    ) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(pack.name, style = MaterialTheme.typography.titleLarge)
            pack.description?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    pluralStringResource(R.plurals.onboarding_joined, pack.joinedCount, pack.joinedCount),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.align(Alignment.CenterVertically).padding(end = 8.dp),
                )
                FilledTonalButton(
                    onClick = onFollow,
                    enabled = !followed && !isFollowing,
                    shape = RoundedCornerShape(buttonCorner),
                    colors =
                        ButtonDefaults.filledTonalButtonColors(
                            containerColor = buttonContainerColor,
                            contentColor = buttonContentColor,
                            disabledContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                            disabledContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        ),
                    modifier =
                        Modifier
                            .align(Alignment.CenterVertically)
                            .heightIn(min = 48.dp)
                            .testTag("onboarding_pack_follow_button_${pack.uri}"),
                ) {
                    if (isFollowing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        if (followed) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(stringResource(if (followed) R.string.onboarding_pack_added else R.string.onboarding_follow_pack))
                    }
                }
            }
        }
    }
}
