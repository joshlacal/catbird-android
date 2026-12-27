package blue.catbird.feature.thread

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import blue.catbird.R

@Composable
fun ThreadOptionsMenu(
    currentSort: ThreadSortOption,
    currentView: ThreadViewOption,
    onSortChange: (ThreadSortOption) -> Unit,
    onViewChange: (ThreadViewOption) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }

    Box(modifier = modifier) {
        IconButton(onClick = { expanded = true }) {
            Icon(
                imageVector = Icons.Outlined.Tune,
                contentDescription = "Thread options",
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            // View Mode Section
            Text(
                text = stringResource(R.string.thread_mod_show_replies_as),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )

            val isLinear = currentView == ThreadViewOption.LINEAR
            DropdownMenuItem(
                text = { Text(stringResource(R.string.thread_mod_linear)) },
                leadingIcon = {
                    RadioButton(
                        selected = isLinear,
                        onClick = null,
                    )
                },
                modifier =
                    Modifier.semantics {
                        role = Role.RadioButton
                        selected = isLinear
                    },
                onClick = {
                    expanded = false
                    onViewChange(ThreadViewOption.LINEAR)
                },
            )

            val isThreaded = currentView == ThreadViewOption.TREE
            DropdownMenuItem(
                text = { Text(stringResource(R.string.thread_mod_threaded)) },
                leadingIcon = {
                    RadioButton(
                        selected = isThreaded,
                        onClick = null,
                    )
                },
                modifier =
                    Modifier.semantics {
                        role = Role.RadioButton
                        selected = isThreaded
                    },
                onClick = {
                    expanded = false
                    onViewChange(ThreadViewOption.TREE)
                },
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            // Sorting Section
            Text(
                text = stringResource(R.string.thread_mod_reply_sorting),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )

            val isTopSelected =
                currentSort == ThreadSortOption.HOTNESS ||
                    currentSort == ThreadSortOption.MOST_LIKES ||
                    currentSort == ThreadSortOption.RANDOM

            DropdownMenuItem(
                text = { Text(stringResource(R.string.thread_mod_top)) },
                leadingIcon = {
                    RadioButton(
                        selected = isTopSelected,
                        onClick = null,
                    )
                },
                modifier =
                    Modifier.semantics {
                        role = Role.RadioButton
                        selected = isTopSelected
                    },
                onClick = {
                    expanded = false
                    onSortChange(ThreadSortOption.HOTNESS)
                },
            )

            val isOldest = currentSort == ThreadSortOption.OLDEST
            DropdownMenuItem(
                text = { Text(stringResource(R.string.thread_mod_oldest)) },
                leadingIcon = {
                    RadioButton(
                        selected = isOldest,
                        onClick = null,
                    )
                },
                modifier =
                    Modifier.semantics {
                        role = Role.RadioButton
                        selected = isOldest
                    },
                onClick = {
                    expanded = false
                    onSortChange(ThreadSortOption.OLDEST)
                },
            )

            val isNewest = currentSort == ThreadSortOption.NEWEST
            DropdownMenuItem(
                text = { Text(stringResource(R.string.thread_mod_newest)) },
                leadingIcon = {
                    RadioButton(
                        selected = isNewest,
                        onClick = null,
                    )
                },
                modifier =
                    Modifier.semantics {
                        role = Role.RadioButton
                        selected = isNewest
                    },
                onClick = {
                    expanded = false
                    onSortChange(ThreadSortOption.NEWEST)
                },
            )
        }
    }
}
