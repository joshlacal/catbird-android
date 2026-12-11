package blue.catbird.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.ui.adaptive.adaptiveDialogWidth

@Composable
fun AltBadge(
    text: String,
    modifier: Modifier = Modifier,
    large: Boolean = LocalAccessibilityPreferences.current.largeAltBadgeEnabled,
) {
    if (text.isBlank()) return

    var showDialog by remember { mutableStateOf(false) }

    Box(
        modifier =
            modifier
                .clickable(
                    role = Role.Button,
                    onClickLabel = "View image description",
                ) { showDialog = true }
                .semantics {
                    role = Role.Button
                    contentDescription = "View image description"
                }.minimumInteractiveComponentSize(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.Black)
                    .padding(
                        horizontal = if (large) 6.dp else 4.dp,
                        vertical = if (large) 4.dp else 2.dp,
                    ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "ALT",
                color = Color.White,
                fontSize = if (large) 12.sp else 9.sp,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }

    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            modifier = Modifier.adaptiveDialogWidth(),
            title = { Text(text = "Alt Text") },
            text = {
                SelectionContainer {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showDialog = false }) {
                    Text("Close")
                }
            },
        )
    }
}

@Composable
fun GifBadge(
    modifier: Modifier = Modifier,
    large: Boolean = LocalAccessibilityPreferences.current.largeAltBadgeEnabled,
) {
    Box(
        modifier =
            modifier
                .clip(RoundedCornerShape(4.dp))
                .background(Color.Black)
                .padding(
                    horizontal = if (large) 6.dp else 4.dp,
                    vertical = if (large) 4.dp else 2.dp,
                ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "GIF",
            color = Color.White,
            fontSize = if (large) 12.sp else 9.sp,
            style = MaterialTheme.typography.labelSmall,
        )
    }
}
