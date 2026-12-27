package blue.catbird

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import blue.catbird.feature.settings.SettingsSwitchRow
import blue.catbird.feature.settings.privacy.PrivacyIconBadge
import blue.catbird.theme.CatbirdTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Exercise real pointer targets with local state only, without requesting an account change. */
class SettingsSwitchRowDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun tapAcrossSwitchRow() = exercise(LayoutDirection.Ltr)

    @Test
    fun tapAcrossMirroredSwitchRow() = exercise(LayoutDirection.Rtl)

    private fun exercise(direction: LayoutDirection) {
        val changes = mutableListOf<Boolean>()
        val checked = mutableStateOf(false)
        val description = "Require an email confirmation code when signing in to your account."
        ui.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                CatbirdTheme(dynamicColor = false, darkTheme = direction == LayoutDirection.Rtl) {
                    Surface {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SettingsSwitchRow(
                                title = "Email 2FA",
                                checked = checked.value,
                                onCheckedChange = {
                                    checked.value = it
                                    changes += it
                                },
                                description = description,
                                leadingContent = {
                                    PrivacyIconBadge(
                                        Icons.Filled.Shield,
                                        MaterialTheme.colorScheme.primaryContainer,
                                        MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                },
                            )
                            SettingsSwitchRow(
                                title = "Show automation label",
                                checked = false,
                                onCheckedChange = { changes += it },
                                isLoading = true,
                            )
                        }
                    }
                }
            }
        }
        ui.onAllNodes(isToggleable(), useUnmergedTree = true).assertCountEquals(2)
        val row = ui.onNodeWithText("Email 2FA")
        row
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            .assertIsOff()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        tapEnglishDescription(description)
        row.assertIsOn()
        captureExpressiveScreen("switch-$direction", ui.onRoot())
        ui.onNodeWithText("Email 2FA", useUnmergedTree = true).performTouchInput { click() }
        row.assertIsOff()
        row.performTouchInput {
            val inset = 40.dp.toPx()
            click(Offset(if (direction == LayoutDirection.Ltr) width - inset else inset, minOf(centerY, inset)))
        }
        row.assertIsOn()
        ui.onNodeWithText("Show automation label").assertIsNotEnabled().performTouchInput { click() }
        ui.runOnIdle { assertEquals(listOf(true, false, true), changes) }
    }

    private fun tapEnglishDescription(description: String) {
        val supportingText = ui.onNodeWithText(description, useUnmergedTree = true)
        val layouts = mutableListOf<TextLayoutResult>()
        supportingText
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(layouts)
        // The row mirrors with the UI. An English sentence still ends with punctuation on the right.
        assertEquals(ResolvedTextDirection.Ltr, layouts.single().getParagraphDirection(0))
        supportingText.performTouchInput { click() }
    }
}
