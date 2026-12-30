package blue.catbird.feature.settings.account

import android.content.Context
import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import blue.catbird.R
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class AccountDialogComponentsTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun deactivateAccountDialog_rendersAndInvokesConfirmAndDismiss() {
        var confirmed = false
        var dismissed = false

        composeTestRule.setContent {
            DeactivateAccountDialog(
                isPending = false,
                error = null,
                onDismiss = { dismissed = true },
                onConfirmDeactivate = { confirmed = true },
            )
        }

        composeTestRule
            .onNodeWithText(context.getString(R.string.settings_detail_deactivate_account_2))
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText(context.getString(R.string.settings_detail_deactivate))
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        assertTrue(confirmed)

        composeTestRule
            .onNodeWithText(context.getString(R.string.common_cancel))
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        assertTrue(dismissed)
    }

    @Test
    fun deactivateAccountDialog_pendingAndErrorState_showsBannerAndDisablesActions() {
        val errorMessage = "Unable to deactivate account right now."

        composeTestRule.setContent {
            DeactivateAccountDialog(
                isPending = true,
                error = errorMessage,
                onDismiss = {},
                onConfirmDeactivate = {},
            )
        }

        composeTestRule.onNodeWithText(errorMessage).assertIsDisplayed()
        composeTestRule
            .onNodeWithText(context.getString(R.string.settings_detail_deactivating))
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText(context.getString(R.string.settings_detail_deactivate))
            .assertIsNotEnabled()
        composeTestRule
            .onNodeWithText(context.getString(R.string.common_cancel))
            .assertIsNotEnabled()
    }

    @Test
    fun exportDataDialog_rendersAndInvokesExportAndDismiss() {
        var exported = false
        var dismissed = false

        composeTestRule.setContent {
            ExportDataDialog(
                isExporting = false,
                onDismiss = { dismissed = true },
                onExportRepo = { exported = true },
            )
        }

        composeTestRule
            .onNodeWithText(context.getString(R.string.settings_detail_export_your_data))
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText(context.getString(R.string.settings_detail_download_profile_data))
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        assertTrue(exported)

        composeTestRule
            .onNodeWithText(context.getString(R.string.common_close))
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        assertTrue(dismissed)
    }

    @Test
    fun exportDataDialog_exportingState_showsProgressAndDisablesActions() {
        composeTestRule.setContent {
            ExportDataDialog(
                isExporting = true,
                onDismiss = {},
                onExportRepo = {},
            )
        }

        composeTestRule
            .onNodeWithText(context.getString(R.string.settings_detail_downloading_archive))
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText(context.getString(R.string.settings_detail_download_profile_data))
            .assertIsNotEnabled()
        composeTestRule
            .onNodeWithText(context.getString(R.string.common_close))
            .assertIsNotEnabled()
    }
}
