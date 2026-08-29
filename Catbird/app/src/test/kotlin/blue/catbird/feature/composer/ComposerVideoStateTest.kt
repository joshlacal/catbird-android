package blue.catbird.feature.composer

import blue.catbird.feature.composer.state.ComposerVideoState
import blue.catbird.feature.composer.state.VideoCaption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposerVideoStateTest {

    @Test
    fun `video state transitions from idle to done`() {
        val idle = ComposerVideoState.Idle(uri = "file://video.mp4")
        assertEquals(0, idle.captions.size)
        assertEquals("", idle.altText)

        val uploading = ComposerVideoState.Uploading(
            uri = idle.uri,
            progress = 0.5f,
            altText = "test alt",
        )
        assertEquals(0.5f, uploading.progress)
        assertEquals("test alt", uploading.altText)

        val processing = ComposerVideoState.Processing(
            uri = idle.uri,
            jobId = "job-123",
            progress = 0.8f,
            altText = "test alt",
        )
        assertEquals("job-123", processing.jobId)

        val done = ComposerVideoState.Done(
            uri = idle.uri,
            jobId = "job-123",
            blobJson = "{}",
            width = 1920,
            height = 1080,
            altText = "test alt",
            captions = listOf(VideoCaption(lang = "en", vttUri = "file://subs.vtt")),
        )
        assertEquals(1920, done.width)
        assertEquals(1080, done.height)
        assertEquals(1, done.captions.size)
        assertEquals("en", done.captions[0].lang)
    }

    @Test
    fun `failed video processing surfaces job id and error message`() {
        val error = ComposerVideoState.Error(
            uri = "file://video.mp4",
            message = "Video too long",
            jobId = "job-999",
        )
        assertEquals("job-999", error.jobId)
        assertTrue(error.message.contains("Video too long"))
    }
}
