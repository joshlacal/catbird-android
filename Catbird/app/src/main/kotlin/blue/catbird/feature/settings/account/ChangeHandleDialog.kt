package blue.catbird.feature.settings.account

import android.content.ClipData
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import blue.catbird.theme.CatbirdMotionTransitions
import blue.catbird.ui.adaptive.adaptiveDialogWidth
import kotlinx.coroutines.launch

@Composable
fun ChangeHandleDialog(
    uiState: ChangeHandleUiState,
    onDismiss: () -> Unit,
    onSubdomainChanged: (String) -> Unit,
    onSaveProvidedHandle: () -> Unit,
    onDomainChanged: (String) -> Unit,
    onVerifyDomain: (useDns: Boolean) -> Unit,
    onSaveOwnDomain: () -> Unit,
    onSwitchPage: (HandlePage) -> Unit,
) {
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    var ownDomainTab by remember { mutableIntStateOf(0) }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.adaptiveDialogWidth(),
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text =
                    if (uiState.success) {
                        "Handle Updated"
                    } else if (uiState.page == HandlePage.PROVIDED) {
                        "Change Handle"
                    } else {
                        "Use Custom Domain"
                    },
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .imePadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (uiState.error != null) {
                    Text(
                        text = uiState.error,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                if (uiState.success) {
                    Text("Your handle has been updated successfully!")
                } else {
                    val forwardTransform = CatbirdMotionTransitions.stepContentTransform(forward = true)
                    val backwardTransform = CatbirdMotionTransitions.stepContentTransform(forward = false)
                    AnimatedContent(
                        targetState = uiState.page,
                        transitionSpec = {
                            if (targetState == HandlePage.OWN_DOMAIN) forwardTransform else backwardTransform
                        },
                        label = "handle_page",
                    ) { page ->
                        when (page) {
                            HandlePage.PROVIDED -> {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val host = uiState.host ?: "bsky.social"
                                    OutlinedTextField(
                                        value = uiState.subdomain,
                                        onValueChange = onSubdomainChanged,
                                        label = { Text("Handle") },
                                        suffix = { Text(".$host") },
                                        singleLine = true,
                                        enabled = !uiState.isPending,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    if (uiState.subdomain.isNotBlank()) {
                                        Text(
                                            text = "Your full handle will be @${uiState.subdomain.trim()}.$host",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = { onSwitchPage(HandlePage.OWN_DOMAIN) },
                                        shape = androidx.compose.foundation.shape.CircleShape,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text("I have my own domain")
                                    }
                                }
                            }
                            HandlePage.OWN_DOMAIN -> {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(
                                        value = uiState.ownDomain,
                                        onValueChange = onDomainChanged,
                                        label = { Text("Domain (e.g. example.com)") },
                                        singleLine = true,
                                        enabled = !uiState.isPending,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    PrimaryTabRow(selectedTabIndex = ownDomainTab) {
                                        Tab(
                                            selected = ownDomainTab == 0,
                                            onClick = { ownDomainTab = 0 },
                                            text = { Text("DNS Panel") },
                                        )
                                        Tab(
                                            selected = ownDomainTab == 1,
                                            onClick = { ownDomainTab = 1 },
                                            text = { Text("No DNS Panel") },
                                        )
                                    }

                                    val did = uiState.currentDid ?: "did:plc:..."
                                    val domain = uiState.ownDomain.ifBlank { "example.com" }

                                    if (ownDomainTab == 0) {
                                        Column(
                                            modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .background(
                                                        MaterialTheme.colorScheme.surfaceContainerLow,
                                                        RoundedCornerShape(14.dp),
                                                    ).padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Text("Add a TXT record to your DNS:", style = MaterialTheme.typography.labelSmall)
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    "Host: _atproto.$domain\nValue: did=$did",
                                                    fontFamily = FontFamily.Monospace,
                                                    style = MaterialTheme.typography.bodySmall,
                                                )
                                                IconButton(onClick = {
                                                    coroutineScope.launch {
                                                        clipboard.setClipEntry(
                                                            ClipEntry(ClipData.newPlainText("DNS TXT Value", "did=$did")),
                                                        )
                                                        Toast.makeText(context, "Copied DID value", Toast.LENGTH_SHORT).show()
                                                    }
                                                }) {
                                                    Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy TXT value")
                                                }
                                            }
                                        }
                                    } else {
                                        Column(
                                            modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .background(
                                                        MaterialTheme.colorScheme.surfaceContainerLow,
                                                        RoundedCornerShape(14.dp),
                                                    ).padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Text("Upload a text file at:", style = MaterialTheme.typography.labelSmall)
                                            Text(
                                                "https://$domain/.well-known/atproto-did",
                                                fontFamily = FontFamily.Monospace,
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                            Text("File content:", style = MaterialTheme.typography.labelSmall)
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    did,
                                                    fontFamily = FontFamily.Monospace,
                                                    style = MaterialTheme.typography.bodySmall,
                                                )
                                                IconButton(onClick = {
                                                    coroutineScope.launch {
                                                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("DID", did)))
                                                        Toast.makeText(context, "Copied DID", Toast.LENGTH_SHORT).show()
                                                    }
                                                }) {
                                                    Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy DID")
                                                }
                                            }
                                        }
                                    }

                                    OutlinedButton(
                                        onClick = { onSwitchPage(HandlePage.PROVIDED) },
                                        shape = androidx.compose.foundation.shape.CircleShape,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text("Use provided handle instead")
                                    }
                                }
                            }
                        }
                    }
                }

                if (uiState.isPending) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                        Text("Processing...")
                    }
                }
            }
        },
        confirmButton = {
            if (uiState.success) {
                Button(
                    onClick = onDismiss,
                    shape = androidx.compose.foundation.shape.CircleShape,
                ) {
                    Text("Done")
                }
            } else if (uiState.page == HandlePage.PROVIDED) {
                Button(
                    onClick = onSaveProvidedHandle,
                    enabled = !uiState.isPending && (uiState.validation?.overall == true),
                    shape = androidx.compose.foundation.shape.CircleShape,
                ) {
                    Text("Save")
                }
            } else {
                if (uiState.domainVerified) {
                    Button(
                        onClick = onSaveOwnDomain,
                        enabled = !uiState.isPending,
                        shape = androidx.compose.foundation.shape.CircleShape,
                    ) {
                        Text("Update to ${uiState.ownDomain.trim()}")
                    }
                } else {
                    Button(
                        onClick = { onVerifyDomain(ownDomainTab == 0) },
                        enabled = !uiState.isPending && uiState.ownDomain.isNotBlank(),
                        shape = androidx.compose.foundation.shape.CircleShape,
                    ) {
                        Text("Verify DNS Record")
                    }
                }
            }
        },
        dismissButton = {
            if (!uiState.success) {
                TextButton(
                    onClick = onDismiss,
                    shape = androidx.compose.foundation.shape.CircleShape,
                ) {
                    Text("Cancel")
                }
            }
        },
    )
}
