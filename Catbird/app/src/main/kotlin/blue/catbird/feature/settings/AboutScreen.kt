package blue.catbird.feature.settings

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import blue.catbird.BuildConfig
import blue.catbird.R
import blue.catbird.services.billing.SupportTipNotice
import blue.catbird.services.billing.SupportTipProduct
import blue.catbird.services.billing.SupportTipStore
import blue.catbird.services.billing.SupportTipUiState
import blue.catbird.theme.CatbirdCornerShapes
import blue.catbird.theme.LocalCatbirdMaterials
import blue.catbird.theme.LocalCatbirdSemanticColors
import blue.catbird.theme.topBarInlineTitleStyle
import blue.catbird.ui.components.CatbirdLockup
import blue.catbird.ui.components.LockupOrientation
import blue.catbird.ui.components.WordmarkVariant
import blue.catbird.ui.insets.CatbirdWindowInsets
import blue.catbird.util.LocalCrashLogStore
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.launch

object LegalLinks {
    const val CATBIRD_PRIVACY = "https://catbird.blue/privacy"
    const val TOS = "https://bsky.social/about/support/tos"
    const val PRIVACY = "https://bsky.social/about/support/privacy-policy"
    const val COMMUNITY_GUIDELINES = "https://bsky.social/about/support/community-guidelines"
    const val COPYRIGHT = "https://bsky.social/support/copyright"
    const val STATUS = "https://status.bsky.app"
}

