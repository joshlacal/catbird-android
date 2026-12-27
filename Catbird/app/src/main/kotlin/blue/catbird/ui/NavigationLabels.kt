package blue.catbird.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.navigation.TopLevelDestination

internal enum class NavigationLabels { Full, ShortAlerts, Icons }

// Material 3 NavigationRail is 80dp wide with 8dp horizontal padding on each side.
internal val RailAvailableLabelWidth = 80.dp - 16.dp

internal fun resolveNavigationLabels(
    slotPx: Int,
    otherLabelWidthsPx: List<Int>,
    fullAlertsWidthPx: Int,
    shortAlertsWidthPx: Int,
): NavigationLabels =
    when {
        slotPx <= 0 -> NavigationLabels.Full
        otherLabelWidthsPx.any { it > slotPx } -> NavigationLabels.Icons
        fullAlertsWidthPx <= slotPx -> NavigationLabels.Full
        shortAlertsWidthPx <= slotPx -> NavigationLabels.ShortAlerts
        else -> NavigationLabels.Icons
    }

@OptIn(ExperimentalMaterial3Api::class)
internal fun tooltipAnchorPositionFor(layout: NavigationSuiteType): TooltipAnchorPosition =
    if (layout == NavigationSuiteType.NavigationRail) {
        TooltipAnchorPosition.End
    } else {
        TooltipAnchorPosition.Above
    }

// Measure at the selected weight so switching tabs cannot change the mode or move a target.
@Composable
internal fun navigationLabels(layout: NavigationSuiteType): NavigationLabels {
    if (layout != NavigationSuiteType.NavigationBar && layout != NavigationSuiteType.NavigationRail) {
        return NavigationLabels.Full
    }
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val destinations = TopLevelDestination.entries
    val slot =
        if (layout == NavigationSuiteType.NavigationRail) {
            with(density) { RailAvailableLabelWidth.roundToPx() }
        } else {
            val window = LocalWindowInfo.current.containerSize.width
            val insets = WindowInsets.navigationBars
            val width = window - insets.getLeft(density, direction) - insets.getRight(density, direction)
            val gap = with(density) { 8.dp.roundToPx() }
            if (width <= 0) 0 else (width - gap * (destinations.size - 1)) / destinations.size
        }
    val measure = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
    val small = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
    val fullAlerts = stringResource(R.string.nav_notifications)
    val shortAlerts = stringResource(R.string.nav_alerts_short)
    val names = destinations.filterNot { it == TopLevelDestination.Notifications }.map { stringResource(it.labelRes) }
    return remember(slot, measure, style, small, names, fullAlerts, shortAlerts) {
        resolveNavigationLabels(
            slotPx = slot,
            otherLabelWidthsPx = names.map { measure.measure(it, style = style).size.width },
            fullAlertsWidthPx = measure.measure(fullAlerts, style = small).size.width,
            shortAlertsWidthPx = measure.measure(shortAlerts, style = style).size.width,
        )
    }
}

@Composable
internal fun NavigationLabel(
    destination: TopLevelDestination,
    selected: Boolean,
    labels: NavigationLabels,
    layout: NavigationSuiteType,
) {
    val full = stringResource(destination.labelRes)
    val alert =
        destination == TopLevelDestination.Notifications &&
            (layout == NavigationSuiteType.NavigationBar || layout == NavigationSuiteType.NavigationRail)
    val short = alert && labels == NavigationLabels.ShortAlerts
    Text(
        text = if (short) stringResource(R.string.nav_alerts_short) else full,
        modifier = if (short) Modifier.clearAndSetSemantics { text = AnnotatedString(full) } else Modifier,
        style = if (alert && !short) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NavigationIconLabel(
    destination: TopLevelDestination,
    labels: NavigationLabels,
    layout: NavigationSuiteType = NavigationSuiteType.NavigationBar,
    icon: @Composable () -> Unit,
) {
    if (labels == NavigationLabels.Icons) {
        val full = stringResource(destination.labelRes)
        // Size the indicator for a standard icon. The tooltip still has a 48dp anchor.
        // The enclosing tab owns the name and badge so TalkBack encounters one target.
        Box(Modifier.size(24.dp).clearAndSetSemantics {}) {
            TooltipBox(
                modifier = Modifier.requiredSize(48.dp),
                positionProvider = TooltipDefaults.rememberTooltipPositionProvider(tooltipAnchorPositionFor(layout)),
                tooltip = { PlainTooltip { Text(full) } },
                state = rememberTooltipState(),
            ) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { icon() }
            }
        }
    } else {
        icon()
    }
}
