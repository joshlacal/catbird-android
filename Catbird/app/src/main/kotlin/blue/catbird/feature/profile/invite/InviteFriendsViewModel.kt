package blue.catbird.feature.profile.invite

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.data.auth.SessionManager
import blue.catbird.data.repository.ProfileRepository
import blue.catbird.util.ShareUtils
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@Immutable
internal data class InviteIdentity(
    val did: String,
    val handle: String = "",
    val name: String? = null,
    val avatarUrl: String? = null,
) {
    val url: String get() = ShareUtils.profileShareUrl(handle.trim().trimStart('@'), did)
}

@Immutable
internal data class InviteState(
    val identity: InviteIdentity,
    val theme: InviteTheme,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class InviteFriendsViewModel
    @Inject
    constructor(
        private val auth: AuthRepository,
        private val sessions: SessionManager,
        private val profiles: ProfileRepository,
        @ApplicationContext context: Context,
    ) : ViewModel() {
        private val preferences by lazy { context.getSharedPreferences("profile_invites", Context.MODE_PRIVATE) }

        internal val state =
            auth.authState
                .flatMapLatest { authState ->
                    val did = (authState as? AuthState.Authenticated)?.did
                    if (did == null) {
                        flowOf(null)
                    } else {
                        flow<InviteState?> {
                            emit(null)
                            combine(identity(did), theme(did), ::InviteState).collect { emit(it) }
                        }
                    }
                }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

        private fun identity(did: String) =
            flow {
                val cached = sessions.getAccountsMetadata()[did]
                val handle = cached?.first ?: sessions.getGatewaySession()?.takeIf { it.did == did }?.handle
                val identity = InviteIdentity(did, handle.orEmpty(), avatarUrl = cached?.second)
                emit(identity)
                profiles.getProfile(did).getOrNull()?.takeIf { it.did == did }?.let { profile ->
                    emit(InviteIdentity(did, profile.handle, profile.displayName, profile.avatarUrl))
                }
            }.flowOn(Dispatchers.IO)

        private fun theme(did: String) =
            callbackFlow {
                fun publish() {
                    val stored = preferences.getString(did, null)
                    trySend(InviteTheme.entries.find { it.name == stored } ?: InviteTheme.Day)
                }
                val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == did) publish() }
                preferences.registerOnSharedPreferenceChangeListener(listener)
                publish()
                awaitClose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
            }.flowOn(Dispatchers.IO)

        internal fun chooseTheme(
            did: String,
            theme: InviteTheme,
        ) {
            if (auth.authState.value != AuthState.Authenticated(did)) return
            // The preference is loaded on IO before this account’s controls appear.
            // apply updates the in-memory choice in tap order and writes to disk asynchronously.
            preferences.edit { putString(did, theme.name) }
        }
    }
