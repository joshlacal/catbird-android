package blue.catbird.feature.settings.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import blue.catbird.ui.adaptive.adaptiveDialogWidth

@Composable
fun ChangePasswordDialog(
    uiState: ChangePasswordUiState,
    onDismiss: () -> Unit,
    onRequestCode: () -> Unit,
    onSkipToCode: () -> Unit,
    onChangePassword: (code: String, password: String) -> Unit,
    onBack: () -> Unit,
) {
    var code by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.adaptiveDialogWidth(),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = when (uiState.stage) {
                    ChangePasswordStage.REQUEST_CODE -> "Change Password"
                    ChangePasswordStage.CHANGE_PASSWORD -> "Enter Reset Code"
                    ChangePasswordStage.DONE -> "Password Changed"
                },
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier = Modifier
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

                when (uiState.stage) {
                    ChangePasswordStage.REQUEST_CODE -> {
                        Text("We will email you a confirmation code to verify this change.")
                        if (uiState.isProcessing) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp))
                                Text("Sending code...")
                            }
                        }
                    }
                    ChangePasswordStage.CHANGE_PASSWORD -> {
                        Text("Enter the code sent to your email and your new password (minimum 8 characters):")
                        OutlinedTextField(
                            value = code,
                            onValueChange = { code = it },
                            label = { Text("Code (XXXXX-XXXXX)") },
                            singleLine = true,
                            enabled = !uiState.isProcessing,
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("New password") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            enabled = !uiState.isProcessing,
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (uiState.isProcessing) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp))
                                Text("Updating password...")
                            }
                        }
                    }
                    ChangePasswordStage.DONE -> {
                        Text("Your password has been changed successfully. You can now use your new password.")
                    }
                }
            }
        },
        confirmButton = {
            when (uiState.stage) {
                ChangePasswordStage.REQUEST_CODE -> {
                    Button(
                        onClick = onRequestCode,
                        enabled = !uiState.isProcessing,
                        shape = androidx.compose.foundation.shape.CircleShape,
                    ) {
                        Text("Send Code")
                    }
                }
                ChangePasswordStage.CHANGE_PASSWORD -> {
                    Button(
                        onClick = { onChangePassword(code, password) },
                        enabled = !uiState.isProcessing && code.isNotBlank() && password.length >= 8,
                        shape = androidx.compose.foundation.shape.CircleShape,
                    ) {
                        Text("Save Password")
                    }
                }
                ChangePasswordStage.DONE -> {
                    Button(
                        onClick = onDismiss,
                        shape = androidx.compose.foundation.shape.CircleShape,
                    ) {
                        Text("Close")
                    }
                }
            }
        },
        dismissButton = {
            when (uiState.stage) {
                ChangePasswordStage.REQUEST_CODE -> {
                    Row {
                        TextButton(
                            onClick = onSkipToCode,
                            shape = androidx.compose.foundation.shape.CircleShape,
                        ) {
                            Text("Already have a code?")
                        }
                        TextButton(
                            onClick = onDismiss,
                            shape = androidx.compose.foundation.shape.CircleShape,
                        ) {
                            Text("Cancel")
                        }
                    }
                }
                ChangePasswordStage.CHANGE_PASSWORD -> {
                    TextButton(
                        onClick = onBack,
                        enabled = !uiState.isProcessing,
                        shape = androidx.compose.foundation.shape.CircleShape,
                    ) {
                        Text("Back")
                    }
                }
                ChangePasswordStage.DONE -> Unit
            }
        },
    )
}
