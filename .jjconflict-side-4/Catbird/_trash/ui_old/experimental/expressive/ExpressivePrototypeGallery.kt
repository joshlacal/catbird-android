@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package blue.catbird.ui.experimental.expressive

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import blue.catbird.ui.components.CatbirdButton
import blue.catbird.ui.components.CatbirdButtonStyle
import blue.catbird.ui.components.CatbirdTextField
import blue.catbird.ui.theme.CatbirdTheme

private enum class ExpressiveWindowSize {
    Compact,
    Medium,
    Expanded,
}

private data class PrototypeMetric(
    val label: String,
    val value: String,
    val detail: String,
)

private data class PrototypeSwatch(
    val title: String,
    val usage: String,
    val color: Color,
)

private data class PrototypeDestination(
    val icon: ImageVector,
    val label: String,
    val selected: Boolean = false,
)

@Composable
fun ExpressivePrototypeGalleryScreen(
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val windowSize = expressiveWindowSize(maxWidth)
        val spacing = CatbirdTheme.spacing

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = { ExpressiveGalleryTopBar(windowSize = windowSize) },
        ) { innerPadding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(
                    start = spacing.screenHorizontal,
                    end = spacing.screenHorizontal,
                    top = spacing.large,
                    bottom = spacing.xxxLarge,
                ),
                verticalArrangement = Arrangement.spacedBy(ExpressivePrototypeTheme.tokens.roomyGap),
            ) {
                item {
                    ExpressiveHeroSection(windowSize = windowSize)
                }
                item {
                    TokenExperimentsSection(windowSize = windowSize)
                }
                item {
                    HierarchyExperimentsSection(windowSize = windowSize)
                }
                item {
                    AdaptivePresentationSection(windowSize = windowSize)
                }
                item {
                    IsolationGuardrailsSection(windowSize = windowSize)
                }
            }
        }
    }
}

@Composable
private fun ExpressiveGalleryTopBar(
    windowSize: ExpressiveWindowSize,
) {
    TopAppBar(
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Expressive prototype gallery",
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = windowSize.summary,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        actions = {
            PrototypePill(
                text = "Preview only",
                background = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(modifier = Modifier.width(CatbirdTheme.spacing.small))
        },
    )
}

@Composable
private fun ExpressiveHeroSection(
    windowSize: ExpressiveWindowSize,
) {
    val tokens = ExpressivePrototypeTheme.tokens
    val spacing = CatbirdTheme.spacing
    val layoutModifier = Modifier.fillMaxWidth()

    Surface(
        modifier = layoutModifier,
        shape = RoundedCornerShape(tokens.heroCorner),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
    ) {
        val contentModifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.linearGradient(
                    colors = listOf(tokens.heroFrom, tokens.heroTo),
                ),
            )
            .padding(spacing.xxLarge)

        if (windowSize == ExpressiveWindowSize.Compact) {
            Column(
                modifier = contentModifier,
                verticalArrangement = Arrangement.spacedBy(tokens.sectionGap),
            ) {
                HeroNarrative(windowSize = windowSize)
                HeroMetricColumn()
            }
        } else {
            Row(
                modifier = contentModifier,
                horizontalArrangement = Arrangement.spacedBy(tokens.sectionGap),
                verticalAlignment = Alignment.Top,
            ) {
                HeroNarrative(
                    modifier = Modifier.weight(1f),
                    windowSize = windowSize,
                )
                HeroMetricColumn(
                    modifier = Modifier.widthIn(max = 280.dp),
                )
            }
        }
    }
}

@Composable
private fun HeroNarrative(
    modifier: Modifier = Modifier,
    windowSize: ExpressiveWindowSize,
) {
    val spacing = CatbirdTheme.spacing
    val titleStyle = when (windowSize) {
        ExpressiveWindowSize.Compact -> MaterialTheme.typography.headlineLarge
        ExpressiveWindowSize.Medium -> MaterialTheme.typography.displaySmall
        ExpressiveWindowSize.Expanded -> MaterialTheme.typography.displaySmall
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(spacing.large),
    ) {
        PrototypePill(
            text = "Experimental direction / stable foundation",
            background = MaterialTheme.colorScheme.surface.copy(alpha = 0.78f),
            contentColor = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = "A softer, more editorial Catbird can feel richer without leaving stable Material 3.",
            style = titleStyle,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = "This gallery stays isolated to previews while exploring stronger hero hierarchy, quieter support containers, and adaptive messaging workspaces.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.84f),
        )
        TokenChipRow(
            items = listOf(
                "Roomier rhythm",
                "Focused accents",
                "Adaptive panes",
                "Preview-safe",
            ),
        )
        HeroActionGroup(windowSize = windowSize)
    }
}

