package blue.catbird.feature.settings

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalToggleButton
import androidx.compose.material3.FilledTonalToggleButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.brand.BrandConstants
import blue.catbird.data.settings.AccentChoice
import blue.catbird.data.settings.AppFontFamily
import blue.catbird.data.settings.DarkThemeStyle
import blue.catbird.data.settings.TextSize
import blue.catbird.data.settings.ThemeMode
import blue.catbird.theme.AccentColor
import blue.catbird.theme.CatbirdEditorialTypography
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.theme.LocalUiPreferences
import blue.catbird.theme.SystemTypography
import blue.catbird.theme.accentTextColor
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.components.rememberHighlightedPostText
import blue.catbird.ui.delight.LocalReduceMotionOverride
import blue.catbird.ui.insets.CatbirdWindowInsets
import blue.catbird.ui.richtext.LocalRichTextLinkHandler
import blue.catbird.ui.richtext.RichLinkTarget
import blue.catbird.ui.richtext.RichTextLinkHandler
import kotlin.math.roundToInt

private val EXPANDED_LAYOUT_MIN_WIDTH = 600.dp
private val SPECIMEN_CARD_SHAPE = RoundedCornerShape(24.dp)
private val SEGMENTED_CONTAINER_SHAPE = RoundedCornerShape(28.dp)
private val CONTROL_GUTTER = 8.dp
private val SWATCH_GUTTER = 12.dp
private val SECTION_SPACING = 16.dp
private val MIN_TOUCH_TARGET = 48.dp

internal const val APPEARANCE_SPECIMEN_TAG = "appearance_live_specimen"
internal const val APPEARANCE_CONTROLS_TAG = "appearance_controls_list"
internal const val APPEARANCE_SPECIMEN_HEADLINE_TAG = "appearance_specimen_headline"
internal const val APPEARANCE_SPECIMEN_BODY_TAG = "appearance_specimen_body"
internal const val APPEARANCE_SPECIMEN_FOLLOW_TAG = "appearance_specimen_follow"
internal const val APPEARANCE_SPECIMEN_FEED_STYLE_TAG = "appearance_specimen_feed_style"
internal const val APPEARANCE_TEXT_SIZE_SLIDER_TAG = "appearance_text_size_slider"
internal const val APPEARANCE_TEXT_SIZE_VALUE_TAG = "appearance_text_size_value"

/**
 * Resolves whether the active theme mode evaluates to a dark palette, matching [blue.catbird.theme.CatbirdTheme].
 */
internal fun resolveDarkTheme(
    themeMode: ThemeMode,
    isSystemInDarkTheme: Boolean,
): Boolean =
    when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme
    }

/**
 * Formats a [TextSize] scale factor as a stable tabular label (e.g., `"0.85x"`, `"1.0x"`, `"1.15x"`, `"1.3x"`).
 */
