package blue.catbird.feature.settings.account

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BirthDateDialog(
    currentBirthDate: LocalDate?,
    onDismiss: () -> Unit,
    onSave: (LocalDate) -> Unit,
) {
    val initialDate = currentBirthDate ?: LocalDate.now().minusYears(18)
    val initialMillis = initialDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    val datePickerState = rememberDatePickerState(
        initialSelectedDateMillis = initialMillis,
    )

    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            val selectedMillis = datePickerState.selectedDateMillis
            val selectedDate = selectedMillis?.let {
                Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
            }
            val hasChanged = selectedDate != null && selectedDate != currentBirthDate

            TextButton(
                onClick = {
                    if (selectedDate != null) {
                        onSave(selectedDate)
                    }
                },
                enabled = hasChanged,
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    ) {
        DatePicker(
            state = datePickerState,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