@Composable
private fun HeroActionGroup(
    windowSize: ExpressiveWindowSize,
) {
    val spacing = CatbirdTheme.spacing
    if (windowSize == ExpressiveWindowSize.Compact) {
        Column(
            verticalArrangement = Arrangement.spacedBy(spacing.small),
        ) {
            CatbirdButton(
                text = "Prototype profile",
                onClick = {},
                modifier = Modifier.fillMaxWidth(),
                style = CatbirdButtonStyle.Primary,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = null,
                    )
                },
            )
            CatbirdButton(
                text = "Adaptive workspace",
                onClick = {},
                modifier = Modifier.fillMaxWidth(),
                style = CatbirdButtonStyle.Tonal,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.ViewAgenda,
                        contentDescription = null,
                    )
                },
            )
        }
    } else {
        Row(
            horizontalArrangement = Arrangement.spacedBy(spacing.small),
        ) {
            CatbirdButton(
                text = "Prototype profile",
                onClick = {},
                style = CatbirdButtonStyle.Primary,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = null,
                    )
                },
            )
            CatbirdButton(
                text = "Adaptive workspace",
                onClick = {},
                style = CatbirdButtonStyle.Tonal,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.ViewAgenda,
                        contentDescription = null,
                    )
                },
            )
        }
    }
}

@Composable
private fun HeroMetricColumn(
    modifier: Modifier = Modifier,
) {
    val tokens = ExpressivePrototypeTheme.tokens
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(tokens.compactGap),
    ) {
        listOf(
            PrototypeMetric(
                label = "Hero shape",
                value = "${tokens.heroCorner.value.toInt()}dp",
                detail = "Larger corners soften top-level surfaces.",
            ),
            PrototypeMetric(
                label = "Motion cadence",
                value = "${tokens.standardMotionMs}ms",
                detail = "Longer easing makes pane changes feel intentional.",
            ),
            PrototypeMetric(
                label = "Narrative accent",
                value = "Signal + editorial",
                detail = "One cool accent plus one warm moment keeps focus.",
            ),
        ).forEach { metric ->
            PrototypeMetricCard(metric = metric)
        }
    }
}

