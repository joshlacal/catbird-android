package blue.catbird.ui.adaptive

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.VerticalDragHandle
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.PaneAdaptedValue
import androidx.compose.material3.adaptive.layout.PaneExpansionAnchor
import androidx.compose.material3.adaptive.layout.PaneExpansionState
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldPaneScope
import androidx.compose.material3.adaptive.layout.rememberPaneExpansionState
import androidx.compose.material3.adaptive.navigation.BackNavigationBehavior
import androidx.compose.material3.adaptive.navigation.NavigableListDetailPaneScaffold
import androidx.compose.material3.adaptive.navigation.ThreePaneScaffoldNavigator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/**
 * Standard snap anchors for dual-pane list-detail scaffolds:
 * 1. 360dp list width (default Material 3 list pane width)
 * 2. 50/50 split between list and detail panes
 * 3. Full-width detail pane (list collapsed)
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
val CatbirdPaneExpansionAnchors: List<PaneExpansionAnchor> =
    listOf(
        PaneExpansionAnchor.Offset.fromStart(360.dp),
        PaneExpansionAnchor.Proportion(0.5f),
        PaneExpansionAnchor.Proportion(0f),
    )

/**
 * Computes whether the detail pane top bar should display a back button.
 *
 * Hides the redundant back arrow whenever both list and detail panes are expanded
 * side-by-side and the detail pane is at root depth. Shows the back arrow in
 * single-pane mode or when a nested detail route is stacked above the root detail item.
 */
fun shouldShowDetailBackButton(
    isDualPane: Boolean,
    isNestedDetail: Boolean = false,
): Boolean = !isDualPane || isNestedDetail

/**
 * Shared Catbird wrapper around [NavigableListDetailPaneScaffold] that unifies:
 * - Resizable pane expansion with [CatbirdPaneExpansionAnchors] (360dp list, 50/50, full-width detail)
 * - A hairline vertical divider with a centered [VerticalDragHandle] and 48dp minimum touch target
 * - Centralized [showDetailBackButton] calculation passed to [detailPane]
 * - Predictive back navigation via [BackNavigationBehavior.PopUntilContentChange]
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun <T> CatbirdListDetailScaffold(
    navigator: ThreePaneScaffoldNavigator<T>,
    listPane: @Composable ThreePaneScaffoldPaneScope.() -> Unit,
    detailPane: @Composable ThreePaneScaffoldPaneScope.(showDetailBackButton: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    isNestedDetail: Boolean = false,
    defaultBackBehavior: BackNavigationBehavior = BackNavigationBehavior.PopUntilContentChange,
    paneExpansionAnchors: List<PaneExpansionAnchor> = CatbirdPaneExpansionAnchors,
    paneExpansionState: PaneExpansionState =
        rememberPaneExpansionState(
            keyProvider = navigator.scaffoldValue,
            anchors = paneExpansionAnchors,
            initialAnchoredIndex = 0,
        ),
    extraPane: (@Composable ThreePaneScaffoldPaneScope.() -> Unit)? = null,
) {
    val isListExpanded = navigator.scaffoldValue[ListDetailPaneScaffoldRole.List] == PaneAdaptedValue.Expanded
    val isDetailExpanded = navigator.scaffoldValue[ListDetailPaneScaffoldRole.Detail] == PaneAdaptedValue.Expanded
    val isDualPane = isListExpanded && isDetailExpanded
    val showDetailBackButton = shouldShowDetailBackButton(isDualPane = isDualPane, isNestedDetail = isNestedDetail)

    NavigableListDetailPaneScaffold(
        navigator = navigator,
        defaultBackBehavior = defaultBackBehavior,
        modifier = modifier.fillMaxSize(),
        paneExpansionState = paneExpansionState,
        paneExpansionDragHandle = { state ->
            val interactionSource = remember { MutableInteractionSource() }
            Box(
                modifier =
                    Modifier
                        .paneExpansionDraggable(
                            state = state,
                            minTouchTargetSize = 48.dp,
                            interactionSource = interactionSource,
                        ).fillMaxHeight()
                        .testTag("adaptive_pane_drag_handle"),
                contentAlignment = Alignment.Center,
            ) {
                VerticalDivider(
                    modifier = Modifier.fillMaxHeight(),
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                VerticalDragHandle(
                    interactionSource = interactionSource,
                )
            }
        },
        listPane = listPane,
        detailPane = {
            detailPane(showDetailBackButton)
        },
        extraPane = extraPane,
    )
}
