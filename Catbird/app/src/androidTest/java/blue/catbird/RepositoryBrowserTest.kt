package blue.catbird

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.feature.settings.repobrowser.RepositoryBrowserScreen
import blue.catbird.feature.settings.repobrowser.RepositoryBrowserViewModel
import blue.catbird.feature.settings.repobrowser.testArchiveBytes
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class RepositoryBrowserTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun opensAndSearchesAnArchiveReturnedByTheDocumentPicker() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "repository-browser-fixture.car").apply { writeBytes(testArchiveBytes()) }
        val picker =
            object : ActivityResultRegistryOwner {
                override val activityResultRegistry =
                    object : ActivityResultRegistry() {
                        override fun <I, O> onLaunch(
                            requestCode: Int,
                            contract: ActivityResultContract<I, O>,
                            input: I,
                            options: ActivityOptionsCompat?,
                        ) {
                            assertTrue(contract is ActivityResultContracts.OpenDocument)
                            dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(Uri.fromFile(file)))
                        }
                    }
            }
        ui.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                CatbirdTheme(dynamicColor = false) {
                    val model =
                        androidx.lifecycle.viewmodel.compose.viewModel<RepositoryBrowserViewModel> {
                            RepositoryBrowserViewModel(context, SavedStateHandle())
                        }
                    RepositoryBrowserScreen(onBack = {}, viewModel = model)
                }
            }
        }
        ui.onNodeWithText(context.getString(R.string.archive_browser_help)).assertIsDisplayed()
        ui.onNodeWithText(context.getString(R.string.archive_browser_open)).performClick()
        ui.waitUntil(15_000) { ui.onAllNodes(hasText("2 records in 2 collections")).fetchSemanticsNodes().isNotEmpty() }
        captureExpressiveScreen("repository-browser", ui.onRoot())
        ui.onNode(hasSetTextAction()).performTextInput("winter")
        ui.onNode(hasScrollToIndexAction()).performScrollToKey("app.bsky.feed.post/first")
        ui.onNodeWithText("A river in winter").performClick()
        ui.onNodeWithText("Close").performClick()
    }
}
