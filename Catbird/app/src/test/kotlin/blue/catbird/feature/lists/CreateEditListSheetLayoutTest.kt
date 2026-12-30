package blue.catbird.feature.lists

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import blue.catbird.R
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.ListCreator
import blue.catbird.domain.model.ListPurpose
import blue.catbird.ui.components.AspectCropContract
import blue.catbird.ui.components.AspectCropInput
import blue.catbird.ui.components.AspectCropResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE],
    qualifiers = "w411dp-h914dp-420dpi",
    application = Application::class,
)
class CreateEditListSheetLayoutTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `edit list sheet opens fully expanded and keeps Save Changes unclipped after selecting and removing avatar`() {
        var nextPickUri: Uri? = Uri.parse("file:///picked_avatar.jpg")
        var submitted = false

        val registryOwner = createPickerRegistryOwner { nextPickUri }
        composeTestRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                CreateEditListSheet(
                    initialList = sampleList(),
                    onDismiss = {},
                    onSubmit = { _, _, _, _, _ -> submitted = true },
                    compressAvatar = { Result.success(byteArrayOf(1, 2, 3)) },
                )
            }
        }
        composeTestRule.waitForIdle()

        assertSaveChangesFullyVisibleAndUnclipped()

        // Select an avatar via the chooser + cropper (adds the Remove avatar button, growing sheet height).
        composeTestRule
            .onNodeWithText(context.getString(R.string.lists_add_avatar))
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule
            .onNodeWithText(context.getString(R.string.identity_image_picker_choose_from_library))
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()

        assertSaveChangesFullyVisibleAndUnclipped()

        // Remove the avatar via the chooser and confirm the sheet stays fully expanded and unclipped.
        composeTestRule
            .onNodeWithText(context.getString(R.string.lists_change_avatar))
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule
            .onNodeWithText(context.getString(R.string.identity_image_picker_remove))
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()

        assertSaveChangesFullyVisibleAndUnclipped()

        composeTestRule
            .onNodeWithText(context.getString(R.string.lists_save_changes))
            .performClick()
        composeTestRule.waitForIdle()
        assertTrue("Expected Save Changes click to invoke onSubmit", submitted)
    }

    @Test
    fun `edit list sheet remains vertically scrollable when constrained by keyboard height`() {
        var submitted = false

        composeTestRule.setContent {
            Box(modifier = Modifier.height(220.dp)) {
                CreateEditListSheet(
                    initialList = sampleList(),
                    onDismiss = {},
                    onSubmit = { _, _, _, _, _ -> submitted = true },
                    compressAvatar = { Result.success(byteArrayOf(1, 2, 3)) },
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule
            .onNodeWithText(context.getString(R.string.lists_save_changes))
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        composeTestRule.waitForIdle()
        assertTrue("Expected Save Changes to remain reachable and clickable when scrolled", submitted)
    }

    private fun assertSaveChangesFullyVisibleAndUnclipped() {
        val saveButton =
            composeTestRule
                .onNodeWithText(context.getString(R.string.lists_save_changes))
                .assertIsDisplayed()
                .assertIsEnabled()

        val clippedBounds = saveButton.getBoundsInRoot()
        val unclippedBounds = saveButton.getUnclippedBoundsInRoot()

        assertEquals(
            "Save Changes button bottom should not be clipped by the sheet or gesture area",
            unclippedBounds.bottom,
            clippedBounds.bottom,
        )
        assertTrue(
            "Save Changes button should render with full height, got ${clippedBounds.height}",
            clippedBounds.height >= 36.dp,
        )
        assertTrue(
            "Save Changes button bottom (${clippedBounds.bottom}) should sit above the 914dp display bottom with margin",
            clippedBounds.bottom <= 900.dp,
        )
    }

    private fun createPickerRegistryOwner(nextUriProvider: () -> Uri?): ActivityResultRegistryOwner =
        object : ActivityResultRegistryOwner {
            override val activityResultRegistry =
                object : ActivityResultRegistry() {
                    override fun <I, O> onLaunch(
                        requestCode: Int,
                        contract: ActivityResultContract<I, O>,
                        input: I,
                        options: ActivityOptionsCompat?,
                    ) {
                        @Suppress("UNCHECKED_CAST")
                        when (contract) {
                            is ActivityResultContracts.PickVisualMedia -> {
                                dispatchResult(requestCode, nextUriProvider() as O)
                            }
                            is AspectCropContract -> {
                                val cropInput = input as AspectCropInput
                                dispatchResult(requestCode, AspectCropResult.Success(cropInput.destinationUri) as O)
                            }
                        }
                    }
                }
        }

    private fun sampleList(): AppList =
        AppList(
            uri = "at://did:plc:123/app.bsky.graph.list/abc",
            cid = "cid1",
            name = "Friends",
            purpose = ListPurpose.CURATE_LIST,
            description = "Close friends",
            avatarUrl = null,
            creator =
                ListCreator(
                    did = "did:plc:123",
                    handle = "alice.bsky.social",
                    displayName = "Alice",
                    avatarUrl = null,
                ),
            memberCount = 1,
            indexedAt = "2026-09-21T00:00:00Z",
        )
}