@Composable
private fun PrototypeMetricCard(
    metric: PrototypeMetric,
) {
    val tokens = ExpressivePrototypeTheme.tokens
    Surface(
        shape = RoundedCornerShape(tokens.panelCorner),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(CatbirdTheme.spacing.large),
            verticalArrangement = Arrangement.spacedBy(CatbirdTheme.spacing.xSmall),
        ) {
            Text(
                text = metric.label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = metric.value,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = metric.detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TokenExperimentsSection(
    windowSize: ExpressiveWindowSize,
) {
    val tokens = ExpressivePrototypeTheme.tokens
    val swatches = listOf(
        PrototypeSwatch(
            title = "Signal",
            usage = "High-salience buttons and selected panes",
            color = tokens.signal,
        ),
        PrototypeSwatch(
            title = "Signal muted",
            usage = "Quiet selected surfaces",
            color = tokens.signalMuted,
        ),
        PrototypeSwatch(
            title = "Editorial",
            usage = "Warm supporting moments",
            color = tokens.editorial,
        ),
        PrototypeSwatch(
            title = "Quiet surface",
            usage = "Secondary storytelling canvas",
            color = tokens.quietSurface,
        ),
        PrototypeSwatch(
            title = "Focus ring",
            usage = "Future emphasis and motion target",
            color = tokens.focusRing,
        ),
    )

    Column(
        verticalArrangement = Arrangement.spacedBy(tokens.sectionGap),
    ) {
        SectionHeader(
            icon = Icons.Filled.Palette,
            title = "Token experiments",
            body = "Local-only color, radius, and motion knobs layered on top of CatbirdThemePreview.",
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(tokens.compactGap),
        ) {
            swatches.forEach { swatch ->
                PrototypeSwatchCard(swatch = swatch)
            }
        }
        AdaptiveTwoUp(
            windowSize = windowSize,
            first = {
                PrototypeDetailCard(
                    title = "Shape + rhythm",
                    headline = "Broader radii, less cramped transitions",
                    body = "Use hero and panel radii that create a stronger hierarchy before introducing new component types.",
                    footnotes = listOf(
                        "Hero corner ${tokens.heroCorner.value.toInt()}dp",
                        "Panel corner ${tokens.panelCorner.value.toInt()}dp",
                        "Roomy section gap ${tokens.roomyGap.value.toInt()}dp",
                    ),
                    tint = tokens.signal,
                    icon = Icons.Filled.Star,
                )
            },
            second = {
                PrototypeDetailCard(
                    title = "Motion direction",
                    headline = "Favor calm lane changes over micro-jitter",
                    body = "Even on stable APIs, the prototype can imply medium-duration content shifts and quieter supporting motion.",
                    footnotes = listOf(
                        "Quick actions ${tokens.quickMotionMs}ms",
                        "Pane changes ${tokens.standardMotionMs}ms",
                        "Pair with adaptive list/detail swaps",
                    ),
                    tint = tokens.editorial,
                    icon = Icons.Filled.Bolt,
                )
            },
        )
    }
}

@Composable
private fun PrototypeSwatchCard(
    swatch: PrototypeSwatch,
) {
    val spacing = CatbirdTheme.spacing
    val tokens = ExpressivePrototypeTheme.tokens
    Surface(
        modifier = Modifier.width(184.dp),
        shape = RoundedCornerShape(tokens.panelCorner),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.large),
            verticalArrangement = Arrangement.spacedBy(spacing.medium),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(72.dp)
                    .background(
                        color = swatch.color,
                        shape = RoundedCornerShape(20.dp),
                    ),
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(spacing.xSmall),
            ) {
                Text(
                    text = swatch.title,
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = swatch.usage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun HierarchyExperimentsSection(
    windowSize: ExpressiveWindowSize,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(ExpressivePrototypeTheme.tokens.sectionGap),
    ) {
        SectionHeader(
            icon = Icons.Filled.AutoAwesome,
            title = "Expressive hierarchy",
            body = "Preview feed and composer treatments that feel more curated without touching production flows.",
        )
        AdaptiveTwoUp(
            windowSize = windowSize,
            first = { EditorialStoryCard() },
            second = { ComposerConceptCard() },
        )
    }
}

@Composable
private fun EditorialStoryCard() {
    val spacing = CatbirdTheme.spacing
    val tokens = ExpressivePrototypeTheme.tokens
    Surface(
        shape = RoundedCornerShape(tokens.panelCorner),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 3.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.xLarge),
            verticalArrangement = Arrangement.spacedBy(spacing.large),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PrototypePill(
                    text = "Morning brief",
                    background = tokens.signalMuted,
                    contentColor = tokens.signal,
                )
                Text(
                    text = "Hero card concept",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = "Lead with one decisive idea, then let smaller support cards carry the rest of the weight.",
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                text = "The main feed entry becomes more editorial: a stronger headline, warmer supporting chip, and quiet metadata grouped beneath the core thought.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TokenChipRow(
                items = listOf(
                    "Pinned context",
                    "Warm support chip",
                    "Intentional metadata",
                ),
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.large),
            ) {
                StoryStat(
                    label = "Saved",
                    value = "24%",
                )
                StoryStat(
                    label = "Read path",
                    value = "2 cards",
                )
                StoryStat(
                    label = "Focus",
                    value = "1 CTA",
                )
            }
        }
    }
}

@Composable
private fun StoryStat(
    label: String,
    value: String,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun ComposerConceptCard() {
    val spacing = CatbirdTheme.spacing
    val tokens = ExpressivePrototypeTheme.tokens
    Surface(
        shape = RoundedCornerShape(tokens.panelCorner),
        color = tokens.quietSurface,
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.xLarge),
            verticalArrangement = Arrangement.spacedBy(spacing.large),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PrototypePill(
                    text = "Composer concept",
                    background = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Preview-only component stack",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            CatbirdTextField(
                value = "Frame the headline first, then reveal attachments and collaborators as supporting choices.",
                onValueChange = {},
                readOnly = true,
                label = { Text("Lead with the hook") },
                supportingText = {
                    Text("Composer hierarchy can become more deliberate before we graduate anything into production.")
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = false,
            )
            TokenChipRow(
                items = listOf(
                    "Question",
                    "Thread",
                    "Media",
                    "Collaborators",
                ),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.small),
            ) {
                CatbirdButton(
                    text = "Publish concept",
                    onClick = {},
                    style = CatbirdButtonStyle.Primary,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Edit,
                            contentDescription = null,
                        )
                    },
                )
                CatbirdButton(
                    text = "Save draft",
                    onClick = {},
                    style = CatbirdButtonStyle.Secondary,
                )
            }
        }
    }
}

