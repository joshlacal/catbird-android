package blue.catbird.feature.settings

import android.os.Build
import android.widget.Toast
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
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import blue.catbird.BuildConfig

object LegalLinks {
    const val TOS = "https://bsky.social/about/support/tos"
    const val PRIVACY = "https://bsky.social/about/support/privacy-policy"
    const val COMMUNITY_GUIDELINES = "https://bsky.social/about/support/community-guidelines"
    const val COPYRIGHT = "https://bsky.social/support/copyright"
    const val STATUS = "https://status.bsky.app"
}

private data class LibraryInfo(
    val name: String,
    val version: String,
    val license: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    onBack: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    var showLicenses by remember { mutableStateOf(false) }

    val libraries = remember {
        listOf(
            LibraryInfo("Jetpack Compose", "1.7.0", "Apache 2.0"),
            LibraryInfo("Kotlin", "2.2.0", "Apache 2.0"),
            LibraryInfo("Hilt", "2.51.1", "Apache 2.0"),
            LibraryInfo("Room", "2.6.1", "Apache 2.0"),
            LibraryInfo("Ktor", "2.3.12", "Apache 2.0"),
            LibraryInfo("Coil", "2.7.0", "Apache 2.0"),
            LibraryInfo("Kotlinx Coroutines", "1.8.1", "Apache 2.0"),
            LibraryInfo("Kotlinx Serialization", "1.7.1", "Apache 2.0"),
            LibraryInfo("Material 3", "1.3.0", "Apache 2.0"),
            LibraryInfo("Timber", "5.0.1", "Apache 2.0"),
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("About") },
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
            // App Header
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "Catbird",
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "A modern Bluesky client with End-to-End Encrypted MLS messaging",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item { HorizontalDivider() }

            // Legal links
            item {
                SectionHeader("Legal & Policies")
            }

            item {
                ListItem(
                    headlineContent = { Text("Terms of Service") },
                    trailingContent = {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForwardIos,
                            contentDescription = null,
                            modifier = Modifier.padding(end = 4.dp),
                        )
                    },
                    modifier = Modifier.clickable {
                        uriHandler.openUri(LegalLinks.TOS)
                    },
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Privacy Policy") },
                    trailingContent = {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForwardIos,
                            contentDescription = null,
                            modifier = Modifier.padding(end = 4.dp),
                        )
                    },
                    modifier = Modifier.clickable {
                        uriHandler.openUri(LegalLinks.PRIVACY)
                    },
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Community Guidelines") },
                    trailingContent = {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForwardIos,
                            contentDescription = null,
                            modifier = Modifier.padding(end = 4.dp),
                        )
                    },
                    modifier = Modifier.clickable {
                        uriHandler.openUri(LegalLinks.COMMUNITY_GUIDELINES)
                    },
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Copyright Policy") },
                    trailingContent = {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForwardIos,
                            contentDescription = null,
                            modifier = Modifier.padding(end = 4.dp),
                        )
                    },
                    modifier = Modifier.clickable {
                        uriHandler.openUri(LegalLinks.COPYRIGHT)
                    },
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("Status Page") },
                    trailingContent = {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForwardIos,
                            contentDescription = null,
                            modifier = Modifier.padding(end = 4.dp),
                        )
                    },
                    modifier = Modifier.clickable {
                        uriHandler.openUri(LegalLinks.STATUS)
                    },
                )
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }

            // Build information
            item {
                SectionHeader("Build Information")
            }

            item {
                val versionString = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
                ListItem(
                    headlineContent = { Text("Version") },
                    supportingContent = {
                        Text(
                            text = versionString,
                            fontFamily = FontFamily.Monospace,
                        )
                    },
                    modifier = Modifier.clickable {
                        val diagnosticInfo = "Version: ${BuildConfig.VERSION_NAME} ; Build: ${BuildConfig.VERSION_CODE} ; Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) ; Device: ${Build.MANUFACTURER} ${Build.MODEL}"
                        clipboardManager.setText(AnnotatedString(diagnosticInfo))
                        Toast.makeText(context, "Diagnostic info copied to clipboard", Toast.LENGTH_SHORT).show()
                    },
                )
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp)) }

            // Open Source Licenses
            item {
                ListItem(
                    headlineContent = { Text("Open Source Licenses") },
                    trailingContent = {
                        Icon(
                            imageVector = if (showLicenses) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = if (showLicenses) "Collapse" else "Expand",
                        )
                    },
                    modifier = Modifier.clickable {
                        showLicenses = !showLicenses
                    },
                )
            }

            if (showLicenses) {
                items(
                    count = libraries.size,
                    key = { libraries[it].name },
                ) { index ->
                    val lib = libraries[index]
                    ListItem(
                        headlineContent = { Text(lib.name) },
                        supportingContent = { Text("${lib.version} \u2022 ${lib.license}") },
                        modifier = Modifier.padding(start = 16.dp),
                    )
                }
            }
        }
    }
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