internal fun formatTextScaleFactor(textSize: TextSize): String =
    when (textSize) {
        TextSize.SMALL -> "0.85x"
        TextSize.DEFAULT -> "1.0x"
        TextSize.LARGE -> "1.15x"
        TextSize.EXTRA_LARGE -> "1.3x"
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceSettingsScreen(
    onBack: () -> Unit,
    showBackButton: Boolean = true,
    viewModel: AppearanceSettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    AppearanceSettingsContent(
        uiState = uiState,
        onBack = onBack,
        showBackButton = showBackButton,
        onThemeModeChange = viewModel::setThemeMode,
        onDarkThemeStyleChange = viewModel::setDarkThemeStyle,
        onFontFamilyChange = viewModel::setFontFamily,
        onAccentColorChange = viewModel::setAccentColor,
        onTextSizeChange = viewModel::setTextSize,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppearanceSettingsContent(
    uiState: AppearanceSettingsUiState,
    onBack: () -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onDarkThemeStyleChange: (DarkThemeStyle) -> Unit,
    onFontFamilyChange: (AppFontFamily) -> Unit,
    onAccentColorChange: (AccentChoice) -> Unit,
    onTextSizeChange: (TextSize) -> Unit,
    modifier: Modifier = Modifier,
    showBackButton: Boolean = true,
) {
    val isDarkResolved = resolveDarkTheme(uiState.themeMode, isSystemInDarkTheme())
    val reduceMotion = LocalReduceMotionOverride.current ?: LocalAccessibilityPreferences.current.reduceMotion

    Scaffold(
        modifier = modifier,
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        topBar = {
            TopAppBar(
                windowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
                title = {
                    Text(
                        text = stringResource(R.string.settings_row_appearance),
                        style = expressiveTopAppBarTitleStyle(),
                    )
                },
                navigationIcon = {
                    if (showBackButton) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.size(MIN_TOUCH_TARGET),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.settings_appearance_back),
                            )
                        }
                    }
                },
            )
        },
    ) { paddingValues ->
        BoxWithConstraints(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .consumeWindowInsets(paddingValues),
        ) {
            val isExpanded = maxWidth >= EXPANDED_LAYOUT_MIN_WIDTH
            if (isExpanded) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Column(
                        modifier =
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState())
                                .padding(top = 8.dp, bottom = 24.dp),
                    ) {
                        AppearanceLiveSpecimenCard(
                            fontFamily = uiState.fontFamily,
                            reduceMotion = reduceMotion,
                        )
                    }
                    AppearanceControlsList(
                        uiState = uiState,
                        isDarkResolved = isDarkResolved,
                        reduceMotion = reduceMotion,
                        onThemeModeChange = onThemeModeChange,
                        onDarkThemeStyleChange = onDarkThemeStyleChange,
                        onFontFamilyChange = onFontFamilyChange,
                        onAccentColorChange = onAccentColorChange,
                        onTextSizeChange = onTextSizeChange,
                        horizontalPadding = 0.dp,
                        contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
                        modifier =
                            Modifier
                                .weight(1.15f)
                                .fillMaxHeight(),
                    )
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
                    ) {
                        AppearanceLiveSpecimenCard(
                            fontFamily = uiState.fontFamily,
                            reduceMotion = reduceMotion,
                        )
                    }
                    AppearanceControlsList(
                        uiState = uiState,
                        isDarkResolved = isDarkResolved,
                        reduceMotion = reduceMotion,
                        onThemeModeChange = onThemeModeChange,
                        onDarkThemeStyleChange = onDarkThemeStyleChange,
                        onFontFamilyChange = onFontFamilyChange,
                        onAccentColorChange = onAccentColorChange,
                        onTextSizeChange = onTextSizeChange,
                        horizontalPadding = 16.dp,
                        contentPadding = PaddingValues(top = 4.dp, bottom = 32.dp),
                        modifier =
                            Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AppearanceLiveSpecimenCard(
    fontFamily: AppFontFamily,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    var isFollowing by rememberSaveable { mutableStateOf(false) }
    var isFeedStyleSelected by rememberSaveable { mutableStateOf(true) }
    var emphasizeRichLinks by rememberSaveable { mutableStateOf(false) }

    val activeTypography =
        if (fontFamily == AppFontFamily.THEME) {
            CatbirdEditorialTypography
        } else {
            SystemTypography
        }
    val headlineStyle =
        activeTypography.displaySmall.copy(
            fontSize = 24.sp,
            lineHeight = 30.sp,
        )
    val baseAccent = accentTextColor()
    val highlightTarget = if (emphasizeRichLinks) MaterialTheme.colorScheme.tertiary else baseAccent
    val animatedHighlightColor by animateColorAsState(
        targetValue = highlightTarget,
        animationSpec = if (reduceMotion) snap() else MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "specimenRichLinkColor",
    )

    val specimenLinkHandler =
        remember(haptic) {
            RichTextLinkHandler { target ->
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                when (target) {
                    is RichLinkTarget.Mention,
                    is RichLinkTarget.Hashtag,
                    is RichLinkTarget.Url,
                    -> emphasizeRichLinks = !emphasizeRichLinks
                }
            }
        }

    SettingsGroupCard(
        modifier = modifier.testTag(APPEARANCE_SPECIMEN_TAG),
        shape = SPECIMEN_CARD_SHAPE,
        contentPadding = PaddingValues(16.dp),
    ) {
        Text(
            text = stringResource(R.string.settings_appearance_specimen_headline),
            style = headlineStyle,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag(APPEARANCE_SPECIMEN_HEADLINE_TAG),
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(
                modifier =
                    Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.settings_detail_c),
                    style = activeTypography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = stringResource(R.string.settings_detail_preview_post),
                    style = activeTypography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.settings_detail_catbird_blue_2m),
                    style = activeTypography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        CompositionLocalProvider(LocalRichTextLinkHandler provides specimenLinkHandler) {
            val previewText =
                rememberHighlightedPostText(
                    text = stringResource(R.string.settings_appearance_specimen_body),
                    highlightStyle =
                        SpanStyle(
                            color = animatedHighlightColor,
                            fontWeight = FontWeight.Medium,
                        ),
                    interactive = true,
                )
            Text(
                text = previewText,
                style = activeTypography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag(APPEARANCE_SPECIMEN_BODY_TAG),
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(CONTROL_GUTTER),
        ) {
            Button(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    isFollowing = !isFollowing
                },
                shape = CircleShape,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                modifier =
                    Modifier
                        .heightIn(min = MIN_TOUCH_TARGET)
                        .testTag(APPEARANCE_SPECIMEN_FOLLOW_TAG),
            ) {
                Text(
                    text =
                        stringResource(
                            if (isFollowing) {
                                R.string.settings_appearance_specimen_following
                            } else {
                                R.string.settings_appearance_specimen_follow
                            },
                        ),
                    style = activeTypography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            val chipBorderColor =
                if (isFeedStyleSelected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                }
            FilledTonalToggleButton(
                checked = isFeedStyleSelected,
                onCheckedChange = { checked ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    isFeedStyleSelected = checked
                },
                shapes =
                    ToggleButtonShapes(
                        shape = CircleShape,
                        pressedShape = CircleShape,
                        checkedShape = CircleShape,
                    ),
                colors =
                    FilledTonalToggleButtonDefaults.colors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                border = BorderStroke(1.dp, chipBorderColor),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                modifier =
                    Modifier
                        .heightIn(min = MIN_TOUCH_TARGET)
                        .testTag(APPEARANCE_SPECIMEN_FEED_STYLE_TAG),
            ) {
                Icon(
                    imageVector = Icons.Filled.Tune,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.settings_appearance_specimen_feed_style),
                    style = activeTypography.labelLarge,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun AppearanceControlsList(
    uiState: AppearanceSettingsUiState,
    isDarkResolved: Boolean,
    reduceMotion: Boolean,
    onThemeModeChange: (ThemeMode) -> Unit,
    onDarkThemeStyleChange: (DarkThemeStyle) -> Unit,
    onFontFamilyChange: (AppFontFamily) -> Unit,
    onAccentColorChange: (AccentChoice) -> Unit,
    onTextSizeChange: (TextSize) -> Unit,
    horizontalPadding: androidx.compose.ui.unit.Dp,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val sectionPadding = PaddingValues(horizontal = horizontalPadding)
    val headerPadding = PaddingValues(start = horizontalPadding + 4.dp, end = horizontalPadding, top = 2.dp, bottom = 8.dp)

    LazyColumn(
        modifier = modifier.testTag(APPEARANCE_CONTROLS_TAG),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(SECTION_SPACING),
    ) {
        item(key = "color_mode") {
            val systemLabel = stringResource(R.string.settings_appearance_mode_system)
            val lightLabel = stringResource(R.string.settings_appearance_mode_light)
            val darkLabel = stringResource(R.string.settings_appearance_mode_dark)
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsSectionHeader(
                    title = stringResource(R.string.settings_appearance_color_mode),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    padding = headerPadding,
                )
                AppearanceSegmentedGroup(
                    options = listOf(ThemeMode.SYSTEM, ThemeMode.LIGHT, ThemeMode.DARK),
                    selected = uiState.themeMode,
                    label = { mode ->
                        when (mode) {
                            ThemeMode.SYSTEM -> systemLabel
                            ThemeMode.LIGHT -> lightLabel
                            ThemeMode.DARK -> darkLabel
                        }
                    },
                    onSelect = onThemeModeChange,
                    reduceMotion = reduceMotion,
                    testTagPrefix = "color_mode",
                    modifier = Modifier.padding(sectionPadding),
                )
            }
        }

        if (uiState.themeMode != ThemeMode.LIGHT) {
            item(key = "dark_theme_style") {
                val dimLabel = stringResource(R.string.settings_appearance_dark_style_dim)
                val darkLabel = stringResource(R.string.settings_appearance_dark_style_dark)
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsSectionHeader(
                        title = stringResource(R.string.settings_appearance_dark_theme_style),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        padding = headerPadding,
                    )
                    AppearanceSegmentedGroup(
                        options = listOf(DarkThemeStyle.DIM, DarkThemeStyle.DARK),
                        selected = uiState.darkThemeStyle,
                        label = { style ->
                            when (style) {
                                DarkThemeStyle.DIM -> dimLabel
                                DarkThemeStyle.DARK -> darkLabel
                            }
                        },
                        onSelect = onDarkThemeStyleChange,
                        reduceMotion = reduceMotion,
                        testTagPrefix = "dark_theme_style",
                        modifier = Modifier.padding(sectionPadding),
                    )
                }
            }
        }

        item(key = "typography") {
            val systemLabel = stringResource(R.string.settings_appearance_font_system)
            val brandLabel = stringResource(R.string.settings_appearance_font_brand)
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsSectionHeader(
                    title = stringResource(R.string.settings_appearance_typography),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    padding = headerPadding,
                )
                AppearanceSegmentedGroup(
                    options = listOf(AppFontFamily.SYSTEM, AppFontFamily.THEME),
                    selected = uiState.fontFamily,
                    label = { family ->
                        when (family) {
                            AppFontFamily.SYSTEM -> systemLabel
                            AppFontFamily.THEME -> brandLabel
                        }
                    },
                    onSelect = onFontFamilyChange,
                    reduceMotion = reduceMotion,
                    testTagPrefix = "typography",
                    modifier = Modifier.padding(sectionPadding),
                )
            }
        }

        item(key = "accent_color") {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsSectionHeader(
                    title = stringResource(R.string.settings_appearance_accent_color),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    padding = headerPadding,
                )
                AccentColorSwatchCard(
                    selectedAccent = uiState.accentColor,
                    isDarkResolved = isDarkResolved,
                    reduceMotion = reduceMotion,
                    onAccentColorChange = onAccentColorChange,
                    modifier = Modifier.padding(sectionPadding),
                )
            }
        }

        item(key = "text_size") {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsSectionHeader(
                    title = stringResource(R.string.settings_appearance_text_size),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    padding = headerPadding,
                )
                TextSizeSliderCard(
                    textSize = uiState.textSize,
                    onTextSizeChange = onTextSizeChange,
                    modifier = Modifier.padding(sectionPadding),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun <T> AppearanceSegmentedGroup(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    reduceMotion: Boolean,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val isHighContrast =
        LocalUiPreferences.current.increaseContrast ||
            LocalAccessibilityPreferences.current.systemContrast > 0f
    val scheme = MaterialTheme.colorScheme
    val colors =
        FilledTonalToggleButtonDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = scheme.onSurfaceVariant,
            checkedContainerColor = scheme.primaryContainer,
            checkedContentColor = scheme.onPrimaryContainer,
        )
    val segmentBorder =
        if (isHighContrast) {
            BorderStroke(1.dp, scheme.outline)
        } else {
            null
        }

    SettingsGroupCard(
        modifier = modifier,
        shape = SEGMENTED_CONTAINER_SHAPE,
        contentPadding = PaddingValues(6.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(CONTROL_GUTTER),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEachIndexed { index, option ->
                val isSelected = option == selected
                val expressiveShapes =
                    when (index) {
                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                        options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                    }
                val shapes =
                    if (reduceMotion) {
                        val staticShape =
                            if (isSelected) expressiveShapes.checkedShape else expressiveShapes.shape
                        ToggleButtonShapes(
                            shape = staticShape,
                            pressedShape = staticShape,
                            checkedShape = staticShape,
                        )
                    } else {
                        expressiveShapes
                    }

                FilledTonalToggleButton(
                    checked = isSelected,
                    onCheckedChange = {
                        if (!isSelected) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelect(option)
                        }
                    },
                    shapes = shapes,
                    colors = colors,
                    border = segmentBorder,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier =
                        Modifier
                            .weight(1f)
                            .heightIn(min = MIN_TOUCH_TARGET)
                            .semantics { role = Role.RadioButton }
                            .testTag("${testTagPrefix}_$index"),
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text(
                        text = label(option),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        softWrap = true,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private data class AccentSwatchOption(
    val key: String,
    val color: Color,
    val checkTint: Color,
    val name: String,
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AccentColorSwatchCard(
    selectedAccent: AccentChoice,
    isDarkResolved: Boolean,
    reduceMotion: Boolean,
    onAccentColorChange: (AccentChoice) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val (dynamicSwatchColor, dynamicCheckTint) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val scheme =
                if (isDarkResolved) {
                    dynamicDarkColorScheme(context)
                } else {
                    dynamicLightColorScheme(context)
                }
            scheme.primary to scheme.onPrimary
        } else {
            BrandConstants.CatbirdAccentText to BrandConstants.CatbirdOnAccentLight
        }

    val swatches =
        listOf(
            AccentSwatchOption(
                key = "dynamic",
                color = dynamicSwatchColor,
                checkTint = dynamicCheckTint,
                name = stringResource(R.string.settings_appearance_accent_dynamic),
            ),
            AccentSwatchOption(
                key = "catbird",
                color = AccentColor.Catbird.seed,
                checkTint = AccentColor.Catbird.onAccentLight,
                name = stringResource(R.string.settings_appearance_accent_catbird),
            ),
            AccentSwatchOption(
                key = "twilight",
                color = AccentColor.Twilight.seed,
                checkTint = AccentColor.Twilight.onAccentLight,
                name = stringResource(R.string.settings_appearance_accent_twilight),
            ),
            AccentSwatchOption(
                key = "lavender",
                color = AccentColor.Lavender.seed,
                checkTint = AccentColor.Lavender.onAccentLight,
                name = stringResource(R.string.settings_appearance_accent_lavender),
            ),
            AccentSwatchOption(
                key = "aurora",
                color = AccentColor.Aurora.seed,
                checkTint = AccentColor.Aurora.onAccentLight,
                name = stringResource(R.string.settings_appearance_accent_aurora),
            ),
            AccentSwatchOption(
                key = "sunrise",
                color = AccentColor.Sunrise.seed,
                checkTint = AccentColor.Sunrise.onAccentLight,
                name = stringResource(R.string.settings_appearance_accent_sunrise),
            ),
            AccentSwatchOption(
                key = "dusk",
                color = AccentColor.Dusk.seed,
                checkTint = AccentColor.Dusk.onAccentLight,
                name = stringResource(R.string.settings_appearance_accent_dusk),
            ),
            AccentSwatchOption(
                key = "midnight",
                color = AccentColor.Midnight.seed,
                checkTint = AccentColor.Midnight.onAccentLight,
                name = stringResource(R.string.settings_appearance_accent_midnight),
            ),
        )

    SettingsGroupCard(modifier = modifier) {
        LazyRow(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(SWATCH_GUTTER),
        ) {
            items(swatches, key = { it.key }) { swatch ->
                val isSelected = isAccentSelected(selectedAccent, swatch.key)
                val cornerRadius by animateDpAsState(
                    targetValue = if (isSelected) 14.dp else 22.dp,
                    animationSpec = if (reduceMotion) snap() else MaterialTheme.motionScheme.fastSpatialSpec(),
                    label = "accentSwatchCorner",
                )
                val swatchShape = RoundedCornerShape(cornerRadius)
                Box(
                    modifier =
                        Modifier
                            .size(MIN_TOUCH_TARGET)
                            .clip(swatchShape)
                            .selectable(
                                selected = isSelected,
                                role = Role.RadioButton,
                                onClick = {
                                    if (!isSelected) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    if (swatch.key == "dynamic") {
                                        onAccentColorChange(AccentChoice.Dynamic)
                                    } else {
                                        onAccentColorChange(AccentChoice.Brand(swatch.key))
                                    }
                                },
                            ).semantics { contentDescription = swatch.name }
                            .testTag("accent_swatch_${swatch.key}"),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(44.dp)
                                .clip(swatchShape)
                                .background(swatch.color)
                                .border(
                                    width = if (isSelected) 2.5.dp else 1.dp,
                                    color =
                                        if (isSelected) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.outlineVariant
                                        },
                                    shape = swatchShape,
                                ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                tint = swatch.checkTint,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

private val LEGACY_ACCENT_ALIASES =
    mapOf(
        "blue" to "catbird",
        "indigo" to "twilight",
        "purple" to "lavender",
        "teal" to "aurora",
        "orange" to "sunrise",
        "pink" to "dusk",
    )

private fun isAccentSelected(
    choice: AccentChoice,
    key: String,
): Boolean =
    when (choice) {
        is AccentChoice.Dynamic -> key == "dynamic"
        is AccentChoice.Brand -> (LEGACY_ACCENT_ALIASES[choice.tokenKey] ?: choice.tokenKey) == key
    }

@Composable
private fun TextSizeSliderCard(
    textSize: TextSize,
    onTextSizeChange: (TextSize) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val entries = TextSize.entries
    val currentIndex = entries.indexOf(textSize).coerceAtLeast(0)
    val activeLabel = localizedTextSizeLabel(textSize)
    val scaleLabel = formatTextScaleFactor(textSize)
    val sliderLabel = stringResource(R.string.settings_appearance_text_size)

    SettingsGroupCard(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = activeLabel,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = scaleLabel,
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag(APPEARANCE_TEXT_SIZE_VALUE_TAG),
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_appearance_text_size_glyph),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Slider(
                value = currentIndex.toFloat(),
                onValueChange = { raw ->
                    val nextIndex = raw.roundToInt().coerceIn(0, entries.lastIndex)
                    if (nextIndex != currentIndex) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onTextSizeChange(entries[nextIndex])
                    }
                },
                valueRange = 0f..entries.lastIndex.toFloat(),
                steps = (entries.size - 2).coerceAtLeast(0),
                modifier =
                    Modifier
                        .weight(1f)
                        .heightIn(min = MIN_TOUCH_TARGET)
                        .semantics {
                            contentDescription = sliderLabel
                            stateDescription = "$activeLabel, $scaleLabel"
                        }.testTag(APPEARANCE_TEXT_SIZE_SLIDER_TAG),
            )
            Text(
                text = stringResource(R.string.settings_appearance_text_size_glyph),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun localizedTextSizeLabel(textSize: TextSize): String =
    when (textSize) {
        TextSize.SMALL -> stringResource(R.string.settings_appearance_text_size_small)
        TextSize.DEFAULT -> stringResource(R.string.settings_appearance_text_size_default)
        TextSize.LARGE -> stringResource(R.string.settings_appearance_text_size_large)
        TextSize.EXTRA_LARGE -> stringResource(R.string.settings_appearance_text_size_extra_large)
    }
