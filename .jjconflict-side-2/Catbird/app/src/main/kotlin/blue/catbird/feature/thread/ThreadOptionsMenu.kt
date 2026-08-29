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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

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
                tint = MaterialTheme.colorScheme.onSurface
            )
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            // View Mode Section
            Text(
                text = "Show replies as",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
            )

            DropdownMenuItem(
                text = { Text("Linear") },
                leadingIcon = {
                    RadioButton(
                        selected = currentView == ThreadViewOption.LINEAR,
                        onClick = null
                    )
                },
                onClick = {
                    expanded = false
                    onViewChange(ThreadViewOption.LINEAR)
                }
            )

            DropdownMenuItem(
                text = { Text("Threaded") },
                leadingIcon = {
                    RadioButton(
                        selected = currentView == ThreadViewOption.TREE,
                        onClick = null
                    )
                },
                onClick = {
                    expanded = false
                    onViewChange(ThreadViewOption.TREE)
                }
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            // Sorting Section
            Text(
                text = "Reply sorting",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
            )

            val isTopSelected = currentSort == ThreadSortOption.HOTNESS ||
                currentSort == ThreadSortOption.MOST_LIKES ||
                currentSort == ThreadSortOption.RANDOM

            DropdownMenuItem(
                text = { Text("Top") },
                leadingIcon = {
                    RadioButton(
                        selected = isTopSelected,
                        onClick = null
                    )
                },
                onClick = {
                    expanded = false
                    onSortChange(ThreadSortOption.HOTNESS)
                }
            )

            DropdownMenuItem(
                text = { Text("Oldest") },
                leadingIcon = {
                    RadioButton(
                        selected = currentSort == ThreadSortOption.OLDEST,
                        onClick = null
                    )
                },
                onClick = {
                    expanded = false
                    onSortChange(ThreadSortOption.OLDEST)
                }
            )

            DropdownMenuItem(
                text = { Text("Newest") },
                leadingIcon = {
                    RadioButton(
                        selected = currentSort == ThreadSortOption.NEWEST,
                        onClick = null
                    )
                },
                onClick = {
                    expanded = false
                    onSortChange(ThreadSortOption.NEWEST)
                }
            )
        }
    }
}
