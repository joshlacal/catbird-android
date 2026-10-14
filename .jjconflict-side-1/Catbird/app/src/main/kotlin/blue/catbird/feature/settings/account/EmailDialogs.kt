package blue.catbird.feature.settings.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import blue.catbird.feature.settings.EmailFlowState
import blue.catbird.ui.adaptive.adaptiveDialogWidth

@Composable
fun VerifyEmailDialog(
    currentEmail: String?,
    flowState: EmailFlowState,
    onDismiss: () -> Unit,
    onSendCode: () -> Unit,
    onSubmitCode: (token: String) -> Unit,
) {
    var codeInput by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.adaptiveDialogWidth(),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                "Verify Email",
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
                when (flowState) {
                    is EmailFlowState.Idle -> {
                        Text(
                            "We will send a verification code to ${currentEmail ?: "your email address"} to confirm it belongs to you."
                        )
                    }
                    is EmailFlowState.Sending -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp))
                            Text("Sending verification code...")
                        }
                    }
                    is EmailFlowState.AwaitingVerifyCode -> {
                        Text("Enter the verification code sent to ${currentEmail ?: "your email"}:")
                        OutlinedTextField(
                            value = codeInput,
                            onValueChange = { codeInput = it },
                            label = { Text("Verification code") },
                            singleLine = true,
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    is EmailFlowState.Error -> {
                        Text(
                            text = flowState.message,
                            color = MaterialTheme.colorScheme.error,
                        )
                        OutlinedTextField(
                            value = codeInput,
                            onValueChange = { codeInput = it },
                            label = { Text("Verification code") },
                            singleLine = true,
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    is EmailFlowState.Done -> {
                        Text("Your email has been verified successfully!")
                    }
                    else -> Unit
                }
            }
        },
        confirmButton = {
            when (flowState) {
                is EmailFlowState.Idle -> {
                    Button(
                        onClick = onSendCode,
                        shape = androidx.compose.foundation.shape.CircleShape,
                    ) {
                        Text("Send Code")
                    }
                }
                is EmailFlowState.AwaitingVerifyCode, is EmailFlowState.Error -> {
                    Button(
                        onClick = { onSubmitCode(codeInput) },
                        enabled = codeInput.isNotBlank(),
                        shape = androidx.compose.foundation.shape.CircleShape,
                    ) {
                        Text("Verify")
                    }
                }
                is EmailFlowState.Done -> {
                    Button(
                        onClick = onDismiss,
                        shape = androidx.compose.foundation.shape.CircleShape,
                    ) {
                        Text("Done")
                    }
                }
                else -> Unit
            }
        },
        dismissButton = {
            if (flowState !is EmailFlowState.Done) {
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

@Composable
fun UpdateEmailDialog(
    flowState: EmailFlowState,
    onDismiss: () -> Unit,
    onStartUpdate: () -> Unit,
    onSubmitUpdate: (newEmail: String, token: String?) -> Unit,
) {
    var newEmail by rememberSaveable { mutableStateOf("") }
    var token by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.adaptiveDialogWidth(),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                "Update Email",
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
                when (flowState) {
                    is EmailFlowState.Idle -> {
                        Text("Enter your new email address. If your current email is verified, a security token will be sent to your old address.")
                        OutlinedTextField(
                            value = newEmail,
                            onValueChange = { newEmail = it },
                            label = { Text("New email address") },
                            singleLine = true,
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    is EmailFlowState.Sending -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp))
                            Text("Requesting email update...")
                        }
                    }
                    is EmailFlowState.AwaitingUpdate -> {
                        OutlinedTextField(
                            value = newEmail,
                            onValueChange = { newEmail = it },
                            label = { Text("New email address") },
                            singleLine = true,
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (flowState.tokenRequired) {
                            Text(
                                "A confirmation code was sent to your current email. Please enter it below to confirm this change:",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            OutlinedTextField(
                                value = token,
                                onValueChange = { token = it },
                                label = { Text("Security Code from current email") },
                                singleLine = true,
                                shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    is EmailFlowState.Error -> {
                        Text(
                            text = flowState.message,
                            color = MaterialTheme.colorScheme.error,
                        )
                        OutlinedTextField(
                            value = newEmail,
                            onValueChange = { newEmail = it },
                            label = { Text("New email address") },
                            singleLine = true,
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = token,
                            onValueChange = { token = it },
                            label = { Text("Security Code (if required)") },
                            singleLine = true,
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    is EmailFlowState.Done -> {
                        Text("Your email has been updated successfully!")
                    }
                    else -> Unit
                }
            }
        },
        confirmButton = {
            when (flowState) {
                is EmailFlowState.Idle -> {
                    Button(
                        onClick = onStartUpdate,
                        enabled = newEmail.isNotBlank(),
                        shape = androidx.compose.foundation.shape.CircleShape,
                    ) {
                        Text("Continue")
                    }
                }
                is EmailFlowState.AwaitingUpdate, is EmailFlowState.Error -> {
                    Button(
                        onClick = { onSubmitUpdate(newEmail, token.takeIf { it.isNotBlank() }) },
                        enabled = newEmail.isNotBlank(),
                        shape = androidx.compose.foundation.shape.CircleShape,
                    ) {
                        Text("Update Email")
                    }
                }
                is EmailFlowState.Done -> {
                    Button(
                        onClick = onDismiss,
                        shape = androidx.compose.foundation.shape.CircleShape,
                    ) {
                        Text("Done")
                    }
                }
                else -> Unit
            }
        },
        dismissButton = {
            if (flowState !is EmailFlowState.Done) {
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
