package blue.catbird.feature.composer

import androidx.lifecycle.SavedStateHandle
import blue.catbird.R
import blue.catbird.data.bluemoji.BluemojiItem
import blue.catbird.data.bluemoji.BluemojiUploadException
import blue.catbird.data.bluemoji.BluemojiUploadFailure
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.composer.state.ComposerAction
import blue.catbird.feature.composer.state.ComposerImageRef
import blue.catbird.services.posting.PostingService
import blue.catbird.services.posting.ThreadPublishRequest
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BluemojiPublishTest {
    private val testDispatcher = StandardTestDispatcher()
    private val postingService = mockk<PostingService>()
    private val settingsRepository = mockk<SettingsRepository>(relaxed = true)

    private val did = "did:plc:w5pfavrjij2ax3ur34tvbkg2"
    private val item =
        BluemojiItem(
            uri = "at://$did/blue.moji.collection.item/wave",
            cid = "bafyreigcbejsa3332dexqnqg5t5nx5d46g57u2nndfotuiwjsq3hvsmkfa",
            did = did,
            name = ":wave:",
            alt = "Waving hand",
            inlineFormats = mapOf("png_128" to "bafkreid2gz6qqan76e5ixrw2tgrwof5aqhulxj2gqptryn7j7s4og5vepm"),
        )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { settingsRepository.observePostLanguage() } returns emptyFlow()
        every { settingsRepository.observeRequireAltText() } returns emptyFlow()
        every { settingsRepository.postLanguage } returns "en"
        every { settingsRepository.requireAltText } returns false
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(savedStateHandle: SavedStateHandle = SavedStateHandle()): PostComposerViewModel {
        return PostComposerViewModel(
            savedStateHandle = savedStateHandle,
            postingService = postingService,
            searchRepository = mockk(relaxed = true),
            linkResolver = mockk(relaxed = true),
            gifRepository = mockk(relaxed = true),
            draftRepository = mockk(relaxed = true),
            settingsRepository = settingsRepository,
            preferencesRepository = mockk(relaxed = true),
            languageSuggester = mockk(relaxed = true),
            atProtoClient = mockk(relaxed = true),
            sessionManager = mockk(relaxed = true),
            context = mockk(relaxed = true),
            ioDispatcher = testDispatcher,
            videoUploadManager = mockk(relaxed = true),
        )
    }

    @Test
    fun `Bluemoji is staged at selection and forwarded only on publish`() =
        runTest {
            val request = slot<ThreadPublishRequest>()
            coEvery { postingService.publishThread(capture(request)) } returns
                Result.success(listOf("at://did:plc:me/app.bsky.feed.post/new1"))
            val vm = createViewModel()
            advanceUntilIdle()
            val id = vm.uiState.value.activePost.id
            vm.onTextChanged(id, "   🦢 hello world", 11, 6)
            vm.selectBluemoji(item, sticker = false)
            assertFalse(request.isCaptured)
            assertEquals("   🦢 :wave: world", vm.uiState.value.activePost.text)
            assertEquals(
                "   🦢 :wave:".length,
                vm.uiState.value.pendingCursorSelection
                    ?.cursorPosition,
            )
            vm.publish()
            advanceUntilIdle()
            val placement =
                request.captured.posts
                    .single()
                    .bluemojiPlacements
                    .single()
            assertEquals(item, placement.item)
            assertEquals("🦢 ".length, placement.start)
            assertEquals("🦢 :wave:".length, placement.end)
        }

    @Test
    fun insertingAnEmojiWithStickerArtworkPreservesThePhotoAndDescription() =
        runTest {
            val vm = createViewModel()
            advanceUntilIdle()
            val id = vm.uiState.value.activePost.id
            val photo = ComposerImageRef(id = "photo", uri = "file:///photo.jpg", altText = "On the lake")
            vm.dispatch(ComposerAction.AddImages(id, listOf(photo)))
            vm.onTextChanged(id, "Hello", 5)
            val artwork = item.copy(stickerFormats = mapOf("png_512" to item.inlineFormats.getValue("png_128")))
            assertFalse(vm.uiState.value.activePost.canAddSticker)
            vm.selectBluemoji(artwork, sticker = false)
            val post = vm.uiState.value.activePost
            assertEquals(listOf(photo), post.images)
            assertEquals("Hello :wave: ", post.text)
            assertEquals(artwork, post.bluemojiPlacements.single().item)
            assertEquals(null, post.bluemojiSticker)
        }

    @Test
    fun recreatedComposerRetainsCaptionPlacementsAndSticker() =
        runTest {
            val saved = SavedStateHandle()
            val original = createViewModel(saved)
            advanceUntilIdle()
            val caption = "Hi 🦢"
            original.onTextChanged(original.uiState.value.activePost.id, caption, caption.length)
            original.selectBluemoji(item, sticker = false)
            val sticker = item.copy(stickerFormats = mapOf("png_512" to item.inlineFormats.getValue("png_128")))
            original.selectBluemoji(sticker, sticker = true)
            val encoded = checkNotNull(saved.get<String>("composerState"))
            val restored = createViewModel(SavedStateHandle(mapOf("composerState" to encoded)))
            advanceUntilIdle()
            val post = restored.uiState.value.activePost
            assertEquals("Hi 🦢 :wave:", post.text.trim())
            assertEquals(sticker, post.bluemojiSticker)
            val placement = post.bluemojiPlacements.single()
            assertEquals(item, placement.item)
            assertEquals(item.name, post.text.substring(placement.start, placement.end))
        }

    @Test
    fun requestingPermissionNeverPublishesUntilExplicitResubmission() =
        runTest {
            var published = 0
            val message = publishConfirmedBluemoji({ false }, { byteArrayOf(1) }) { published++ }
            assertEquals(0, published)
            assertEquals(R.string.bluemoji_upload_error_approve, message)
            assertEquals(null, publishConfirmedBluemoji({ true }, { byteArrayOf(1) }) { published++ })
            assertEquals(1, published)
        }

    @Test
    fun unreadableImageNeverStartsPermissionUpgrade() =
        runTest {
            var authorized = false
            val message =
                publishConfirmedBluemoji(
                    authorize = {
                        authorized = true
                        true
                    },
                    prepare = { throw IllegalArgumentException() },
                ) { error("Unexpected publication") }
            assertEquals(false, authorized)
            assertEquals(R.string.bluemoji_upload_error_unreadable_image, message)
        }

    @Test
    fun uploadFailuresMapToLocalizedStringResources() =
        runTest {
            val cases =
                mapOf(
                    BluemojiUploadFailure.PERMISSION to R.string.bluemoji_upload_error_permission,
                    BluemojiUploadFailure.IMAGE_TOO_LARGE to R.string.bluemoji_upload_error_image_too_large,
                    BluemojiUploadFailure.INVALID_RESPONSE to R.string.bluemoji_upload_error_invalid_response,
                    BluemojiUploadFailure.CREATE_FAILED to R.string.bluemoji_upload_error_create_failed,
                )
            for ((failure, expectedRes) in cases) {
                val actual =
                    publishConfirmedBluemoji({ true }, { byteArrayOf(1) }) {
                        throw BluemojiUploadException(failure)
                    }
                assertEquals(expectedRes, actual)
            }
            val generic =
                publishConfirmedBluemoji({ true }, { byteArrayOf(1) }) {
                    error("network timeout")
                }
            assertEquals(R.string.bluemoji_upload_error_generic, generic)
        }
}
