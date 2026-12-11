package blue.catbird

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import blue.catbird.data.repository.toDomainModel
import blue.catbird.petrel.core.types.URI
import blue.catbird.petrel.generated.AppBskyEmbedDefsAspectRatio
import blue.catbird.petrel.generated.AppBskyEmbedGalleryView
import blue.catbird.petrel.generated.AppBskyEmbedGalleryViewImage
import blue.catbird.petrel.generated.AppBskyEmbedGalleryViewItemsUnion
import blue.catbird.petrel.generated.AppBskyFeedDefsPostViewEmbedUnion
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.components.PostEmbed
import blue.catbird.ui.lightbox.LightboxController
import blue.catbird.ui.lightbox.LocalLightboxController
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GalleryEmbedDeviceTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun fifthGalleryImageOpensAtItsOwnIndexWithAltText() {
        val packageName = InstrumentationRegistry.getInstrumentation().targetContext.packageName
        val pictures =
            listOf(
                R.drawable.bird_companion_rest,
                R.drawable.bird_companion_curious,
                R.drawable.bird_companion_chirp,
                R.drawable.bird_companion_thinking,
                R.drawable.bird_companion_sleepy,
            )
        val items =
            pictures.mapIndexed { index, resource ->
                val url = URI.parse("android.resource://$packageName/$resource")
                AppBskyEmbedGalleryViewItemsUnion.ViewImage(
                    AppBskyEmbedGalleryViewImage(
                        thumbnail = url,
                        fullsize = url,
                        alt = "Gallery image ${index + 1}",
                        aspectRatio = AppBskyEmbedDefsAspectRatio(width = 1, height = 1),
                    ),
                )
            }
        val embed = AppBskyFeedDefsPostViewEmbedUnion.AppBskyEmbedGalleryView(AppBskyEmbedGalleryView(items)).toDomainModel()
        val lightbox = LightboxController()
        ui.setContent {
            CompositionLocalProvider(LocalLightboxController provides lightbox) {
                CatbirdTheme(dynamicColor = false) {
                    Column(Modifier.width(240.dp).verticalScroll(rememberScrollState())) {
                        PostEmbed(embed)
                    }
                }
            }
        }
        ui.onNodeWithTag("gallery_strip").performScrollToIndex(4)
        ui.onNodeWithContentDescription("Gallery image 5").assertIsDisplayed()
        captureExpressiveScreen("gallery-five-images", ui.onRoot())
        ui.onNodeWithContentDescription("Gallery image 5").performClick()
        ui.runOnIdle {
            val request = requireNotNull(lightbox.current.value)
            assertEquals(4, request.initialIndex)
            assertEquals("Gallery image 5", request.images[request.initialIndex].alt)
            assertEquals(pictures.size, request.images.size)
        }
    }
}
