package blue.catbird.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Runtime proof for the [AccountScopedShell] owner wiring: ViewModels created inside the
 * shell get a SavedStateHandle, live in the shell's store (not the activity's), are cleared
 * on an account switch, survive sign-out/in of the same account and configuration changes,
 * and are cleared when the shell leaves composition.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class AccountScopedShellTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    class ProbeVm(
        val handle: SavedStateHandle,
    ) : ViewModel() {
        var cleared = false
            private set

        override fun onCleared() {
            cleared = true
        }
    }

    private var did by mutableStateOf<String?>("did:plc:alice")
    private var showShell by mutableStateOf(true)
    private var vm: ProbeVm? = null
    private var owner: ViewModelStoreOwner? = null
    private var token: Any? = null
    private var savedToken: String? = null

    @Before
    fun reset() {
        did = "did:plc:alice"
        showShell = true
        vm = null
        owner = null
        token = null
        savedToken = null
    }

    @Composable
    private fun Host() {
        if (showShell) {
            AccountScopedShell(activeDid = did) {
                val probe: ProbeVm = viewModel { ProbeVm(createSavedStateHandle()) }
                val currentOwner = LocalViewModelStoreOwner.current
                // Stand-ins for rememberNavController (remember) and saved tab state (rememberSaveable).
                val rememberToken = remember { Any() }
                val saveableToken =
                    rememberSaveable {
                        java.util.UUID
                            .randomUUID()
                            .toString()
                    }
                SideEffect {
                    vm = probe
                    owner = currentOwner
                    token = rememberToken
                    savedToken = saveableToken
                }
            }
        }
    }

    private fun activityOwner(): ViewModelStoreOwner {
        var activity: ComponentActivity? = null
        composeRule.activityRule.scenario.onActivity { activity = it }
        return activity!!
    }

    @Test
    fun `ViewModel with SavedStateHandle is created in the shell store, not the activity store`() {
        composeRule.setContent { Host() }
        composeRule.waitForIdle()

        val probe = vm!!
        probe.handle["k"] = "v"
        assertEquals("v", probe.handle.get<String>("k"))
        val shellOwner = owner!!
        val activity = activityOwner()
        assertNotSame(activity, shellOwner)
        assertNotSame(activity.viewModelStore, shellOwner.viewModelStore)
        // Looking up the default key with a factory that would build a fresh instance proves
        // which store already holds the composable's ViewModel.
        val freshFactory = viewModelFactory { initializer { ProbeVm(SavedStateHandle()) } }
        assertSame(
            "ProbeVm lives in the shell store",
            probe,
            ViewModelProvider(shellOwner.viewModelStore, freshFactory).get(ProbeVm::class.java),
        )
        assertNotSame(
            "ProbeVm must not be stored in the activity store",
            probe,
            ViewModelProvider(activity.viewModelStore, freshFactory).get(ProbeVm::class.java),
        )
    }

    @Test
    fun `switching accounts clears the old ViewModel and resets remembered state`() {
        composeRule.setContent { Host() }
        composeRule.waitForIdle()
        val aliceVm = vm!!
        val aliceToken = token
        val aliceSaved = savedToken
        val aliceOwner = owner

        did = "did:plc:bob"
        composeRule.waitForIdle()

        assertTrue("Previous account's ViewModel must be cleared", aliceVm.cleared)
        assertNotSame(aliceVm, vm)
        assertFalse(vm!!.cleared)
        assertNotSame(aliceOwner, owner)
        assertNotSame("remember state is rebuilt", aliceToken, token)
        assertTrue("rememberSaveable state is rebuilt", aliceSaved != savedToken)
    }

    @Test
    fun `signing out and back into the same account keeps the shell`() {
        composeRule.setContent { Host() }
        composeRule.waitForIdle()
        val aliceVm = vm!!
        val aliceToken = token

        did = null
        composeRule.waitForIdle()
        assertFalse("Sign-out alone keeps the shell (logout navigation runs inside it)", aliceVm.cleared)
        assertSame(aliceVm, vm)

        did = "did:plc:alice"
        composeRule.waitForIdle()
        assertSame(aliceVm, vm)
        assertSame(aliceToken, token)
        assertFalse(aliceVm.cleared)

        // Signing out and in as someone else does rebuild.
        did = null
        composeRule.waitForIdle()
        did = "did:plc:bob"
        composeRule.waitForIdle()
        assertTrue(aliceVm.cleared)
        assertNotSame(aliceVm, vm)
    }

    @Test
    fun `shell leaving composition releases its store`() {
        composeRule.setContent { Host() }
        composeRule.waitForIdle()
        val aliceVm = vm!!

        showShell = false
        composeRule.waitForIdle()
        assertTrue("Store must be released when the shell leaves composition", aliceVm.cleared)

        vm = null
        showShell = true
        composeRule.waitForIdle()
        assertNotSame(aliceVm, vm)
        assertFalse(vm!!.cleared)
    }

    @Test
    fun `configuration change keeps the same ViewModel instance`() {
        composeRule.setContent { Host() }
        composeRule.waitForIdle()
        val aliceVm = vm!!
        aliceVm.handle["k"] = "v"
        val aliceOwner = owner

        vm = null
        composeRule.activityRule.scenario.recreate()
        composeRule.activityRule.scenario.onActivity { it.setContent { Host() } }
        composeRule.waitForIdle()

        assertSame("Rotation must not rebuild the account shell", aliceVm, vm)
        assertFalse(aliceVm.cleared)
        assertEquals("v", vm!!.handle.get<String>("k"))
        assertSame("Same per-account store after recreate", aliceOwner!!.viewModelStore, owner!!.viewModelStore)
    }
}
