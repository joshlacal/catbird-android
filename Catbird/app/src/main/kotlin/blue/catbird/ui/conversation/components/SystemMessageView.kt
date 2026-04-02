package blue.catbird.ui.conversation.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import blue.catbird.services.mls.SystemMessageType

@Composable
fun SystemMessageView(
    systemMessageType: SystemMessageType,
    actorDisplayName: String?,
    targetDisplayName: String?,
    modifier: Modifier = Modifier
) {
    val icon = systemMessageType.icon()
    val displayText = formatSystemMessage(systemMessageType, actorDisplayName, targetDisplayName)

    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier
                .size(14.dp)
                .padding(end = 4.dp)
        )
        Text(
            text = displayText,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
        )
    }
}

private fun SystemMessageType.icon(): ImageVector = when (this) {
    SystemMessageType.MEMBER_JOINED -> Icons.Default.PersonAdd
    SystemMessageType.MEMBER_LEFT -> Icons.Default.PersonRemove
    SystemMessageType.MEMBER_REMOVED -> Icons.Default.PersonRemove
    SystemMessageType.MEMBER_KICKED -> Icons.Default.Block
    SystemMessageType.EPOCH_ROTATED -> Icons.Default.Lock
    SystemMessageType.GROUP_CREATED -> Icons.Default.GroupAdd
    SystemMessageType.ADMIN_PROMOTED -> Icons.Default.Star
    SystemMessageType.DEVICE_ADDED -> Icons.Default.PhoneAndroid
    SystemMessageType.INFO_MESSAGE -> Icons.Default.Info
}

private fun formatSystemMessage(
    type: SystemMessageType,
    actorName: String?,
    targetName: String?
): String = when (type) {
    SystemMessageType.MEMBER_JOINED ->
        if (targetName != null) "$targetName joined the conversation"
        else "A member joined the conversation"

    SystemMessageType.MEMBER_LEFT ->
        if (targetName != null) "$targetName left the conversation"
        else "A member left the conversation"

    SystemMessageType.MEMBER_REMOVED ->
        if (targetName != null && actorName != null) "$targetName was removed by $actorName"
        else if (targetName != null) "$targetName was removed"
        else "A member was removed"

    SystemMessageType.MEMBER_KICKED ->
        if (targetName != null) "$targetName was removed"
        else "A member was removed"

    SystemMessageType.EPOCH_ROTATED -> "Security keys updated"

    SystemMessageType.GROUP_CREATED ->
        if (actorName != null) "$actorName created this conversation"
        else "Conversation created"

    SystemMessageType.ADMIN_PROMOTED ->
        if (targetName != null && actorName != null) "$actorName promoted $targetName to admin"
        else if (targetName != null) "$targetName was promoted to admin"
        else "A member was promoted to admin"

    SystemMessageType.DEVICE_ADDED ->
        if (targetName != null) "$targetName added a new device"
        else "A new device was added"

    SystemMessageType.INFO_MESSAGE -> "System message"
}
