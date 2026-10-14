package blue.catbird.feature.settings

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.data.settings.AccentChoice
import blue.catbird.data.settings.AppFontFamily
import blue.catbird.data.settings.DarkThemeStyle
import blue.catbird.data.settings.TextSize
import blue.catbird.data.settings.ThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceSettingsScreen(
    onBack: () -> Unit,
    viewModel: AppearanceSettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Appearance") },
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
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
        ) {
            // Theme Mode
            item {
                SectionHeader("Color Mode")
            }

            item {
                ThemeOptionRow(
                    title = "System default",
                    subtitle = "Match system theme settings",
                    selected = uiState.themeMode == ThemeMode.SYSTEM,
                    onClick = { viewModel.setThemeMode(ThemeMode.SYSTEM) },
                )
            }

            item {
                ThemeOptionRow(
                    title = "Light",
                    subtitle = "Always use light theme",
                    selected = uiState.themeMode == ThemeMode.LIGHT,
                    onClick = { viewModel.setThemeMode(ThemeMode.LIGHT) },
                )
            }

            item {
                ThemeOptionRow(
                    title = "Dark",
                    subtitle = "Always use dark theme",
                    selected = uiState.themeMode == ThemeMode.DARK,
                    onClick = { viewModel.setThemeMode(ThemeMode.DARK) },
                )
            }

            // Dark Theme Style (visible unless Light)
            if (uiState.themeMode != ThemeMode.LIGHT) {
                item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }

                item {
                    SectionHeader("Dark Theme Style")
                }

                item {
                    ThemeOptionRow(
                        title = "Dim",
                        subtitle = "Softened dark blue-grey surfaces",
                        selected = uiState.darkThemeStyle == DarkThemeStyle.DIM,
                        onClick = { viewModel.setDarkThemeStyle(DarkThemeStyle.DIM) },
                    )
                }

                item {
                    ThemeOptionRow(
                        title = "Dark",
                        subtitle = "Deep near-black OLED surfaces",
                        selected = uiState.darkThemeStyle == DarkThemeStyle.DARK,
                        onClick = { viewModel.setDarkThemeStyle(DarkThemeStyle.DARK) },
                    )
                }
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }

            // Font Family
            item {
                SectionHeader("Typography")
            }

            item {
                ThemeOptionRow(
                    title = "System Font",
                    subtitle = "Default Android system typeface",
                    selected = uiState.fontFamily == AppFontFamily.SYSTEM,
                    onClick = { viewModel.setFontFamily(AppFontFamily.SYSTEM) },
                )
            }

            item {
                ThemeOptionRow(
                    title = "Brand Typography",
                    subtitle = "Catbird styled typeface",
                    selected = uiState.fontFamily == AppFontFamily.THEME,
                    onClick = { viewModel.setFontFamily(AppFontFamily.THEME) },
                )
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }

            // Accent Color
            item {
                SectionHeader("Accent Color")
            }

            item {
                val context = LocalContext.current
                val dynamicSwatchColor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    dynamicLightColorScheme(context).primary
                } else {
                    Color(0xFF3B608F)
                }
                val brandColors = listOf(
                    "dynamic" to (dynamicSwatchColor to "Dynamic (Material You)"),
                    "catbird" to (blue.catbird.brand.BrandConstants.CatbirdAccentLight to "Catbird Blue"),
                    "twilight" to (blue.catbird.brand.BrandConstants.TwilightAccentLight to "Twilight Indigo"),
                    "lavender" to (blue.catbird.brand.BrandConstants.LavenderAccentLight to "Lavender Purple"),
                    "aurora" to (blue.catbird.brand.BrandConstants.AuroraAccentLight to "Aurora Teal"),
                    "sunrise" to (blue.catbird.brand.BrandConstants.SunriseAccentLight to "Sunrise Orange"),
                    "dusk" to (blue.catbird.brand.BrandConstants.DuskAccentLight to "Dusk Rose"),
                    "midnight" to (blue.catbird.brand.BrandConstants.MidnightAccentLight to "Midnight Slate"),
                )

                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(brandColors, key = { it.first }) { (key, colorPair) ->
                        val (color, name) = colorPair
                        val isSelected = when (val choice = uiState.accentColor) {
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

                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(if (isSelected) RoundedCornerShape(14.dp) else CircleShape)
                                .background(color)
                                .border(
                                    width = if (isSelected) 2.5.dp else 1.dp,
                                    color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant,
                                    shape = if (isSelected) RoundedCornerShape(14.dp) else CircleShape,
                                )
                                .clickable {
                                    if (key == "dynamic") {
                                        viewModel.setAccentColor(AccentChoice.Dynamic)
                                    } else {
                                        viewModel.setAccentColor(AccentChoice.Brand(key))
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = name,
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }

            // Text Size
            item {
                SectionHeader("Text Size")
            }

            TextSize.entries.forEach { size ->
                item {
                    ListItem(
                        headlineContent = {
                            Text(
                                text = size.label,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        },
                        leadingContent = {
                            RadioButton(
                                selected = uiState.textSize == size,
                                onClick = { viewModel.setTextSize(size) },
                            )
                        },
                        modifier = Modifier.clickable { viewModel.setTextSize(size) },
                    )
                }
            }

            // Preview Card
            item {
                Spacer(modifier = Modifier.height(16.dp))
                SectionHeader("Preview")
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Preview Post",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "This is how post text will look with your current theme, font, and text size settings in Catbird.",
                            style = MaterialTheme.typography.bodyLarge,
                        )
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
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        leadingContent = {
            RadioButton(
                selected = selected,
                onClick = onClick,
            )
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}
