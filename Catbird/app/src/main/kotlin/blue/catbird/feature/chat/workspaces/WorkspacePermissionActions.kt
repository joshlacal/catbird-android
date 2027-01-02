package blue.catbird.feature.chat.workspaces

import blue.catbird.data.auth.AuthRepository
import blue.catbird.mls.MlsSdkManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import timber.log.Timber

/**
 * Checks for and asks for workspace permissions, delegated from [WorkspaceViewModel].
 *
 * Loading workspaces only ever checks. The server's permission page opens from a tap on
 * "Allow access" in the Workspaces sheet.
 */
internal class WorkspacePermissionActions(
    private val authRepository: AuthRepository?,
    private val uiState: MutableStateFlow<WorkspaceUiState>,
    private val launchIo: (
        onStart: ((WorkspaceUiState) -> WorkspaceUiState)?,
        onError: (Exception) -> Unit,
        block: suspend () -> Unit,
    ) -> Unit,
) {
    /**
     * Whether workspace requests can go ahead, updating [WorkspaceUiState.needsPermissions].
     *
     * An unreadable answer is not a refusal, so a network failure leaves the request to report its
     * own error. A group session is skipped: its workspaces open with the member's own account.
     */
    suspend fun hasPermissions(): Boolean {
        val personal = uiState.value.sessionState as? WorkspaceSessionState.Personal
        val granted = if (personal != null) authRepository?.fetchGrantedGatewayScopes() else null
        if (personal == null || granted == null) return true
        val missing = WorkspacePermissions.missing(granted, MlsSdkManager.stripDidFragment(personal.actorDid))
        uiState.update { it.copy(needsPermissions = missing.isNotEmpty()) }
        return missing.isEmpty()
    }

    fun check() {
        launchIo(null, { e -> Timber.w(e, "Failed to check workspace permissions") }) { hasPermissions() }
    }

    /** Call from a tap. Publishes the server's permission page as [WorkspaceUiState.permissionPageUrl]. */
    fun request() {
        val auth = authRepository ?: return
        if (uiState.value.isRequestingPermissions) return
        launchIo(
            { it.copy(isRequestingPermissions = true, errorMessage = null) },
            { e ->
                Timber.e(e, "Failed to start workspace permission request")
                uiState.update { it.copy(isRequestingPermissions = false, errorMessage = REQUEST_FAILED_MESSAGE) }
            },
        ) {
            val url = auth.beginGatewayScopeUpgrade(WorkspacePermissions.required.toList()).getOrThrow()
            uiState.update { it.copy(isRequestingPermissions = false, permissionPageUrl = url) }
        }
    }

    fun onPermissionPageOpened() {
        uiState.update { it.copy(permissionPageUrl = null) }
    }

    /** Runs [onGranted] each time the permission page finishes with everything a workspace needs. */
    suspend fun observeUpgrades(onGranted: () -> Unit) {
        val auth = authRepository ?: return
        auth.scopeUpgradeVersion.drop(1).collect {
            val wasWaiting = uiState.value.needsPermissions
            val allowed = hasPermissions()
            when {
                wasWaiting && allowed -> {
                    uiState.update { it.copy(errorMessage = null) }
                    onGranted()
                }
                wasWaiting && auth.lastScopeUpgradeError.value != null ->
                    uiState.update { it.copy(errorMessage = REQUEST_FAILED_MESSAGE) }
            }
        }
    }

    private companion object {
        const val REQUEST_FAILED_MESSAGE = "Couldn't get permission from your server. Please try again."
    }
}
