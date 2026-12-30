package blue.catbird.feature.settings.account

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import blue.catbird.R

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

    AccountSettingsAlertDialog(
        title = stringResource(R.string.settings_detail_delete_account_2),
        onDismissRequest = onDismiss,
        errorMessage = uiState.error,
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
    ) {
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
                AccountCodeAndPasswordFields(
                    code = code,
                    onCodeChange = { code = it },
                    codeLabel = stringResource(R.string.settings_detail_confirmation_code),
                    password = password,
                    onPasswordChange = { password = it },
                    passwordLabel = stringResource(R.string.settings_detail_account_password),
                    enabled = !uiState.deletePending,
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
            AccountDialogProgressRow(stringResource(R.string.settings_detail_processing))
        }
    }
}
