package blue.catbird.feature.settings

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.brand.BrandConstants
import blue.catbird.data.settings.AccentChoice
import blue.catbird.data.settings.AppFontFamily
import blue.catbird.data.settings.DarkThemeStyle
import blue.catbird.data.settings.TextSize
import blue.catbird.data.settings.ThemeMode
import blue.catbird.theme.AccentColor
import blue.catbird.theme.CatbirdEditorialTypography
import blue.catbird.theme.SystemTypography
import blue.catbird.theme.expressiveTopAppBarTitleStyle
import blue.catbird.ui.components.rememberHighlightedPostText
import blue.catbird.ui.insets.CatbirdWindowInsets

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceSettingsScreen(
    onBack: () -> Unit,
    viewModel: AppearanceSettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        topBar = {
            TopAppBar(
                windowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
                title = { Text("Appearance", style = expressiveTopAppBarTitleStyle()) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
    ) { paddingValues ->
        LazyColumn(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .consumeWindowInsets(paddingValues),
            contentPadding = PaddingValues(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Theme Mode
            item {
                Column {
                    SettingsSectionHeader(
                        title = "Color Mode",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        padding = PaddingValues(start = 24.dp, end = 16.dp, top = 4.dp, bottom = 6.dp),
                    )
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                    ) {
                        Column(modifier = Modifier.selectableGroup()) {
                            ThemeOptionRow(
                                title = "System default",
                                subtitle = "Match system theme settings",
                                selected = uiState.themeMode == ThemeMode.SYSTEM,
                                onClick = { viewModel.setThemeMode(ThemeMode.SYSTEM) },
                            )
                            GroupDivider()
                            ThemeOptionRow(
                                title = "Light",
                                subtitle = "Always use light theme",
                                selected = uiState.themeMode == ThemeMode.LIGHT,
                                onClick = { viewModel.setThemeMode(ThemeMode.LIGHT) },
                            )
                            GroupDivider()
                            ThemeOptionRow(
                                title = "Dark",
                                subtitle = "Always use dark theme",
                                selected = uiState.themeMode == ThemeMode.DARK,
                                onClick = { viewModel.setThemeMode(ThemeMode.DARK) },
                            )
                        }
                    }
                }
            }

            // Dark Theme Style (visible unless Light)
            if (uiState.themeMode != ThemeMode.LIGHT) {
                item {
                    Column {
                        SettingsSectionHeader(
                            title = "Dark Theme Style",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            padding = PaddingValues(start = 24.dp, end = 16.dp, top = 4.dp, bottom = 6.dp),
                        )
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp),
                        ) {
                            Column(modifier = Modifier.selectableGroup()) {
                                ThemeOptionRow(
                                    title = "Dim",
                                    subtitle = "Softened dark blue-grey surfaces",
                                    selected = uiState.darkThemeStyle == DarkThemeStyle.DIM,
                                    onClick = { viewModel.setDarkThemeStyle(DarkThemeStyle.DIM) },
                                )
                                GroupDivider()
                                ThemeOptionRow(
                                    title = "Dark",
                                    subtitle = "Deep near-black OLED surfaces",
                                    selected = uiState.darkThemeStyle == DarkThemeStyle.DARK,
                                    onClick = { viewModel.setDarkThemeStyle(DarkThemeStyle.DARK) },
                                )
                            }
                        }
                    }
                }
            }

            // Font Family
            item {
                Column {
                    SettingsSectionHeader(
                        title = "Typography",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        padding = PaddingValues(start = 24.dp, end = 16.dp, top = 4.dp, bottom = 6.dp),
                    )
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                    ) {
                        Column(modifier = Modifier.selectableGroup()) {
                            ThemeOptionRow(
                                title = "System Font",
                                subtitle = "Default Android system typeface",
                                selected = uiState.fontFamily == AppFontFamily.SYSTEM,
                                onClick = { viewModel.setFontFamily(AppFontFamily.SYSTEM) },
                                specimenFontFamily = SystemTypography.bodyLarge.fontFamily,
                            )
                            GroupDivider()
                            ThemeOptionRow(
                                title = "Brand Typography",
                                subtitle = "Catbird styled typeface",
                                selected = uiState.fontFamily == AppFontFamily.THEME,
                                onClick = { viewModel.setFontFamily(AppFontFamily.THEME) },
                                specimenFontFamily = CatbirdEditorialTypography.titleMedium.fontFamily,
                            )
                        }
                    }
                }
            }

            // Accent Color
            item {
                val context = LocalContext.current
                val (dynamicSwatchColor, dynamicCheckTint) =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val scheme = dynamicLightColorScheme(context)
                        scheme.primary to scheme.onPrimary
                    } else {
                        BrandConstants.CatbirdAccentText to BrandConstants.CatbirdOnAccentLight
                    }
                val brandColors =
                    listOf(
                        Triple("dynamic", dynamicSwatchColor, dynamicCheckTint to "Dynamic (Material You)"),
                        Triple("catbird", AccentColor.Catbird.seed, AccentColor.Catbird.onAccentLight to "Catbird Blue"),
                        Triple("twilight", AccentColor.Twilight.seed, AccentColor.Twilight.onAccentLight to "Twilight Indigo"),
                        Triple("lavender", AccentColor.Lavender.seed, AccentColor.Lavender.onAccentLight to "Lavender Purple"),
                        Triple("aurora", AccentColor.Aurora.seed, AccentColor.Aurora.onAccentLight to "Aurora Teal"),
                        Triple("sunrise", AccentColor.Sunrise.seed, AccentColor.Sunrise.onAccentLight to "Sunrise Orange"),
                        Triple("dusk", AccentColor.Dusk.seed, AccentColor.Dusk.onAccentLight to "Dusk Rose"),
                        Triple("midnight", AccentColor.Midnight.seed, AccentColor.Midnight.onAccentLight to "Midnight Slate"),
                    )

                Column {
                    SettingsSectionHeader(
                        title = "Accent Color",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        padding = PaddingValues(start = 24.dp, end = 16.dp, top = 4.dp, bottom = 6.dp),
                    )
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                    ) {
                        LazyRow(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .selectableGroup(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(brandColors, key = { it.first }) { (key, color, meta) ->
                                val (checkTint, name) = meta
                                val isSelected =
                                    when (val choice = uiState.accentColor) {
                                        is AccentChoice.Dynamic -> key == "dynamic"
                                        is AccentChoice.Brand -> {
                                            choice.tokenKey == key ||
                                                (choice.tokenKey == "blue" && key == "catbird") ||
                                                (choice.tokenKey == "indigo" && key == "twilight") ||
                                                (choice.tokenKey == "purple" && key == "lavender") ||
                                                (choice.tokenKey == "teal" && key == "aurora") ||
                                                (choice.tokenKey == "orange" && key == "sunrise") ||
                                                (choice.tokenKey == "pink" && key == "dusk")
                                        }
                                    }

                                val swatchShape = if (isSelected) RoundedCornerShape(14.dp) else CircleShape
                                Box(
                                    modifier =
                                        Modifier
                                            .size(48.dp)
                                            .clip(swatchShape)
                                            .selectable(
                                                selected = isSelected,
                                                role = Role.RadioButton,
                                                onClick = {
                                                    if (key == "dynamic") {
                                                        viewModel.setAccentColor(AccentChoice.Dynamic)
                                                    } else {
                                                        viewModel.setAccentColor(AccentChoice.Brand(key))
                                                    }
                                                },
                                            ).semantics { contentDescription = name },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(
                                        modifier =
                                            Modifier
                                                .size(44.dp)
                                                .clip(swatchShape)
                                                .background(color)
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
                                                tint = checkTint,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Text Size
            item {
                Column {
                    SettingsSectionHeader(
                        title = "Text Size",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        padding = PaddingValues(start = 24.dp, end = 16.dp, top = 4.dp, bottom = 6.dp),
                    )
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                    ) {
                        Column(modifier = Modifier.selectableGroup()) {
                            TextSize.entries.forEachIndexed { index, size ->
                                val selected = uiState.textSize == size
                                ListItem(
                                    colors =
                                        ListItemDefaults.colors(
                                            containerColor =
                                                if (selected) {
                                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                                                } else {
                                                    Color.Transparent
                                                },
                                        ),
                                    headlineContent = {
                                        Text(
                                            text = size.label,
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        )
                                    },
                                    leadingContent = {
                                        RadioButton(
                                            selected = selected,
                                            onClick = null,
                                        )
                                    },
                                    modifier =
                                        Modifier.selectable(
                                            selected = selected,
                                            role = Role.RadioButton,
                                            onClick = { viewModel.setTextSize(size) },
                                        ),
                                )
                                if (index < TextSize.entries.lastIndex) {
                                    GroupDivider()
                                }
                            }
                        }
                    }
                }
            }

            // Preview Card
            item {
                Column {
                    SettingsSectionHeader(
                        title = "Preview",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        padding = PaddingValues(start = 24.dp, end = 16.dp, top = 4.dp, bottom = 6.dp),
                    )
                    Card(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                        shape = RoundedCornerShape(20.dp),
                        colors =
                            CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ),
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier =
                                        Modifier
                                            .size(38.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primaryContainer),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "C",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = "Preview Post",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = "@catbird.blue · 2m",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            val previewText =
                                rememberHighlightedPostText(
                                    "This is how post text will look with your current theme, font, and text size settings in @catbird.blue #Material3Expressive",
                                    interactive = false,
                                )
                            Text(
                                text = previewText,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemeOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    specimenFontFamily: FontFamily? = null,
) {
    ListItem(
        colors =
            ListItemDefaults.colors(
                containerColor =
                    if (selected) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                    } else {
                        Color.Transparent
                    },
            ),
        headlineContent = {
            Text(
                text = title,
                fontFamily = specimenFontFamily,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            )
        },
        supportingContent = {
            Text(
                text = subtitle,
                fontFamily = specimenFontFamily,
            )
        },
        leadingContent = {
            RadioButton(
                selected = selected,
                onClick = null,
            )
        },
        modifier =
            Modifier.selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            ),
    )
}

@Composable
private fun GroupDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 56.dp, end = 16.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
    )
}
