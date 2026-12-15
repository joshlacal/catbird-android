package blue.catbird.feature.settings.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import blue.catbird.ui.adaptive.adaptiveDialogWidth

@Composable
fun DeleteAccountDialog(
    uiState: DangerZoneUiState,
    onDismiss: () -> Unit,
    onSendCode: () -> Unit,
    onAdvanceToConfirm: (code: String, password: String) -> Unit,
    onConfirmDelete: (code: String, password: String) -> Unit,
    onSwitchToDeactivate: () -> Unit,
) {
    var code by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.adaptiveDialogWidth(),
        shape = RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                "Delete Account",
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

                when (uiState.deleteStep) {
                    DeleteStep.SEND_CODE -> {
                        Text(
                            "Deleting your account will permanently erase your encrypted MLS chat history, " +
                                "device keys, and Partridge encrypted backups first, then delete your AT Protocol " +
                                "profile, posts, and repository data. This action cannot be undone.",
                        )
                        Text(
                            "We will email a verification code to ${uiState.email ?: "your account email"} to confirm.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    DeleteStep.VERIFY_CODE -> {
                        Text("Enter the verification code sent to your email and your account password:")
                        OutlinedTextField(
                            value = code,
                            onValueChange = { code = it },
                            label = { Text("Confirmation Code") },
                            singleLine = true,
                            enabled = !uiState.deletePending,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("Account Password") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            enabled = !uiState.deletePending,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    DeleteStep.CONFIRM -> {
                        Text(
                            "Are you completely sure you want to delete your account @${uiState.handle ?: "..."}?",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Text(
                            "All encrypted MLS chat data, device keys, Partridge encrypted backups, " +
                                "and AT Protocol account data will be permanently wiped.",
                        )
                    }
                }

                if (uiState.deletePending) {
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
            when (uiState.deleteStep) {
                DeleteStep.SEND_CODE -> {
                    Button(
                        onClick = onSendCode,
                        enabled = !uiState.deletePending,
                        shape = CircleShape,
                    ) {
                        Text("Send Code")
                    }
                }
                DeleteStep.VERIFY_CODE -> {
                    Button(
                        onClick = { onAdvanceToConfirm(code, password) },
                        enabled = !uiState.deletePending && code.isNotBlank() && password.length >= 8,
                        shape = CircleShape,
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                    ) {
                        Text("Continue")
                    }
                }
                DeleteStep.CONFIRM -> {
                    Button(
                        onClick = { onConfirmDelete(code, password) },
                        enabled = !uiState.deletePending,
                        shape = CircleShape,
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                    ) {
                        Text("Permanently Delete")
                    }
                }
            }
        },
        dismissButton = {
            when (uiState.deleteStep) {
                DeleteStep.SEND_CODE -> {
                    Row {
                        TextButton(
                            onClick = onSwitchToDeactivate,
                            shape = CircleShape,
                        ) {
                            Text("Deactivate instead")
                        }
                        TextButton(
                            onClick = onDismiss,
                            shape = CircleShape,
                        ) {
                            Text("Cancel")
                        }
                    }
                }
                DeleteStep.VERIFY_CODE, DeleteStep.CONFIRM -> {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !uiState.deletePending,
                        shape = CircleShape,
                    ) {
                        Text("Cancel")
                    }
                }
            }
        },
    )
}
