package blue.catbird.ui.lightbox

import android.Manifest
import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.theme.CatbirdMotionIntent
import blue.catbird.theme.CatbirdMotionSpecs
import blue.catbird.theme.CatbirdMotionTransitions
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.ui.adaptive.TabletopContainer
import blue.catbird.ui.adaptive.currentDevicePosture
import blue.catbird.ui.components.AltTextButton
import coil3.imageLoader
import coil3.request.ImageRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableImageState
import kotlin.math.abs

object LightboxPrefetcher {
    fun prefetch(
        context: Context,
        uris: List<String>,
    ) {
        val loader = context.imageLoader
        for (uri in uris) {
            if (uri.isNotBlank()) {
                loader.enqueue(
                    ImageRequest
                        .Builder(context)
                        .data(uri)
                        .build(),
                )
            }
        }
    }
}

@Composable
fun LightboxHost(
    controller: LightboxController = LocalLightboxController.current,
    viewModel: LightboxViewModel = hiltViewModel(),
) {
    val currentRequest by controller.current.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()

    if (currentRequest != null) {
        val request = currentRequest!!
        key(request) {
            LightboxOverlay(
                request = request,
                onClose = { controller.close() },
                onSave = { uri -> viewModel.saveImage(uri) },
                onShare = { uri -> viewModel.shareImage(uri) },
                onShowPermissionError = {
                    viewModel.showMessage("Images cannot be saved unless permission is granted.")
                },
                snackbarMessage = snackbarMessage,
                onConsumeSnackbar = { viewModel.consumeSnackbar() },
            )
        }
    }
}

