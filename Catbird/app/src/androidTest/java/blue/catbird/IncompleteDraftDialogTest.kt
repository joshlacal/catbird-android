package blue.catbird

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import blue.catbird.feature.composer.drafts.IncompleteDraftDialog
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class IncompleteDraftDialogTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun textCopyRequiresTap() = exercise(hasText = true, copy = true)

    @Test
    fun cancelKeepsEditingInRtl() = exercise(hasText = true, copy = false)

    @Test
    fun noCopyForMediaOnly() = exercise(hasText = false, copy = false)

    private fun exercise(
        hasText: Boolean,
        copy: Boolean,
    ) {
        val actions = mutableListOf<String>()
        val direction = if (copy) LayoutDirection.Ltr else LayoutDirection.Rtl
        ui.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                CatbirdTheme(dynamicColor = false) {
                    IncompleteDraftDialog(hasText, { actions += "copy" }, { actions += "cancel" })
                }
            }
        }
        val confirm = ui.onNodeWithText(ui.activity.getString(R.string.incomplete_draft_copy))
        val cancel = ui.onNodeWithText(ui.activity.getString(R.string.incomplete_draft_cancel))
        if (!hasText) confirm.assertDoesNotExist()
        val key =
            when {
                !hasText -> "media"
                copy -> "text"
                else -> "cancel"
            }
        captureExpressiveScreen("draft-$key", ui.onNode(isDialog()))
        val button = if (copy) confirm else cancel
        button
            .performScrollTo()
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        captureExpressiveScreen("draft-$key-action", ui.onNode(isDialog()))
        button.performTouchInput { click() }
        ui.runOnIdle { assertEquals(listOf(if (copy) "copy" else "cancel"), actions) }
    }
}
