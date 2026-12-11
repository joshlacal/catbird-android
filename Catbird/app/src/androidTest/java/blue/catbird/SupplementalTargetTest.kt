package blue.catbird

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.domain.model.AppList
import blue.catbird.domain.model.ListCreator
import blue.catbird.domain.model.ListPurpose
import blue.catbird.domain.model.StarterPack
import blue.catbird.feature.auth.AccountProvider
import blue.catbird.feature.auth.LoginContent
import blue.catbird.feature.auth.LoginMode
import blue.catbird.feature.auth.LoginUiState
import blue.catbird.feature.lists.ListHeader
import blue.catbird.feature.starterpacks.StarterPackHeader
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.lightbox.LightboxImage
import blue.catbird.ui.lightbox.LightboxOverlay
import blue.catbird.ui.lightbox.LightboxRequest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SupplementalTargetTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun eachProviderIsOneFullWidthRadioControl() {
        var provider by mutableStateOf(AccountProvider.Bluesky)
        compose.setContent {
            CatbirdTheme(dynamicColor = false) {
                LoginContent(
                    LoginUiState(mode = LoginMode.CREATE_ACCOUNT, selectedProvider = provider),
                    onSubmit = {},
                    onSelectProvider = { provider = it },
                    mascotSlot = {},
                )
            }
        }
        val radio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
        compose.onAllNodes(radio).assertCountEquals(AccountProvider.entries.size)
        val custom = compose.onNodeWithText(AccountProvider.Custom.displayName)
        custom.performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        custom.assertIsSelected()
        compose.runOnIdle { assertEquals(AccountProvider.Custom, provider) }
    }

    @Test
    fun scaledListAndPackCreatorLinksRemainIndependentlyReachable() {
        val owner = ListCreator("did:plc:reader", "reader.example", null, null)
        var listOpens = 0
        var packOpens = 0
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(1.8f)) {
                CatbirdTheme(darkTheme = true, dynamicColor = false) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        ListHeader(
                            list = AppList("at://list", "cid", "Birdwatchers", ListPurpose.CURATE_LIST, null, null, owner, 5, ""),
                            onCreatorClick = { listOpens++ },
                        )
                        StarterPackHeader(
                            pack =
                                StarterPack(
                                    "at://pack",
                                    "cid",
                                    "Gardening",
                                    null,
                                    null,
                                    owner.copy(handle = "garden.example"),
                                    null,
                                    10,
                                    emptyList(),
                                    0,
                                    emptyList(),
                                    null,
                                    "",
                                ),
                            isOwner = true,
                            isFollowingAll = false,
                            onFollowAll = {},
                            onOpenShare = {},
                            onCreatorClick = { packOpens++ },
                        )
                    }
                }
            }
        }
        compose
            .onNodeWithText(
                "by @reader.example",
            ).performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        compose
            .onNodeWithText(
                "by @garden.example",
            ).performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        compose.runOnIdle {
            assertEquals(1, listOpens)
            assertEquals(1, packOpens)
        }
        captureExpressiveScreen("list-pack-creator-large", compose.onRoot())
    }

    @Test
    fun lightboxAnnouncesActualPositionBeyondTenImages() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val uri = "android.resource://${context.packageName}/${R.drawable.ic_launcher_foreground}"
        val request = LightboxRequest(List(12) { LightboxImage(uri, null, null) }, initialIndex = 10)
        var closed = 0
        compose.setContent {
            CatbirdTheme(dynamicColor = false) { LightboxOverlay(request, { closed++ }, {}, {}) }
        }
        compose.onNodeWithText("Image 11 of 12").assertIsDisplayed()
        compose.onNodeWithContentDescription("Image options").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        captureExpressiveScreen("lightbox-page-eleven", compose.onRoot())
        compose.onNodeWithContentDescription("Close").assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(1, closed) }
    }
}