@Composable
fun LightboxOverlay(
    request: LightboxRequest,
    onClose: () -> Unit,
    onSave: (String) -> Unit,
    onShare: (String) -> Unit,
    onShowPermissionError: () -> Unit = {},
    snackbarMessage: String? = null,
    onConsumeSnackbar: () -> Unit = {},
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissResetSpec = CatbirdMotionSpecs.specFor<Float>(CatbirdMotionIntent.GESTURE)
    val reduceMotion = LocalAccessibilityPreferences.current.reduceMotion
    val showControls = if (reduceMotion) EnterTransition.None else CatbirdMotionTransitions.fadeInFast()
    val hideControls = if (reduceMotion) ExitTransition.None else CatbirdMotionTransitions.fadeOutFast()

    val pagerState =
        rememberPagerState(
            initialPage = request.initialIndex.coerceIn(0, (request.images.size - 1).coerceAtLeast(0)),
        ) { request.images.size }

    var chromeVisible by remember { mutableStateOf(true) }
    var isDragging by remember { mutableStateOf(false) }

    val offsetYAnim = remember { Animatable(0f) }
    var currentDragOffsetY by remember { mutableFloatStateOf(0f) }

    val predictiveBackProgress = remember { Animatable(0f) }
    var predictiveSwipeEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }

    fun restoreImagePosition() {
        isDragging = false
        scope.launch {
            if (!reduceMotion) {
                offsetYAnim.snapTo(currentDragOffsetY)
                offsetYAnim.animateTo(0f, dismissResetSpec)
            } else {
                offsetYAnim.snapTo(0f)
            }
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(snackbarMessage) {
        if (snackbarMessage != null) {
            snackbarHostState.showSnackbar(snackbarMessage)
            onConsumeSnackbar()
        }
    }

    // Permission launcher for saving on Android < 29
    var pendingSaveUri by remember { mutableStateOf<String?>(null) }
    val permissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { isGranted ->
            if (isGranted) {
                pendingSaveUri?.let { onSave(it) }
            } else {
                onShowPermissionError()
            }
            pendingSaveUri = null
        }

    fun handleSave(uri: String) {
        if (Build.VERSION.SDK_INT >= 29) {
            onSave(uri)
        } else {
            pendingSaveUri = uri
            permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    // System bars control
    DisposableEffect(chromeVisible) {
        if (activity != null) {
            val window = activity.window
            val insetsController = WindowCompat.getInsetsController(window, window.decorView)
            insetsController.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (!chromeVisible) {
                insetsController.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                insetsController.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            if (activity != null) {
                val insetsController = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                insetsController.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    PredictiveBackHandler(enabled = true) { progress ->
        try {
            progress.collect { backEvent ->
                predictiveSwipeEdge = backEvent.swipeEdge
                predictiveBackProgress.snapTo(backEvent.progress)
            }
            onClose()
        } catch (_: CancellationException) {
            if (reduceMotion) {
                predictiveBackProgress.snapTo(0f)
            } else {
                predictiveBackProgress.animateTo(0f, dismissResetSpec)
            }
        }
    }

    val posture = currentDevicePosture()
    val dismissDistancePx = with(density) { 120.dp.toPx() }
    val currentDragOffset = if (isDragging) currentDragOffsetY else offsetYAnim.value
    val dismissTransform =
        computeLightboxDismissTransform(
            predictiveBackProgress = predictiveBackProgress.value,
            swipeEdge = predictiveSwipeEdge,
            verticalDragOffsetPx = currentDragOffset,
            dismissDistancePx = dismissDistancePx,
            densityScale = density.density,
            reduceMotion = reduceMotion,
        )

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = dismissTransform.scrimAlpha)),
    ) {
        if (posture.isTabletop) {
            val currentImage = request.images.getOrNull(pagerState.currentPage)
            TabletopContainer(
                posture = posture,
                topContent = {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = dismissTransform.scale
                                    scaleY = dismissTransform.scale
                                    translationX = dismissTransform.translationXPx
                                    translationY = dismissTransform.translationYPx
                                    clip = dismissTransform.cornerRadiusDp > 0f
                                    shape = RoundedCornerShape(dismissTransform.cornerRadiusDp.dp)
                                },
                    ) {
                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier.fillMaxSize(),
                        ) { pageIndex ->
                            val image = request.images.getOrNull(pageIndex) ?: return@HorizontalPager
                            val zoomableState = rememberZoomableImageState()
                            val sharedKey = lightboxSharedElementKey(request.sourceKey, image.fullsizeUri, pageIndex)
                            LightboxHeroContainer(
                                sharedKey = sharedKey,
                                reduceMotion = reduceMotion,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    ZoomableAsyncImage(
                                        model = image.fullsizeUri,
                                        contentDescription = image.descriptionForPage(pageIndex, request.images.size),
                                        state = zoomableState,
                                        onClick = { chromeVisible = !chromeVisible },
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = chromeVisible,
                            enter = showControls,
                            exit = hideControls,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.TopCenter)
                                    .graphicsLayer { alpha = dismissTransform.chromeAlpha }
                                    .statusBarsPadding()
                                    .displayCutoutPadding(),
                        ) {
                            LightboxHeader(
                                pageCount = request.images.size,
                                currentPage = pagerState.currentPage,
                                onClose = onClose,
                                onShare = {
                                    request.images.getOrNull(pagerState.currentPage)?.let { onShare(it.fullsizeUri) }
                                },
                                onSave = {
                                    request.images.getOrNull(pagerState.currentPage)?.let { handleSave(it.fullsizeUri) }
                                },
                            )
                        }
                    }
                },
                bottomContent = {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Column(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .navigationBarsPadding()
                                    .displayCutoutPadding()
                                    .padding(20.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.gallery_image_position, pagerState.currentPage + 1, request.images.size),
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            val description = currentImage?.alt
                            if (!description.isNullOrBlank()) {
                                key(pagerState.currentPage, description) {
                                    AltTextButton(description)
                                    Spacer(Modifier.height(8.dp))
                                    SelectionContainer {
                                        Text(
                                            text = description,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .verticalScroll(rememberScrollState()),
                                        )
                                    }
                                }
                            } else {
                                Text(
                                    text = stringResource(R.string.media_description_missing),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                },
            )
        } else {
            HorizontalPager(
                state = pagerState,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = dismissTransform.scale
                            scaleY = dismissTransform.scale
                            translationX = dismissTransform.translationXPx
                            translationY = dismissTransform.translationYPx
                            clip = dismissTransform.cornerRadiusDp > 0f
                            shape = RoundedCornerShape(dismissTransform.cornerRadiusDp.dp)
                        },
            ) { pageIndex ->
                val image = request.images.getOrNull(pageIndex) ?: return@HorizontalPager
                val zoomableState = rememberZoomableImageState()
                val zoomFraction = zoomableState.zoomableState.zoomFraction ?: 0f
                val sharedKey = lightboxSharedElementKey(request.sourceKey, image.fullsizeUri, pageIndex)

                LaunchedEffect(zoomFraction) {
                    if (zoomFraction > 0f && chromeVisible) {
                        chromeVisible = false
                    }
                }

                LightboxHeroContainer(
                    sharedKey = sharedKey,
                    reduceMotion = reduceMotion,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .pointerInput(zoomFraction, reduceMotion) {
                                    if (zoomFraction == 0f) {
                                        detectVerticalDragGestures(
                                            onDragStart = {
                                                isDragging = true
                                                currentDragOffsetY = 0f
                                            },
                                            onDragEnd = {
                                                if (abs(currentDragOffsetY) > dismissDistancePx) {
                                                    isDragging = false
                                                    onClose()
                                                } else {
                                                    restoreImagePosition()
                                                }
                                            },
                                            onDragCancel = ::restoreImagePosition,
                                            onVerticalDrag = { change, dragAmount ->
                                                change.consume()
                                                currentDragOffsetY += dragAmount
                                            },
                                        )
                                    }
                                },
                        contentAlignment = Alignment.Center,
                    ) {
                        ZoomableAsyncImage(
                            model = image.fullsizeUri,
                            contentDescription = image.descriptionForPage(pageIndex, request.images.size),
                            state = zoomableState,
                            onClick = {
                                chromeVisible = !chromeVisible
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }

            // Header Chrome
            AnimatedVisibility(
                visible = chromeVisible && !isDragging,
                enter = showControls,
                exit = hideControls,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .graphicsLayer { alpha = dismissTransform.chromeAlpha }
                        .statusBarsPadding()
                        .displayCutoutPadding(),
            ) {
                LightboxHeader(
                    pageCount = request.images.size,
                    currentPage = pagerState.currentPage,
                    onClose = onClose,
                    onShare = {
                        request.images.getOrNull(pagerState.currentPage)?.let { onShare(it.fullsizeUri) }
                    },
                    onSave = {
                        request.images.getOrNull(pagerState.currentPage)?.let { handleSave(it.fullsizeUri) }
                    },
                )
            }
        }

        Column(
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .graphicsLayer { alpha = dismissTransform.chromeAlpha }
                    .navigationBarsPadding()
                    .displayCutoutPadding(),
        ) {
            SnackbarHost(hostState = snackbarHostState, modifier = Modifier.align(Alignment.CenterHorizontally))
            val description = request.images.getOrNull(pagerState.currentPage)?.alt
            if (!posture.isTabletop && !description.isNullOrBlank()) {
                AnimatedVisibility(
                    visible = chromeVisible && !isDragging,
                    enter = showControls,
                    exit = hideControls,
                    modifier = Modifier.padding(16.dp),
                ) {
                    // Adjacent pages may even contain the same image or description.
                    key(pagerState.currentPage, description) {
                        AltTextButton(description)
                    }
                }
            }
        }
    }
}

@Composable
private fun LightboxImage.descriptionForPage(
    index: Int,
    count: Int,
): String = alt?.takeIf { it.isNotBlank() } ?: stringResource(R.string.media_description_fallback, index + 1, count)

@Composable
private fun LightboxHeader(
    pageCount: Int,
    currentPage: Int,
    onClose: () -> Unit,
    onShare: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val chrome =
        IconButtonDefaults.filledIconButtonColors(
            containerColor = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        )

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        FilledIconButton(onClick = onClose, colors = chrome, modifier = Modifier.size(48.dp)) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Close",
            )
        }

        if (pageCount > 1) {
            PagerDots(
                pageCount = pageCount,
                currentPage = currentPage,
            )
        } else {
            Spacer(modifier = Modifier.width(48.dp))
        }

        Box {
            FilledIconButton(onClick = { menuExpanded = true }, colors = chrome, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = "Image options",
                )
            }

            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                DropdownMenuItem(
                    modifier = Modifier.heightIn(min = 48.dp),
                    text = { Text(stringResource(R.string.misc_share_image)) },
                    onClick = {
                        menuExpanded = false
                        onShare()
                    },
                )
                Spacer(Modifier.height(8.dp))
                DropdownMenuItem(
                    modifier = Modifier.heightIn(min = 48.dp),
                    text = { Text(stringResource(R.string.misc_save_image)) },
                    onClick = {
                        menuExpanded = false
                        onSave()
                    },
                )
            }
        }
    }
}

@Composable
private fun PagerDots(
    pageCount: Int,
    currentPage: Int,
    modifier: Modifier = Modifier,
) {
    val position = stringResource(R.string.gallery_image_position, currentPage + 1, pageCount)
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        shape = CircleShape,
        color = scheme.inverseSurface,
        contentColor = scheme.inverseOnSurface,
    ) {
        if (pageCount > 10) {
            Text(
                text = position,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelMedium,
            )
        } else {
            Row(
                modifier = Modifier.semantics { contentDescription = position }.padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(pageCount) { index ->
                    val active = index == currentPage
                    Box(
                        modifier =
                            Modifier
                                .size(if (active) 8.dp else 6.dp)
                                .background(scheme.inverseOnSurface.copy(alpha = if (active) 1f else 0.6f), CircleShape),
                    )
                }
            }
        }
    }
}