object SupportLinks {
    const val CATBIRD_SUPPORT = "https://catbird.blue/support"
    const val BLUESKY_HELP_CENTER = "https://bsky.social/about/support"
    const val BLUESKY_SUPPORT = "https://blueskyweb.zendesk.com/hc/en-us"
    const val NETWORK_STATUS = LegalLinks.STATUS
    const val REPORT_BUG = "https://github.com/joshlacal/catbird-android/issues/new"
}

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface SupportTipStoreEntryPoint {
    fun supportTipStore(): SupportTipStore
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

private data class LibraryInfo(
    val name: String,
    val version: String,
    val license: String,
)

private fun openExternalUriSafely(
    uriHandler: UriHandler,
    context: Context,
    url: String,
) {
    runCatching {
        uriHandler.openUri(url)
    }.onFailure {
        Toast.makeText(context, "Unable to open link in browser", Toast.LENGTH_SHORT).show()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    onBack: () -> Unit,
    showBackButton: Boolean = true,
    supportTipStore: SupportTipStore? = null,
    companionSlot: (@Composable () -> Unit)? = null,
) {
    val uriHandler = LocalUriHandler.current
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val resolvedTipStore =
        remember(supportTipStore, context) {
            supportTipStore
                ?: runCatching {
                    EntryPointAccessors
                        .fromApplication(
                            context.applicationContext,
                            SupportTipStoreEntryPoint::class.java,
                        ).supportTipStore()
                }.getOrNull()
        }
    val tipUiState by (
        resolvedTipStore?.uiState
            ?: remember { kotlinx.coroutines.flow.MutableStateFlow(SupportTipUiState()) }
    ).collectAsState()

    LaunchedEffect(resolvedTipStore) {
        resolvedTipStore?.ensureProductsLoaded()
    }

    var showLicenses by remember { mutableStateOf(false) }
    val cardMaterial = LocalCatbirdMaterials.current.glassSubtle

    val libraries =
        remember {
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
        contentWindowInsets = CatbirdWindowInsets.scaffoldContentWindowInsets(),
        topBar = {
            TopAppBar(
                windowInsets = CatbirdWindowInsets.topAppBarWindowInsets(),
                title = { Text(stringResource(R.string.settings_row_about), style = topBarInlineTitleStyle()) },
                navigationIcon = {
                    if (showBackButton) {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                            )
                        }
                    }
                },
            )
        },
    ) { paddingValues ->
        PullToRefreshBox(
            isRefreshing = tipUiState.isRefreshing,
            onRefresh = { resolvedTipStore?.refreshProducts() },
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .consumeWindowInsets(paddingValues),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
            ) {
                // App Header — canonical Catbird wordmark lockup
                item {
                    Surface(
                        shape = CatbirdCornerShapes.xl,
                        color = cardMaterial.containerColor,
                        tonalElevation = cardMaterial.tonalElevation,
                        border = if (cardMaterial.isOpaqueFallback) cardMaterial.borderStroke() else null,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Column(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            CatbirdLockup(
                                orientation = LockupOrientation.Horizontal,
                                variant = WordmarkVariant.SurfaceTinted,
                                fontSize = 34.sp,
                                includeClearSpace = false,
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = stringResource(R.string.settings_detail_a_modern_bluesky_client_with_end),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }

                // Support Catbird — inline Google Play Billing one-time tip jar
                item {
                    SettingsSectionHeader("Support Catbird")
                }

                item {
                    SupportCatbirdSection(
                        uiState = tipUiState,
                        onSelectTip = { productId ->
                            resolvedTipStore?.purchase(context.findActivity(), productId)
                        },
                        onRetry = {
                            resolvedTipStore?.loadProducts(isRefresh = false)
                        },
                        companionSlot = companionSlot,
                    )
                }

                // Get Help
                item {
                    SettingsSectionHeader("Get Help")
                }

                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                    ) {
                        Column {
                            ExternalLinkRow(
                                title = "Catbird Support",
                                subtitle = "Guides, FAQs, and direct help for Catbird",
                                onClick = { openExternalUriSafely(uriHandler, context, SupportLinks.CATBIRD_SUPPORT) },
                            )
                            AboutRowDivider()
                            ExternalLinkRow(
                                title = "Bluesky Help Center",
                                subtitle = "Account, feed, and protocol documentation",
                                onClick = { openExternalUriSafely(uriHandler, context, SupportLinks.BLUESKY_HELP_CENTER) },
                            )
                            AboutRowDivider()
                            ExternalLinkRow(
                                title = "Contact Bluesky Support",
                                subtitle = "Submit an account or moderation request",
                                onClick = { openExternalUriSafely(uriHandler, context, SupportLinks.BLUESKY_SUPPORT) },
                            )
                            AboutRowDivider()
                            ExternalLinkRow(
                                title = "Bluesky Network Status",
                                subtitle = "Check live service incidents and uptime",
                                onClick = { openExternalUriSafely(uriHandler, context, SupportLinks.NETWORK_STATUS) },
                            )
                            AboutRowDivider()
                            ExternalLinkRow(
                                title = "Report a Bug",
                                subtitle = "Open an issue on GitHub for Catbird Android",
                                onClick = { openExternalUriSafely(uriHandler, context, SupportLinks.REPORT_BUG) },
                            )
                        }
                    }
                }

                // Legal links
                item {
                    SettingsSectionHeader("Legal & Policies")
                }

                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                    ) {
                        Column {
                            ExternalLinkRow(
                                title = "Catbird Privacy Policy",
                                onClick = { openExternalUriSafely(uriHandler, context, LegalLinks.CATBIRD_PRIVACY) },
                            )
                            AboutRowDivider()
                            ExternalLinkRow(
                                title = "Terms of Service",
                                onClick = { openExternalUriSafely(uriHandler, context, LegalLinks.TOS) },
                            )
                            AboutRowDivider()
                            ExternalLinkRow(
                                title = "Bluesky Privacy Policy",
                                onClick = { openExternalUriSafely(uriHandler, context, LegalLinks.PRIVACY) },
                            )
                            AboutRowDivider()
                            ExternalLinkRow(
                                title = "Community Guidelines",
                                onClick = { openExternalUriSafely(uriHandler, context, LegalLinks.COMMUNITY_GUIDELINES) },
                            )
                            AboutRowDivider()
                            ExternalLinkRow(
                                title = "Copyright Policy",
                                onClick = { openExternalUriSafely(uriHandler, context, LegalLinks.COPYRIGHT) },
                            )
                        }
                    }
                }

                // Build information
                item {
                    SettingsSectionHeader("Build Information")
                }

                item {
                    val versionString = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                    ) {
                        Column {
                            ListItem(
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                headlineContent = { Text(stringResource(R.string.settings_detail_version)) },
                                supportingContent = {
                                    Text(
                                        text = versionString,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                },
                                modifier =
                                    Modifier.clickable {
                                        val diagnosticInfo =
                                            "Version: ${BuildConfig.VERSION_NAME} ; " +
                                                "Build: ${BuildConfig.VERSION_CODE} ; " +
                                                "Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) ; " +
                                                "Device: ${Build.MANUFACTURER} ${Build.MODEL}"
                                        coroutineScope.launch {
                                            clipboard.setClipEntry(
                                                ClipEntry(ClipData.newPlainText("Diagnostic Info", diagnosticInfo)),
                                            )
                                            Toast.makeText(context, "Diagnostic info copied to clipboard", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                            )
                            AboutRowDivider()
                            ListItem(
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                headlineContent = { Text(stringResource(R.string.settings_detail_export_last_crash_log)) },
                                supportingContent = {
                                    Text(stringResource(R.string.settings_detail_share_the_last_sanitized_crash_stack))
                                },
                                leadingContent = {
                                    Icon(
                                        imageVector = Icons.Filled.BugReport,
                                        contentDescription = null,
                                    )
                                },
                                trailingContent = {
                                    Icon(
                                        imageVector = Icons.Filled.Share,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                modifier =
                                    Modifier.clickable {
                                        val crashLog = LocalCrashLogStore.readLastCrashLog(context)
                                        if (crashLog == null) {
                                            Toast.makeText(context, "No crash log recorded on this device", Toast.LENGTH_SHORT).show()
                                        } else {
                                            val shareIntent =
                                                Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(Intent.EXTRA_SUBJECT, "Catbird Android Crash Log")
                                                    putExtra(Intent.EXTRA_TEXT, crashLog)
                                                }
                                            runCatching {
                                                context.startActivity(Intent.createChooser(shareIntent, "Export Crash Log"))
                                            }.onFailure {
                                                Toast.makeText(context, "Unable to open share sheet", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    },
                            )
                            AboutRowDivider()
                            ListItem(
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                headlineContent = { Text(stringResource(R.string.settings_detail_open_source_licenses)) },
                                trailingContent = {
                                    Icon(
                                        imageVector = if (showLicenses) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                        contentDescription = if (showLicenses) "Collapse" else "Expand",
                                    )
                                },
                                modifier =
                                    Modifier.clickable {
                                        showLicenses = !showLicenses
                                    },
                            )
                        }
                    }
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

                item { Spacer(modifier = Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
internal fun SupportCatbirdSection(
    uiState: SupportTipUiState,
    onSelectTip: (String) -> Unit,
    onRetry: () -> Unit,
    companionSlot: (@Composable () -> Unit)? = null,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (companionSlot != null) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    companionSlot()
                }
            }

            Text(
                text = stringResource(R.string.settings_detail_optional_tips_help_fund_independent_development),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 8.dp),
            )

            when (val notice = uiState.statusNotice) {
                is SupportTipNotice.ThankYou -> {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Favorite,
                                contentDescription = null,
                                tint = LocalCatbirdSemanticColors.current.like,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = notice.message,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }

                is SupportTipNotice.Pending -> {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Schedule,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = notice.message,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }

                null -> Unit
            }

            if (uiState.errorMessage != null && uiState.products.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(start = 12.dp, top = 6.dp, end = 4.dp, bottom = 6.dp),
                    ) {
                        Text(
                            text = uiState.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onRetry) {
                            Text(stringResource(R.string.misc_try_again))
                        }
                    }
                }
            }

            when {
                uiState.isLoading && uiState.products.isEmpty() -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                        Text(
                            text = stringResource(R.string.settings_detail_loading_tip_options),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                uiState.products.isNotEmpty() -> {
                    uiState.products.forEachIndexed { index, product ->
                        if (index > 0) {
                            AboutRowDivider()
                        }
                        SupportTipRow(
                            product = product,
                            isPurchasingThis = uiState.purchasingProductId == product.productId,
                            isAnyPurchaseInProgress = uiState.isPurchasing,
                            onClick = { onSelectTip(product.productId) },
                        )
                    }
                }

                else -> {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = uiState.errorMessage ?: SupportTipStore.UNAVAILABLE_CATALOG_MESSAGE,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FilledTonalButton(
                            onClick = onRetry,
                            shape = CatbirdCornerShapes.pill,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.misc_try_again))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SupportTipRow(
    product: SupportTipProduct,
    isPurchasingThis: Boolean,
    isAnyPurchaseInProgress: Boolean,
    onClick: () -> Unit,
) {
    val accessibilityLabel =
        if (isPurchasingThis) {
            "${product.displayName}, ${product.formattedPrice}, purchasing"
        } else {
            "${product.displayName}, ${product.formattedPrice}"
        }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(enabled = !isAnyPurchaseInProgress, onClick = onClick)
                .semantics(mergeDescendants = true) {
                    contentDescription = accessibilityLabel
                }.padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(
            text = product.displayName,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Box(
                modifier =
                    Modifier
                        .widthIn(min = 72.dp)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (isPurchasingThis) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                } else {
                    Text(
                        text = product.formattedPrice,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun ExternalLinkRow(
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        trailingContent = {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                contentDescription = "Opens external website",
                modifier =
                    Modifier
                        .padding(end = 4.dp)
                        .size(18.dp),
            )
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun AboutRowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
    )
}
