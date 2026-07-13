package blue.catbird.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import blue.catbird.BuildConfig

private data class LibraryInfo(
    val name: String,
    val version: String,
    val license: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    onBack: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    var licensesExpanded by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("About") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // -- Header Section ---------------------------------------------------
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Catbird",
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            item {
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }

            // -- Links Section ----------------------------------------------------
            item {
                ListItem(
                    headlineContent = { Text("Catbird Website") },
                    supportingContent = { Text("https://catbird.blue") },
                    trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { uriHandler.openUri("https://catbird.blue") }
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Bluesky Social") },
                    supportingContent = { Text("https://bsky.social") },
                    trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { uriHandler.openUri("https://bsky.social") }
                )
            }

            item {
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }

            // -- Open Source Licenses Section --------------------------------------
            item {
                ListItem(
                    headlineContent = { Text("Open source licenses") },
                    supportingContent = { Text("View third-party software details and licenses") },
                    trailingContent = {
                        val icon = if (licensesExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore
                        Icon(icon, contentDescription = if (licensesExpanded) "Collapse" else "Expand")
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { licensesExpanded = !licensesExpanded }
                )
            }

            if (licensesExpanded) {
                val libraries = listOf(
                    LibraryInfo("Jetpack Compose", "BOM 2026.03.00", "Apache License 2.0"),
                    LibraryInfo("Dagger Hilt", "2.56.2", "Apache License 2.0"),
                    LibraryInfo("Room Database", "2.7.2", "Apache License 2.0"),
                    LibraryInfo("SQLCipher", "4.14.0", "BSD 3-Clause License"),
                    LibraryInfo("Ktor Client", "3.0.2", "Apache License 2.0"),
                    LibraryInfo("Coil", "2.7.0", "Apache License 2.0"),
                    LibraryInfo("Jetpack Media3", "1.2.0", "Apache License 2.0"),
                    LibraryInfo("WorkManager", "2.9.0", "Apache License 2.0"),
                    LibraryInfo("Timber", "5.0.1", "Apache License 2.0"),
                    LibraryInfo("Lucide Icons", "2.2.1", "ISC License"),
                    // The Android app was bootstrapped from the AOSP Jetchat sample; some
                    // derived build files (build.gradle.kts, settings.gradle.kts, manifests,
                    // buildscripts/) retain AOSP headers. See ASSETS_LICENSE for shipped fonts.
                    LibraryInfo("Jetchat sample (androidx/compose-samples)", "The Android Open Source Project", "Apache License 2.0"),
                    LibraryInfo("Roboto Flex", "Google Fonts", "SIL Open Font License 1.1")
                )
                libraries.forEach { lib ->
                    item {
                        ListItem(
                            headlineContent = { Text(lib.name) },
                            supportingContent = { Text("${lib.version} • ${lib.license}") },
                            modifier = Modifier.padding(start = 16.dp)
                        )
                    }
                }
            }
        }
    }
}
