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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import blue.catbird.R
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
        shape =
            androidx.compose.foundation.shape
                .RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text =
                    when (uiState.stage) {
                        ChangePasswordStage.REQUEST_CODE -> stringResource(R.string.settings_detail_change_password)
                        ChangePasswordStage.CHANGE_PASSWORD -> stringResource(R.string.settings_detail_enter_reset_code)
                        ChangePasswordStage.DONE -> stringResource(R.string.settings_detail_password_changed)
                    },
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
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

                when (uiState.stage) {
                    ChangePasswordStage.REQUEST_CODE -> {
                        Text(stringResource(R.string.settings_detail_we_will_email_you_a_confirmation))
                        if (uiState.isProcessing) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp))
                                Text(stringResource(R.string.settings_detail_sending_code))
                            }
                        }
                    }
                    ChangePasswordStage.CHANGE_PASSWORD -> {
                        Text(stringResource(R.string.settings_detail_enter_the_code_sent_to_your))
                        OutlinedTextField(
                            value = code,
                            onValueChange = { code = it },
                            label = { Text(stringResource(R.string.settings_detail_code_xxxxx_xxxxx)) },
                            singleLine = true,
                            enabled = !uiState.isProcessing,
                            shape =
                                androidx.compose.foundation.shape
                                    .RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text(stringResource(R.string.settings_detail_new_password)) },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            enabled = !uiState.isProcessing,
                            shape =
                                androidx.compose.foundation.shape
                                    .RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (uiState.isProcessing) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp))
                                Text(stringResource(R.string.settings_detail_updating_password))
                            }
                        }
                    }
                    ChangePasswordStage.DONE -> {
                        Text(stringResource(R.string.settings_detail_your_password_has_been_changed_successfully))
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
                        Text(stringResource(R.string.settings_detail_send_code))
                    }
                }
                ChangePasswordStage.CHANGE_PASSWORD -> {
                    Button(
                        onClick = { onChangePassword(code, password) },
                        enabled = !uiState.isProcessing && code.isNotBlank() && password.length >= 8,
                        shape = androidx.compose.foundation.shape.CircleShape,
                    ) {
                        Text(stringResource(R.string.settings_detail_save_password))
                    }
                }
                ChangePasswordStage.DONE -> {
                    Button(
                        onClick = onDismiss,
                        shape = androidx.compose.foundation.shape.CircleShape,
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
                            shape = androidx.compose.foundation.shape.CircleShape,
                        ) {
                            Text(stringResource(R.string.settings_detail_already_have_a_code))
                        }
                        TextButton(
                            onClick = onDismiss,
                            shape = androidx.compose.foundation.shape.CircleShape,
                        ) {
                            Text(stringResource(R.string.common_cancel))
                        }
                    }
                }
                ChangePasswordStage.CHANGE_PASSWORD -> {
                    TextButton(
                        onClick = onBack,
                        enabled = !uiState.isProcessing,
                        shape = androidx.compose.foundation.shape.CircleShape,
                    ) {
                        Text(stringResource(R.string.common_back))
                    }
                }
                ChangePasswordStage.DONE -> Unit
            }
        },
    )
}
