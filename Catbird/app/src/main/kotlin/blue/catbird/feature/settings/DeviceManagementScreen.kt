package blue.catbird.feature.settings

import androidx.compose.runtime.Composable
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import blue.catbird.mls.LabyrinthViewModel

/**
 * Entry point for Settings -> Devices. Opens the unified Encrypted Devices & Backup hub
 * directly on the Devices tab.
 */
@Composable
fun DeviceManagementScreen(
    onBack: () -> Unit,
    showBackButton: Boolean = true,
    viewModel: DeviceManagementViewModel = hiltViewModel(),
    labyrinthViewModel: LabyrinthViewModel = hiltViewModel(),
) {
    EncryptedDevicesAndBackupHub(
        initialTab = EncryptedDevicesHubTab.DEVICES,
        onBack = onBack,
        deviceViewModel = viewModel,
        labyrinthViewModel = labyrinthViewModel,
        showBackButton = showBackButton,
    )
}
