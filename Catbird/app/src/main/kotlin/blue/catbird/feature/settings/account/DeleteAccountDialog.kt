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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import blue.catbird.R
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
                stringResource(R.string.settings_detail_delete_account_2),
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
                            stringResource(R.string.settings_detail_deleting_your_account_will_permanently_erase),
                        )
                        Text(
                            stringResource(
                                R.string.settings_detail_delete_email_code_info,
                                uiState.email ?: stringResource(R.string.settings_detail_your_account_email),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    DeleteStep.VERIFY_CODE -> {
                        Text(stringResource(R.string.settings_detail_enter_the_verification_code_sent_to))
                        OutlinedTextField(
                            value = code,
                            onValueChange = { code = it },
                            label = { Text(stringResource(R.string.settings_detail_confirmation_code)) },
                            singleLine = true,
                            enabled = !uiState.deletePending,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text(stringResource(R.string.settings_detail_account_password)) },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            enabled = !uiState.deletePending,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    DeleteStep.CONFIRM -> {
                        Text(
                            stringResource(
                                R.string.settings_detail_delete_confirm_handle,
                                uiState.handle ?: "…",
                            ),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Text(
                            stringResource(R.string.settings_detail_all_encrypted_mls_chat_data_device),
                        )
                    }
                }

                if (uiState.deletePending) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                        Text(stringResource(R.string.settings_detail_processing))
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
                        Text(stringResource(R.string.settings_detail_send_code))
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
                        Text(stringResource(R.string.onboarding_continue))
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
                        Text(stringResource(R.string.settings_detail_permanently_delete))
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
                            Text(stringResource(R.string.settings_detail_deactivate_instead))
                        }
                        TextButton(
                            onClick = onDismiss,
                            shape = CircleShape,
                        ) {
                            Text(stringResource(R.string.common_cancel))
                        }
                    }
                }
                DeleteStep.VERIFY_CODE, DeleteStep.CONFIRM -> {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !uiState.deletePending,
                        shape = CircleShape,
                    ) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            }
        },
    )
}
