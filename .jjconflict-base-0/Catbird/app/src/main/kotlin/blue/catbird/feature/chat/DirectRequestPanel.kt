package blue.catbird.feature.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import blue.catbird.data.local.db.entity.DirectRequestEntity
import blue.catbird.mls.parseInvitationReference
import kotlinx.serialization.json.Json

@Composable
internal fun DirectRequestPanel(
    request: DirectRequestEntity,
    policyLoaded: Boolean,
    accepting: Boolean,
    canAccept: Boolean = policyLoaded && !accepting && request.canAccept,
    canClose: Boolean = policyLoaded && !accepting && request.canClose,
    showIntroduction: Boolean,
    onAccept: () -> Unit,
    onRefresh: () -> Unit,
    onClose: () -> Unit,
    onOpenGroupInvitation: (String) -> Unit = {},
) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("encrypted-request")) {
        Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(when (request.consent) {
                "INCOMING_PENDING" -> "Encrypted message request"
                "OUTGOING_PENDING" -> "Waiting for acceptance"
                "CLOSED" -> "Closed message request"
                else -> "First message"
            }, style = MaterialTheme.typography.titleSmall)
            if (showIntroduction && request.consent != "CLOSED") {
                Text(request.previewText?.takeIf { request.canPreview } ?: when (request.unavailableCode) {
                    "DeviceNotAddressed" -> "This device was not included when the first message was sent."
                    "ImportExpired" -> "The first message is no longer available on this device."
                    "InvalidBootstrap", "InvalidIntroduction" -> "The first message could not be verified on this device."
                    else -> "This device cannot display the first message."
                },
                    modifier = Modifier.testTag("encrypted-request-introduction"))
            }
            if (request.invitationJSON != null && request.consent != "CLOSED") {
                Text("This message includes a group invitation. Joining the group requires separate acceptance.",
                    style = MaterialTheme.typography.bodySmall)
                runCatching { parseInvitationReference(Json.parseToJsonElement(request.invitationJSON)) }.getOrNull()?.let { invitation ->
                    TextButton(onClick = { onOpenGroupInvitation(invitation.conversationId) }) { Text("View group invitation") }
                }
            }
            if (!request.canSend && request.consent != "CLOSED") {
                Text(if (request.consent == "INCOMING_PENDING")
                    "Accept to reply. Viewing this message does not send a read receipt."
                else "You can send more messages after this request is accepted.",
                    style = MaterialTheme.typography.bodySmall)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (request.canAccept || request.consent == "INCOMING_PENDING") {
                    FilledTonalButton(onClick = onAccept, enabled = canAccept,
                        modifier = Modifier.testTag("accept-encrypted-request")) {
                        Text(if (accepting) "Accepting…" else "Accept")
                    }
                }
                if (request.canClose || request.consent != "CLOSED") {
                    TextButton(onClick = onClose, enabled = canClose,
                        modifier = Modifier.testTag("close-encrypted-request")) { Text("Close request") }
                }
                TextButton(onClick = onRefresh, enabled = !accepting) { Text("Refresh") }
            }
        }
    }
}
