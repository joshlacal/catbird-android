package blue.catbird.feature.composer

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import blue.catbird.data.repository.SearchRepository
import blue.catbird.data.repository.ThreadRepository
import blue.catbird.services.posting.PostingService
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Test

class ComposerImageStateTest {

    @Test
    fun `test removeImage and setAltText transitions`() {
        val context = mockk<Context>(relaxed = true)
        val savedStateHandle = SavedStateHandle()
        val threadRepository = mockk<ThreadRepository>(relaxed = true)
        val postingService = mockk<PostingService>(relaxed = true)
        val searchRepository = mockk<SearchRepository>(relaxed = true)

        val viewModel = PostComposerViewModel(
            savedStateHandle = savedStateHandle,
            threadRepository = threadRepository,
            postingService = postingService,
            searchRepository = searchRepository,
            context = context
        )

        // Construct sample images with small byte arrays
        val image1 = ComposerImage(
            id = "id1",
            bytes = byteArrayOf(1, 2, 3),
            altText = "Alt text 1"
        )
        val image2 = ComposerImage(
            id = "id2",
            bytes = byteArrayOf(4, 5),
            altText = "Alt text 2"
        )

        // Inject the images into the private _uiState flow using reflection
        val field = PostComposerViewModel::class.java.getDeclaredField("_uiState")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val uiStateFlow = field.get(viewModel) as MutableStateFlow<ComposerUiState>
        uiStateFlow.value = uiStateFlow.value.copy(images = listOf(image1, image2))

        // 1. Verify initial setup
        assertEquals(2, viewModel.uiState.value.images.size)
        assertEquals("Alt text 1", viewModel.uiState.value.images[0].altText)
        assertEquals("Alt text 2", viewModel.uiState.value.images[1].altText)

        // 2. Test setAltText
        viewModel.setAltText("id1", "Updated Alt 1")
        assertEquals("Updated Alt 1", viewModel.uiState.value.images[0].altText)
        // Ensure image2 is unaffected
        assertEquals("Alt text 2", viewModel.uiState.value.images[1].altText)

        // 3. Test removeImage
        viewModel.removeImage("id1")
        assertEquals(1, viewModel.uiState.value.images.size)
        assertEquals("id2", viewModel.uiState.value.images[0].id)

        // 4. Test remove non-existent image does nothing
        viewModel.removeImage("non-existent")
        assertEquals(1, viewModel.uiState.value.images.size)
    }
}