@Composable
private fun AdaptivePresentationSection(
    windowSize: ExpressiveWindowSize,
) {
    val tokens = ExpressivePrototypeTheme.tokens
    Column(
        verticalArrangement = Arrangement.spacedBy(tokens.sectionGap),
    ) {
        SectionHeader(
            icon = Icons.Filled.ViewAgenda,
            title = "Adaptive presentation ideas",
            body = "The same narrative system shifts from stacked cards to split workspaces as width grows.",
        )
        Surface(
            shape = RoundedCornerShape(tokens.panelCorner),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 2.dp,
        ) {
            when (windowSize) {
                ExpressiveWindowSize.Compact -> CompactWorkspacePrototype()
                ExpressiveWindowSize.Medium -> MediumWorkspacePrototype()
                ExpressiveWindowSize.Expanded -> ExpandedWorkspacePrototype()
            }
        }
    }
}

@Composable
private fun CompactWorkspacePrototype() {
    val spacing = CatbirdTheme.spacing
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(spacing.large),
        verticalArrangement = Arrangement.spacedBy(spacing.large),
    ) {
        WorkspaceModeLabel(
            title = "Compact concept",
            body = "Bottom navigation stays light while the conversation and composer stack with stronger hierarchy.",
        )
        CompactDestinationStrip()
        WorkspaceListPanel()
        WorkspaceDetailPanel()
    }
}

@Composable
private fun MediumWorkspacePrototype() {
    val spacing = CatbirdTheme.spacing
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(spacing.large),
        verticalArrangement = Arrangement.spacedBy(spacing.large),
    ) {
        WorkspaceModeLabel(
            title = "Medium concept",
            body = "Split the list and detail panes, but keep supporting context nested inside the detail surface.",
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 420.dp),
            horizontalArrangement = Arrangement.spacedBy(spacing.medium),
        ) {
            WorkspaceListPanel(modifier = Modifier.weight(0.42f))
            WorkspaceDetailPanel(modifier = Modifier.weight(0.58f))
        }
    }
}

@Composable
private fun ExpandedWorkspacePrototype() {
    val spacing = CatbirdTheme.spacing
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 440.dp)
            .padding(spacing.large),
        horizontalArrangement = Arrangement.spacedBy(spacing.medium),
    ) {
        WorkspaceRail(modifier = Modifier.width(92.dp))
        WorkspaceListPanel(modifier = Modifier.weight(0.34f))
        Column(
            modifier = Modifier.weight(0.66f),
            verticalArrangement = Arrangement.spacedBy(spacing.medium),
        ) {
            WorkspaceModeLabel(
                title = "Expanded concept",
                body = "Rail + list/detail layout opens room for a calmer primary pane and a small supporting context card.",
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.medium),
            ) {
                WorkspaceDetailPanel(
                    modifier = Modifier.weight(0.68f),
                )
                SupportingContextPanel(
                    modifier = Modifier.weight(0.32f),
                )
            }
        }
    }
}

