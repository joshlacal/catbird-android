package blue.catbird.feature.settings.account

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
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

    AccountSettingsAlertDialog(
        title =
            when (uiState.stage) {
                ChangePasswordStage.REQUEST_CODE -> stringResource(R.string.settings_detail_change_password)
                ChangePasswordStage.CHANGE_PASSWORD -> stringResource(R.string.settings_detail_enter_reset_code)
                ChangePasswordStage.DONE -> stringResource(R.string.settings_detail_password_changed)
            },
        onDismissRequest = onDismiss,
        errorMessage = uiState.error,
        confirmButton = {
            when (uiState.stage) {
                ChangePasswordStage.REQUEST_CODE -> {
                    Button(
                        onClick = onRequestCode,
                        enabled = !uiState.isProcessing,
                        shape = CircleShape,
                    ) {
                        Text(stringResource(R.string.settings_detail_send_code))
                    }
                }
                ChangePasswordStage.CHANGE_PASSWORD -> {
                    Button(
                        onClick = { onChangePassword(code, password) },
                        enabled = !uiState.isProcessing && code.isNotBlank() && password.length >= 8,
                        shape = CircleShape,
                    ) {
                        Text(stringResource(R.string.settings_detail_save_password))
                    }
                }
                ChangePasswordStage.DONE -> {
                    Button(
                        onClick = onDismiss,
                        shape = CircleShape,
                    ) {
                        Text(stringResource(R.string.common_close))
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
                            shape = CircleShape,
                        ) {
                            Text(stringResource(R.string.settings_detail_already_have_a_code))
                        }
                        TextButton(
                            onClick = onDismiss,
                            shape = CircleShape,
                        ) {
                            Text(stringResource(R.string.common_cancel))
                        }
                    }
                }
                ChangePasswordStage.CHANGE_PASSWORD -> {
                    TextButton(
                        onClick = onBack,
                        enabled = !uiState.isProcessing,
                        shape = CircleShape,
                    ) {
                        Text(stringResource(R.string.common_back))
                    }
                }
                ChangePasswordStage.DONE -> Unit
            }
        },
    ) {
        when (uiState.stage) {
            ChangePasswordStage.REQUEST_CODE -> {
                Text(stringResource(R.string.settings_detail_we_will_email_you_a_confirmation))
                if (uiState.isProcessing) {
                    AccountDialogProgressRow(stringResource(R.string.settings_detail_sending_code))
                }
            }
            ChangePasswordStage.CHANGE_PASSWORD -> {
                Text(stringResource(R.string.settings_detail_enter_the_code_sent_to_your))
                AccountCodeAndPasswordFields(
                    code = code,
                    onCodeChange = { code = it },
                    codeLabel = stringResource(R.string.settings_detail_code_xxxxx_xxxxx),
                    password = password,
                    onPasswordChange = { password = it },
                    passwordLabel = stringResource(R.string.settings_detail_new_password),
                    enabled = !uiState.isProcessing,
                )
                if (uiState.isProcessing) {
                    AccountDialogProgressRow(stringResource(R.string.settings_detail_updating_password))
                }
            }
            ChangePasswordStage.DONE -> {
                Text(stringResource(R.string.settings_detail_your_password_has_been_changed_successfully))
            }
        }
    }
}
