package blue.catbird.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import blue.catbird.theme.CatbirdThemeTokens
import blue.catbird.theme.LocalAccessibilityPreferences
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Shared Catbird pull-to-refresh container aligned with `DESIGN.md`:
 * - Uses Material 3 Expressive [PullToRefreshDefaults.LoadingIndicator] with Catbird surface and
 *   primary accent colors when motion is enabled.
 * - Switches immediately to a calm, high-contrast static indicator when Catbird Reduce Motion is
 *   enabled (`LocalAccessibilityPreferences.current.reduceMotion`).
 * - Fires a single light system haptic tick (no sound) when [state] crosses the `1f` release
 *   threshold during a user pull, honoring `LocalAccessibilityPreferences.current.hapticsDisabled`.
 * - Suppresses the top refresh indicator while [isInitialLoading] is true so initial empty loads
 *   never display duplicate spinners.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CatbirdPullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    isInitialLoading: Boolean = false,
    state: PullToRefreshState = rememberPullToRefreshState(),
    contentAlignment: Alignment = Alignment.TopStart,
    enabled: Boolean = true,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    indicatorColor: Color = MaterialTheme.colorScheme.primary,
    content: @Composable BoxScope.() -> Unit,
) {
    val effectiveRefreshing = isRefreshing && !isInitialLoading
    val canSignalPull = enabled && !isInitialLoading && !isRefreshing
    val reduceMotion = LocalAccessibilityPreferences.current.reduceMotion
    val hapticController = rememberHapticFeedbackController()
    val currentHapticController by rememberUpdatedState(hapticController)
    val currentCanSignalPull by rememberUpdatedState(canSignalPull)

    LaunchedEffect(state) {
        snapshotFlow { state.distanceFraction >= 1f }
            .distinctUntilChanged()
            .collect { crossedThreshold ->
                if (crossedThreshold && currentCanSignalPull) {
                    currentHapticController.performTap()
                }
            }
    }

    PullToRefreshBox(
        isRefreshing = effectiveRefreshing,
        onRefresh = onRefresh,
        modifier = modifier,
        state = state,
        contentAlignment = contentAlignment,
        enabled = enabled && !isInitialLoading,
        indicator = {
            if (effectiveRefreshing || (canSignalPull && state.distanceFraction > 0f)) {
                if (reduceMotion) {
                    ReducedMotionPullToRefreshIndicator(
                        containerColor = containerColor,
                        indicatorColor = indicatorColor,
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                } else {
                    PullToRefreshDefaults.LoadingIndicator(
                        state = state,
                        isRefreshing = effectiveRefreshing,
                        containerColor = containerColor,
                        color = indicatorColor,
                        modifier =
                            Modifier
                                .align(Alignment.TopCenter)
                                .testTag(CATBIRD_PULL_TO_REFRESH_EXPRESSIVE_INDICATOR_TAG),
                    )
                }
            }
        },
        content = content,
    )
}

@Composable
private fun ReducedMotionPullToRefreshIndicator(
    containerColor: Color,
    indicatorColor: Color,
    modifier: Modifier = Modifier,
) {
    val borderColor = CatbirdThemeTokens.borders.subtle
    Surface(
        shape = CircleShape,
        color = containerColor,
        tonalElevation = 2.dp,
        border = BorderStroke(1.dp, borderColor),
        modifier =
            modifier
                .padding(top = 12.dp)
                .size(40.dp)
                .testTag(CATBIRD_PULL_TO_REFRESH_REDUCED_MOTION_INDICATOR_TAG)
                .semantics {
                    progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = null,
                tint = indicatorColor,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

internal const val CATBIRD_PULL_TO_REFRESH_EXPRESSIVE_INDICATOR_TAG = "catbird_pull_to_refresh_expressive_indicator"
internal const val CATBIRD_PULL_TO_REFRESH_REDUCED_MOTION_INDICATOR_TAG = "catbird_pull_to_refresh_reduced_motion_indicator"