@Composable
private fun WorkspaceModeLabel(
    title: String,
    body: String,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(CatbirdTheme.spacing.xSmall),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CompactDestinationStrip() {
    val spacing = CatbirdTheme.spacing
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing.small),
    ) {
        prototypeDestinations.forEach { destination ->
            Surface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(20.dp),
                color = if (destination.selected) {
                    ExpressivePrototypeTheme.tokens.signalMuted
                } else {
                    MaterialTheme.colorScheme.surface
                },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = spacing.medium),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(spacing.xSmall),
                ) {
                    Icon(
                        imageVector = destination.icon,
                        contentDescription = null,
                        tint = if (destination.selected) {
                            ExpressivePrototypeTheme.tokens.signal
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    Text(
                        text = destination.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (destination.selected) {
                            ExpressivePrototypeTheme.tokens.signal
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun WorkspaceRail(
    modifier: Modifier = Modifier,
) {
    val spacing = CatbirdTheme.spacing
    val tokens = ExpressivePrototypeTheme.tokens
    Surface(
        modifier = modifier.fillMaxHeight(),
        shape = RoundedCornerShape(tokens.railCorner),
        color = tokens.quietSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = spacing.large),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.medium),
        ) {
            PrototypePill(
                text = "Rail",
                background = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
            )
            prototypeDestinations.forEach { destination ->
                Surface(
                    shape = CircleShape,
                    color = if (destination.selected) tokens.signalMuted else Color.Transparent,
                ) {
                    Column(
                        modifier = Modifier
                            .padding(horizontal = spacing.medium, vertical = spacing.small),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(spacing.xSmall),
                    ) {
                        Icon(
                            imageVector = destination.icon,
                            contentDescription = null,
                            tint = if (destination.selected) tokens.signal else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = destination.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (destination.selected) tokens.signal else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.weight(1f))
            PrototypePill(
                text = "Wide",
                background = tokens.signalMuted,
                contentColor = tokens.signal,
            )
        }
    }
}

@Composable
private fun WorkspaceListPanel(
    modifier: Modifier = Modifier,
) {
    val spacing = CatbirdTheme.spacing
    val tokens = ExpressivePrototypeTheme.tokens
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(tokens.panelCorner),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.large),
            verticalArrangement = Arrangement.spacedBy(spacing.medium),
        ) {
            Text(
                text = "Inbox",
                style = MaterialTheme.typography.titleLarge,
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = spacing.medium, vertical = spacing.small),
                    horizontalArrangement = Arrangement.spacedBy(spacing.small),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Filter by mood / team / urgency",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            listOf(
                Triple("Design standup", "Prioritize the strongest idea before attachments.", true),
                Triple("Creator lounge", "Warm support cards can hold smaller updates.", false),
                Triple("Launch room", "Let the detail pane own the decisive CTA.", false),
            ).forEach { (title, body, selected) ->
                ConversationSummaryCard(
                    title = title,
                    body = body,
                    selected = selected,
                )
            }
        }
    }
}

@Composable
private fun ConversationSummaryCard(
    title: String,
    body: String,
    selected: Boolean,
) {
    val spacing = CatbirdTheme.spacing
    val tokens = ExpressivePrototypeTheme.tokens
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = if (selected) tokens.signalMuted else MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.medium),
            horizontalArrangement = Arrangement.spacedBy(spacing.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(
                        color = if (selected) tokens.signal else tokens.editorial,
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = title.take(1),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (selected) {
                PrototypePill(
                    text = "3 new",
                    background = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}

@Composable
private fun WorkspaceDetailPanel(
    modifier: Modifier = Modifier,
) {
    val spacing = CatbirdTheme.spacing
    val tokens = ExpressivePrototypeTheme.tokens
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(tokens.panelCorner),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.large),
            verticalArrangement = Arrangement.spacedBy(spacing.medium),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "Design standup",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = "Prototype thread / expressive workspace",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                PrototypePill(
                    text = "Concept mode",
                    background = tokens.signalMuted,
                    contentColor = tokens.signal,
                )
            }
            MessageBubble(
                author = "Ari",
                body = "Let's start the room with the single sharpest takeaway and treat the rest as supporting context.",
                emphasized = false,
            )
            MessageBubble(
                author = "You",
                body = "Agreed. The detail pane should feel calm enough that the next action is obvious.",
                emphasized = true,
            )
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(spacing.medium),
                    verticalArrangement = Arrangement.spacedBy(spacing.small),
                ) {
                    Text(
                        text = "Composer concept",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    CatbirdTextField(
                        value = "Summarize the decision in one line, then attach the thread or media below.",
                        onValueChange = {},
                        readOnly = true,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Draft") },
                        supportingText = { Text("Future experiments can stage attachments beneath the main field.") },
                        keyboardOptions = KeyboardOptions.Default,
                        keyboardActions = KeyboardActions.Default,
                    )
                }
            }
            TokenChipRow(
                items = listOf(
                    "Decision",
                    "Question",
                    "Follow-up",
                ),
            )
        }
    }
}

