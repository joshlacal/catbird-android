package blue.catbird.feature.settings.account

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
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
import blue.catbird.feature.settings.EmailFlowState

@Composable
fun VerifyEmailDialog(
    currentEmail: String?,
    flowState: EmailFlowState,
    onDismiss: () -> Unit,
    onSendCode: () -> Unit,
    onSubmitCode: (token: String) -> Unit,
) {
    var codeInput by rememberSaveable { mutableStateOf("") }

    AccountSettingsAlertDialog(
        title = stringResource(R.string.settings_detail_verify_email),
        onDismissRequest = onDismiss,
        confirmButton = {
            when (flowState) {
                is EmailFlowState.Idle -> {
                    Button(
                        onClick = onSendCode,
                        shape = CircleShape,
                    ) {
                        Text(stringResource(R.string.settings_detail_send_code))
                    }
                }
                is EmailFlowState.AwaitingVerifyCode, is EmailFlowState.Error -> {
                    Button(
                        onClick = { onSubmitCode(codeInput) },
                        enabled = codeInput.isNotBlank(),
                        shape = CircleShape,
                    ) {
                        Text(stringResource(R.string.settings_detail_verify))
                    }
                }
                is EmailFlowState.Done -> {
                    Button(
                        onClick = onDismiss,
                        shape = CircleShape,
                    ) {
                        Text(stringResource(R.string.common_done))
                    }
                }
                else -> Unit
            }
        },
        dismissButton = {
            if (flowState !is EmailFlowState.Done) {
                TextButton(
                    onClick = onDismiss,
                    shape = CircleShape,
                ) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        },
    ) {
        when (flowState) {
            is EmailFlowState.Idle -> {
                Text(
                    stringResource(
                        R.string.settings_detail_verify_email_send_info,
                        currentEmail ?: stringResource(R.string.settings_detail_your_email_address),
                    ),
                )
            }
            is EmailFlowState.Sending -> {
                AccountDialogProgressRow(stringResource(R.string.settings_detail_sending_verification_code))
            }
            is EmailFlowState.AwaitingVerifyCode -> {
                Text(
                    stringResource(
                        R.string.settings_detail_verify_email_enter_code,
                        currentEmail ?: stringResource(R.string.settings_detail_your_email),
                    ),
                )
                AccountDialogTextField(
                    value = codeInput,
                    onValueChange = { codeInput = it },
                    label = stringResource(R.string.settings_detail_verification_code),
                )
            }
            is EmailFlowState.Error -> {
                Text(
                    text = flowState.message,
                    color = MaterialTheme.colorScheme.error,
                )
                AccountDialogTextField(
                    value = codeInput,
                    onValueChange = { codeInput = it },
                    label = stringResource(R.string.settings_detail_verification_code),
                )
            }
            is EmailFlowState.Done -> {
                Text(stringResource(R.string.settings_detail_your_email_has_been_verified_successfully))
            }
            else -> Unit
        }
    }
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

    AccountSettingsAlertDialog(
        title = stringResource(R.string.settings_detail_update_email),
        onDismissRequest = onDismiss,
        confirmButton = {
            when (flowState) {
                is EmailFlowState.Idle -> {
                    Button(
                        onClick = onStartUpdate,
                        enabled = newEmail.isNotBlank(),
                        shape = CircleShape,
                    ) {
                        Text(stringResource(R.string.onboarding_continue))
                    }
                }
                is EmailFlowState.AwaitingUpdate, is EmailFlowState.Error -> {
                    Button(
                        onClick = { onSubmitUpdate(newEmail, token.takeIf { it.isNotBlank() }) },
                        enabled = newEmail.isNotBlank(),
                        shape = CircleShape,
                    ) {
                        Text(stringResource(R.string.settings_detail_update_email))
                    }
                }
                is EmailFlowState.Done -> {
                    Button(
                        onClick = onDismiss,
                        shape = CircleShape,
                    ) {
                        Text(stringResource(R.string.common_done))
                    }
                }
                else -> Unit
            }
        },
        dismissButton = {
            if (flowState !is EmailFlowState.Done) {
                TextButton(
                    onClick = onDismiss,
                    shape = CircleShape,
                ) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        },
    ) {
        when (flowState) {
            is EmailFlowState.Idle -> {
                Text(stringResource(R.string.settings_detail_enter_your_new_email_address_if))
                AccountDialogTextField(
                    value = newEmail,
                    onValueChange = { newEmail = it },
                    label = stringResource(R.string.settings_detail_new_email_address),
                )
            }
            is EmailFlowState.Sending -> {
                AccountDialogProgressRow(stringResource(R.string.settings_detail_requesting_email_update))
            }
            is EmailFlowState.AwaitingUpdate -> {
                AccountDialogTextField(
                    value = newEmail,
                    onValueChange = { newEmail = it },
                    label = stringResource(R.string.settings_detail_new_email_address),
                )
                if (flowState.tokenRequired) {
                    Text(
                        stringResource(R.string.settings_detail_a_confirmation_code_was_sent_to),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    AccountDialogTextField(
                        value = token,
                        onValueChange = { token = it },
                        label = stringResource(R.string.settings_detail_security_code_from_current_email),
                    )
                }
            }
            is EmailFlowState.Error -> {
                Text(
                    text = flowState.message,
                    color = MaterialTheme.colorScheme.error,
                )
                AccountDialogTextField(
                    value = newEmail,
                    onValueChange = { newEmail = it },
                    label = stringResource(R.string.settings_detail_new_email_address),
                )
                AccountDialogTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = stringResource(R.string.settings_detail_security_code_if_required),
                )
            }
            is EmailFlowState.Done -> {
                Text(stringResource(R.string.settings_detail_your_email_has_been_updated_successfully))
            }
            else -> Unit
        }
    }
}
