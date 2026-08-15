package blue.catbird.ui.lists

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.domain.model.ListPurpose
import blue.catbird.ui.components.CatbirdButton
import blue.catbird.ui.components.CatbirdScreenScaffold
import blue.catbird.ui.components.CatbirdTextField
import blue.catbird.ui.theme.CatbirdTheme

@Composable
fun CreateListScreen(
  onNavigateBack: () -> Unit,
  viewModel: CreateListViewModel = hiltViewModel(),
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val spacing = CatbirdTheme.spacing

  CatbirdScreenScaffold(
    title = if (uiState.isEditing) "Edit List" else "New List",
    onNavigateBack = onNavigateBack,
    contentMaxWidth = 960.dp,
  ) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
      val wideLayout = maxWidth >= 760.dp && !uiState.isEditing

      Column(
        modifier = Modifier
          .fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = spacing.large, vertical = spacing.medium),
        verticalArrangement = Arrangement.spacedBy(spacing.large),
      ) {
        ListEditorIntroCard(isEditing = uiState.isEditing)

        if (wideLayout) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.large),
            verticalAlignment = Alignment.Top,
          ) {
            ListDetailsFields(
              name = uiState.name,
              description = uiState.description,
              nameError = uiState.error != null && uiState.name.isBlank(),
              onNameChanged = viewModel::updateName,
              onDescriptionChanged = viewModel::updateDescription,
              modifier = Modifier.weight(1f),
            )
            PurposeSelectorSection(
              selectedPurpose = uiState.purpose,
              onPurposeSelected = viewModel::updatePurpose,
              modifier = Modifier.weight(1f),
            )
          }
        } else {
          ListDetailsFields(
            name = uiState.name,
            description = uiState.description,
            nameError = uiState.error != null && uiState.name.isBlank(),
            onNameChanged = viewModel::updateName,
            onDescriptionChanged = viewModel::updateDescription,
          )
          if (!uiState.isEditing) {
            PurposeSelectorSection(
              selectedPurpose = uiState.purpose,
              onPurposeSelected = viewModel::updatePurpose,
            )
          }
        }

        uiState.error?.let { error ->
          Text(
            text = error,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
          )
        }

        if (uiState.isSaving) {
          LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        CatbirdButton(
          text = when {
            uiState.isSaving -> "Saving…"
            uiState.isEditing -> "Save changes"
            else -> "Create list"
          },
          onClick = { viewModel.save(onNavigateBack) },
          enabled = uiState.isValid && !uiState.isSaving,
          modifier = Modifier.fillMaxWidth(),
          leadingIcon = {
            Icon(
              imageVector = Icons.Filled.Check,
              contentDescription = null,
            )
          },
        )
      }
    }
  }
}

@Composable
private fun ListEditorIntroCard(isEditing: Boolean) {
  val spacing = CatbirdTheme.spacing

  Surface(
    shape = MaterialTheme.shapes.extraLarge,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(spacing.large),
      verticalArrangement = Arrangement.spacedBy(spacing.small),
    ) {
      Text(
        text = if (isEditing) "Refine your list" else "Build a reusable discovery list",
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text = if (isEditing) {
          "Update the title and description to make the list easier to scan and revisit later."
        } else {
          "Lists give you a dedicated space for curation, moderation, or reference so the same people are easy to find again."
        },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun ListDetailsFields(
  name: String,
  description: String,
  nameError: Boolean,
  onNameChanged: (String) -> Unit,
  onDescriptionChanged: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing

  Column(
    modifier = modifier,
    verticalArrangement = Arrangement.spacedBy(spacing.large),
  ) {
    CatbirdTextField(
      value = name,
      onValueChange = onNameChanged,
      modifier = Modifier.fillMaxWidth(),
      label = { Text("Name") },
      placeholder = { Text("List name") },
      supportingText = { Text("Required") },
      singleLine = true,
      isError = nameError,
    )

    CatbirdTextField(
      value = description,
      onValueChange = onDescriptionChanged,
      modifier = Modifier.fillMaxWidth(),
      label = { Text("Description") },
      placeholder = { Text("What is this list about?") },
      minLines = 3,
      maxLines = 5,
    )
  }
}

@Composable
private fun PurposeSelectorSection(
  selectedPurpose: ListPurpose,
  onPurposeSelected: (ListPurpose) -> Unit,
  modifier: Modifier = Modifier,
) {
  val spacing = CatbirdTheme.spacing

  Column(
    modifier = modifier,
    verticalArrangement = Arrangement.spacedBy(spacing.medium),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(spacing.xSmall)) {
      Text(
        text = "Purpose",
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
      )
      Text(
        text = "Choose how this list should work across discovery and moderation surfaces.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    ListPurpose.entries.forEach { purpose ->
      PurposeOption(
        purpose = purpose,
        isSelected = selectedPurpose == purpose,
        onSelect = { onPurposeSelected(purpose) },
      )
    }
  }
}

@Composable
private fun PurposeOption(
  purpose: ListPurpose,
  isSelected: Boolean,
  onSelect: () -> Unit,
) {
  val spacing = CatbirdTheme.spacing
  val borderColor = if (isSelected) {
    MaterialTheme.colorScheme.primary
  } else {
    MaterialTheme.colorScheme.outlineVariant
  }
  val containerColor = if (isSelected) {
    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
  } else {
    MaterialTheme.colorScheme.surfaceContainerLow
  }

  Surface(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onSelect),
    shape = MaterialTheme.shapes.large,
    color = containerColor,
    border = BorderStroke(1.dp, borderColor),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(spacing.large),
      verticalAlignment = Alignment.Top,
      horizontalArrangement = Arrangement.spacedBy(spacing.medium),
    ) {
      RadioButton(
        selected = isSelected,
        onClick = onSelect,
      )
      Column(verticalArrangement = Arrangement.spacedBy(spacing.xSmall)) {
        Text(
          text = purpose.displayName,
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = when (purpose) {
            ListPurpose.CURATE_LIST -> "A shareable set of accounts you want to browse together."
            ListPurpose.MOD_LIST -> "A private list for moderation and safety workflows."
            ListPurpose.REFERENCE_LIST -> "A reusable index of accounts for future discovery."
          },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}