@Composable
private fun MessageBubble(
    author: String,
    body: String,
    emphasized: Boolean,
) {
    val spacing = CatbirdTheme.spacing
    val tokens = ExpressivePrototypeTheme.tokens
    val bubbleColor = if (emphasized) tokens.signal else MaterialTheme.colorScheme.surfaceContainerHighest
    val contentColor = if (emphasized) Color.White else MaterialTheme.colorScheme.onSurface

    Column(
        horizontalAlignment = if (emphasized) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(spacing.xSmall),
    ) {
        Text(
            text = author,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = bubbleColor,
            contentColor = contentColor,
        ) {
            Text(
                text = body,
                modifier = Modifier.padding(spacing.medium),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun SupportingContextPanel(
    modifier: Modifier = Modifier,
) {
    val spacing = CatbirdTheme.spacing
    val tokens = ExpressivePrototypeTheme.tokens
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(tokens.panelCorner),
        color = tokens.quietSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.large),
            verticalArrangement = Arrangement.spacedBy(spacing.medium),
        ) {
            Text(
                text = "Supporting pane",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = "A compact sidecar can hold the mood board, delivery checklist, or thread summary without crowding the main detail pane.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            PrototypeDetailRow(
                icon = Icons.AutoMirrored.Filled.TrendingUp,
                label = "Focus",
                value = "One CTA above the fold",
            )
            PrototypeDetailRow(
                icon = Icons.Filled.Forum,
                label = "Tone",
                value = "Calmer list/detail transition",
            )
            PrototypeDetailRow(
                icon = Icons.Filled.Edit,
                label = "Next step",
                value = "Graduate only what proves useful",
            )
        }
    }
}

@Composable
private fun PrototypeDetailRow(
    icon: ImageVector,
    label: String,
    value: String,
) {
    val spacing = CatbirdTheme.spacing
    Row(
        horizontalArrangement = Arrangement.spacedBy(spacing.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = ExpressivePrototypeTheme.tokens.signal,
        )
        Column(
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun IsolationGuardrailsSection(
    windowSize: ExpressiveWindowSize,
) {
    val tokens = ExpressivePrototypeTheme.tokens
    Column(
        verticalArrangement = Arrangement.spacedBy(tokens.sectionGap),
    ) {
        SectionHeader(
            icon = Icons.Filled.Tune,
            title = "Isolation guardrails",
            body = "Everything here is easy to remove because it stays preview-scoped and unhooked from production navigation.",
        )
        AdaptiveTwoUp(
            windowSize = windowSize,
            first = {
                PrototypeDetailCard(
                    title = "Scoped package",
                    headline = "All new code lives in ui/experimental/expressive",
                    body = "The gallery introduces no production routes, no shell changes, and no shared token mutations.",
                    footnotes = listOf(
                        "Preview-safe composables",
                        "No root app wiring",
                        "Easy deletion path",
                    ),
                    tint = ExpressivePrototypeTheme.tokens.signal,
                    icon = Icons.Filled.Home,
                )
            },
            second = {
                PrototypeDetailCard(
                    title = "Graduation path",
                    headline = "Promote only proven ideas later",
                    body = "If any part of the spike feels worth shipping, graduate it intentionally into shared tokens or wrappers instead of coupling the prototype directly to production.",
                    footnotes = listOf(
                        "Stable Material 3 APIs only",
                        "CatbirdThemePreview base",
                        "Token-by-token migration",
                    ),
                    tint = ExpressivePrototypeTheme.tokens.editorial,
                    icon = Icons.Filled.Star,
                )
            },
        )
    }
}

@Composable
private fun PrototypeDetailCard(
    title: String,
    headline: String,
    body: String,
    footnotes: List<String>,
    tint: Color,
    icon: ImageVector,
) {
    val spacing = CatbirdTheme.spacing
    val tokens = ExpressivePrototypeTheme.tokens
    Surface(
        shape = RoundedCornerShape(tokens.panelCorner),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(spacing.xLarge),
            verticalArrangement = Arrangement.spacedBy(spacing.large),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = CircleShape,
                    color = tint.copy(alpha = 0.16f),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.padding(spacing.small),
                        tint = tint,
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = tint,
                )
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(spacing.small),
            ) {
                Text(
                    text = headline,
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(spacing.small),
            ) {
                footnotes.forEach { footnote ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(spacing.small),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 6.dp)
                                .size(6.dp)
                                .background(color = tint, shape = CircleShape),
                        )
                        Text(
                            text = footnote,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AdaptiveTwoUp(
    windowSize: ExpressiveWindowSize,
    first: @Composable () -> Unit,
    second: @Composable () -> Unit,
) {
    val spacing = CatbirdTheme.spacing
    if (windowSize == ExpressiveWindowSize.Compact) {
        Column(
            verticalArrangement = Arrangement.spacedBy(spacing.medium),
        ) {
            first()
            second()
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.medium),
        ) {
            Box(modifier = Modifier.weight(1f)) { first() }
            Box(modifier = Modifier.weight(1f)) { second() }
        }
    }
}

@Composable
private fun SectionHeader(
    icon: ImageVector,
    title: String,
    body: String,
) {
    val spacing = CatbirdTheme.spacing
    Row(
        horizontalArrangement = Arrangement.spacedBy(spacing.medium),
        verticalAlignment = Alignment.Top,
    ) {
        Surface(
            shape = CircleShape,
            color = ExpressivePrototypeTheme.tokens.signalMuted,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.padding(spacing.small),
                tint = ExpressivePrototypeTheme.tokens.signal,
            )
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(spacing.xSmall),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun TokenChipRow(
    items: List<String>,
) {
    val spacing = CatbirdTheme.spacing
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(spacing.small),
    ) {
        items.forEach { item ->
            PrototypePill(
                text = item,
                background = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f),
                contentColor = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun PrototypePill(
    text: String,
    background: Color,
    contentColor: Color,
) {
    Surface(
        shape = CircleShape,
        color = background,
        contentColor = contentColor,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

private fun expressiveWindowSize(maxWidth: Dp): ExpressiveWindowSize = when {
    maxWidth < 600.dp -> ExpressiveWindowSize.Compact
    maxWidth < 960.dp -> ExpressiveWindowSize.Medium
    else -> ExpressiveWindowSize.Expanded
}

private val ExpressiveWindowSize.summary: String
    get() = when (this) {
        ExpressiveWindowSize.Compact -> "Compact preview / stacked surfaces"
        ExpressiveWindowSize.Medium -> "Medium preview / split list-detail"
        ExpressiveWindowSize.Expanded -> "Expanded preview / rail + workspace"
    }

private val prototypeDestinations = listOf(
    PrototypeDestination(
        icon = Icons.Filled.Home,
        label = "Home",
    ),
    PrototypeDestination(
        icon = Icons.Filled.Search,
        label = "Search",
    ),
    PrototypeDestination(
        icon = Icons.Filled.Forum,
        label = "Inbox",
        selected = true,
    ),
    PrototypeDestination(
        icon = Icons.Filled.Edit,
        label = "Compose",
    ),
)

@Preview(
    name = "Expressive / Phone",
    group = "Expressive Prototype",
    widthDp = 411,
    heightDp = 1600,
    showBackground = true,
)
@Composable
private fun ExpressivePrototypePhonePreview() {
    ExpressivePrototypePreviewTheme {
        ExpressivePrototypeGalleryScreen()
    }
}

@Preview(
    name = "Expressive / Phone Dark",
    group = "Expressive Prototype",
    widthDp = 411,
    heightDp = 1600,
    showBackground = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun ExpressivePrototypePhoneDarkPreview() {
    ExpressivePrototypePreviewTheme(darkTheme = true) {
        ExpressivePrototypeGalleryScreen()
    }
}

@Preview(
    name = "Expressive / Tablet",
    group = "Expressive Prototype",
    widthDp = 1280,
    heightDp = 900,
    showBackground = true,
)
@Composable
private fun ExpressivePrototypeTabletPreview() {
    ExpressivePrototypePreviewTheme {
        ExpressivePrototypeGalleryScreen()
    }
}
