package blue.catbird.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.VIEW_MODEL_STORE_OWNER_KEY
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory

/**
 * Decides when the authenticated shell must be rebuilt. The epoch advances only when the
 * signed-in DID changes from one account to a different one (a switch, or signing out of
 * one account and into another). Signing out (null) keeps the epoch, so the existing
 * logout navigation still runs; first sign-in adopts the DID without a rebuild.
 */
internal class AccountShellEpochTracker {
    var epoch: Int = 0
        private set
    private var lastDid: String? = null

    fun epochFor(activeDid: String?): Int {
        if (activeDid != null) {
            if (lastDid != null && activeDid != lastDid) epoch++
            lastDid = activeDid
        }
        return epoch
    }
}

/**
 * Activity-retained holder of one [ViewModelStore] per shell epoch. Surviving configuration
 * changes keeps rotation from resetting screens; releasing an epoch's store clears every
 * ViewModel created under it (navigation back-stack entries included).
 */
internal class AccountShellStores : ViewModel() {
    val tracker = AccountShellEpochTracker()
    private val stores = HashMap<Int, ViewModelStore>()

    fun storeFor(epoch: Int): ViewModelStore = stores.getOrPut(epoch) { ViewModelStore() }

    fun release(epoch: Int) {
        stores.remove(epoch)?.clear()
    }

    override fun onCleared() {
        stores.values.forEach { it.clear() }
        stores.clear()
    }
}

/**
 * ViewModel owner for one account's shell. Factories and extras come from the activity
 * (Hilt), but the owner key points here so SavedStateHandles live and die with this shell.
 */
private class AccountShellOwner(
    override val viewModelStore: ViewModelStore,
    private val parent: HasDefaultViewModelProviderFactory,
) : ViewModelStoreOwner,
    HasDefaultViewModelProviderFactory {
    override val defaultViewModelProviderFactory: ViewModelProvider.Factory
        get() = parent.defaultViewModelProviderFactory

    override val defaultViewModelCreationExtras: CreationExtras
        get() =
            MutableCreationExtras(parent.defaultViewModelCreationExtras).apply {
                set(VIEW_MODEL_STORE_OWNER_KEY, this@AccountShellOwner)
            }
}

/**
 * Hosts the authenticated UI so that switching accounts discards everything the previous
 * account's shell built: the NavHostController (every tab back stack and saved tab state),
 * every screen ViewModel, and shell ViewModels such as HomeViewModel. [content] must create
 * its NavHostController inside this scope.
 */
@Composable
fun AccountScopedShell(
    activeDid: String?,
    content: @Composable () -> Unit,
) {
    val parentOwner =
        checkNotNull(LocalViewModelStoreOwner.current) {
            "AccountScopedShell needs a ViewModelStoreOwner"
        }
    val stores: AccountShellStores =
        viewModel(
            viewModelStoreOwner = parentOwner,
            factory = viewModelFactory { initializer { AccountShellStores() } },
        )
    val epoch = stores.tracker.epochFor(activeDid)
    val activity = LocalActivity.current
    val parentFactory = parentOwner as? HasDefaultViewModelProviderFactory

    key(epoch) {
        val owner =
            remember(stores, epoch) {
                val store = stores.storeFor(epoch)
                if (parentFactory != null) {
                    AccountShellOwner(store, parentFactory)
                } else {
                    object : ViewModelStoreOwner {
                        override val viewModelStore: ViewModelStore = store
                    }
                }
            }
        DisposableEffect(stores, epoch) {
            onDispose {
                // Rotation recreates the composition; keep the store so screens survive it.
                if (activity?.isChangingConfigurations != true) stores.release(epoch)
            }
        }
        CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
            content()
        }
    }
}
