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
import androidx.compose.ui.unit.dp
import blue.catbird.R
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
        shape =
            androidx.compose.foundation.shape
                .RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                stringResource(R.string.settings_detail_verify_email),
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp))
                            Text(stringResource(R.string.settings_detail_sending_verification_code))
                        }
                    }
                    is EmailFlowState.AwaitingVerifyCode -> {
                        Text(
                            stringResource(
                                R.string.settings_detail_verify_email_enter_code,
                                currentEmail ?: stringResource(R.string.settings_detail_your_email),
                            ),
                        )
                        OutlinedTextField(
                            value = codeInput,
                            onValueChange = { codeInput = it },
                            label = { Text(stringResource(R.string.settings_detail_verification_code)) },
                            singleLine = true,
                            shape =
                                androidx.compose.foundation.shape
                                    .RoundedCornerShape(16.dp),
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
                            label = { Text(stringResource(R.string.settings_detail_verification_code)) },
                            singleLine = true,
                            shape =
                                androidx.compose.foundation.shape
                                    .RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    is EmailFlowState.Done -> {
                        Text(stringResource(R.string.settings_detail_your_email_has_been_verified_successfully))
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
                        Text(stringResource(R.string.settings_detail_send_code))
                    }
                }
                is EmailFlowState.AwaitingVerifyCode, is EmailFlowState.Error -> {
                    Button(
                        onClick = { onSubmitCode(codeInput) },
                        enabled = codeInput.isNotBlank(),
                        shape = androidx.compose.foundation.shape.CircleShape,
                    ) {
                        Text(stringResource(R.string.settings_detail_verify))
                    }
                }
                is EmailFlowState.Done -> {
                    Button(
                        onClick = onDismiss,
                        shape = androidx.compose.foundation.shape.CircleShape,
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
                    shape = androidx.compose.foundation.shape.CircleShape,
                ) {
                    Text(stringResource(R.string.common_cancel))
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
        shape =
            androidx.compose.foundation.shape
                .RoundedCornerShape(28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                stringResource(R.string.settings_detail_update_email),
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
                when (flowState) {
                    is EmailFlowState.Idle -> {
                        Text(stringResource(R.string.settings_detail_enter_your_new_email_address_if))
                        OutlinedTextField(
                            value = newEmail,
                            onValueChange = { newEmail = it },
                            label = { Text(stringResource(R.string.settings_detail_new_email_address)) },
                            singleLine = true,
                            shape =
                                androidx.compose.foundation.shape
                                    .RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    is EmailFlowState.Sending -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp))
                            Text(stringResource(R.string.settings_detail_requesting_email_update))
                        }
                    }
                    is EmailFlowState.AwaitingUpdate -> {
                        OutlinedTextField(
                            value = newEmail,
                            onValueChange = { newEmail = it },
                            label = { Text(stringResource(R.string.settings_detail_new_email_address)) },
                            singleLine = true,
                            shape =
                                androidx.compose.foundation.shape
                                    .RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (flowState.tokenRequired) {
                            Text(
                                stringResource(R.string.settings_detail_a_confirmation_code_was_sent_to),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            OutlinedTextField(
                                value = token,
                                onValueChange = { token = it },
                                label = { Text(stringResource(R.string.settings_detail_security_code_from_current_email)) },
                                singleLine = true,
                                shape =
                                    androidx.compose.foundation.shape
                                        .RoundedCornerShape(16.dp),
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
                            label = { Text(stringResource(R.string.settings_detail_new_email_address)) },
                            singleLine = true,
                            shape =
                                androidx.compose.foundation.shape
                                    .RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = token,
                            onValueChange = { token = it },
                            label = { Text(stringResource(R.string.settings_detail_security_code_if_required)) },
                            singleLine = true,
                            shape =
                                androidx.compose.foundation.shape
                                    .RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    is EmailFlowState.Done -> {
                        Text(stringResource(R.string.settings_detail_your_email_has_been_updated_successfully))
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
                        Text(stringResource(R.string.onboarding_continue))
                    }
                }
                is EmailFlowState.AwaitingUpdate, is EmailFlowState.Error -> {
                    Button(
                        onClick = { onSubmitUpdate(newEmail, token.takeIf { it.isNotBlank() }) },
                        enabled = newEmail.isNotBlank(),
                        shape = androidx.compose.foundation.shape.CircleShape,
                    ) {
                        Text(stringResource(R.string.settings_detail_update_email))
                    }
                }
                is EmailFlowState.Done -> {
                    Button(
                        onClick = onDismiss,
                        shape = androidx.compose.foundation.shape.CircleShape,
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
                    shape = androidx.compose.foundation.shape.CircleShape,
                ) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        },
    )
}
