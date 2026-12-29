package blue.catbird.feature.chat.voice

import android.media.AudioTrack
import android.os.Build
import blue.catbird.mls.MLSImageCache
import blue.catbird.mls.MlsSdkManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class VoiceMessagePlayerTest {
    private val sampleEmbedA =
        MLSAudioEmbedData(
            blobId = "blob-a",
            key = "a2V5",
            iv = "aXY=",
            sha256 = "sha-a",
            contentType = VOICE_CONTENT_TYPE,
            size = 1024L,
            durationMs = 42_000L,
            waveform = listOf(0.2f, 0.5f, 0.9f),
        )

    private val sampleEmbedB =
        sampleEmbedA.copy(
            blobId = "blob-b",
            sha256 = "sha-b",
            durationMs = 18_000L,
        )

    private fun fakePcmBytes(sampleCount: Int = 4_800): ByteArray = ByteArray(sampleCount * 2) { 1 }

    private fun fakeAudioTrack(): AudioTrack {
        var headPosition = 0
        return mockk<AudioTrack>(relaxed = true) {
            every { setPlaybackHeadPosition(any()) } answers {
                headPosition = firstArg()
                AudioTrack.SUCCESS
            }
            every { playbackHeadPosition } answers { headPosition }
        }
    }

    @Test
    fun `seekTo on inactive bubble with embed loads and seeks to requested progress`() {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val sdkManager = mockk<MlsSdkManager>()
        val cache = mockk<MLSImageCache>()
        val track = fakeAudioTrack()
        coEvery { cache.getImageBytes("blob-a", any(), any(), "sha-a") } returns byteArrayOf(1, 2, 3)
        coEvery { sdkManager.decodeOpusVoiceToPcm(any()) } returns fakePcmBytes()

        val player = VoiceMessagePlayer(sdkManager, cache, scope, dispatcher) { track }
        player.seekTo("msg-a", 0.57f, sampleEmbedA)

        // Immediately activates and exposes sought position while loading.
        assertEquals("msg-a", player.state.value.activeMessageId)
        assertTrue(player.state.value.isLoading)
        assertEquals(0.57f, player.state.value.progress, 0.001f)
        assertEquals(positionMsForProgress(42_000L, 0.57f), player.state.value.positionMs)

        scope.runCurrent()

        assertEquals("msg-a", player.state.value.activeMessageId)
        assertFalse(player.state.value.isLoading)
        assertTrue(player.state.value.isPlaying)
        assertEquals(0.57f, player.state.value.progress, 0.02f)
        verify { track.setPlaybackHeadPosition(seekSampleOffset(0.57f, 4_800)) }
        verify { track.play() }
        player.release()
    }

    @Test
    fun `seekTo on second bubble switches active message and preserves single active player`() {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val sdkManager = mockk<MlsSdkManager>()
        val cache = mockk<MLSImageCache>()
        val createdTracks = mutableListOf<AudioTrack>()
        coEvery { cache.getImageBytes(any(), any(), any(), any()) } returns byteArrayOf(1, 2, 3)
        coEvery { sdkManager.decodeOpusVoiceToPcm(any()) } returns fakePcmBytes()

        val player =
            VoiceMessagePlayer(sdkManager, cache, scope, dispatcher) {
                fakeAudioTrack().also(createdTracks::add)
            }
        player.seekTo("msg-a", 0.25f, sampleEmbedA)
        scope.runCurrent()
        assertEquals("msg-a", player.state.value.activeMessageId)

        player.seekTo("msg-b", 0.5f, sampleEmbedB)
        scope.runCurrent()

        assertEquals("msg-b", player.state.value.activeMessageId)
        assertTrue(player.state.value.isPlaying)
        assertEquals(18_000L, player.state.value.durationMs)
        assertEquals(0.5f, player.state.value.progress, 0.02f)
        assertEquals(2, createdTracks.size)
        verify { createdTracks[0].release() }
        verify { createdTracks[1].setPlaybackHeadPosition(seekSampleOffset(0.5f, 4_800)) }
        player.release()
    }

    @Test
    fun `seekTo while active message is still loading updates pending seek offset`() {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val gate = CompletableDeferred<ByteArray>()
        val sdkManager = mockk<MlsSdkManager>()
        val cache = mockk<MLSImageCache>()
        val track = fakeAudioTrack()
        coEvery { cache.getImageBytes("blob-a", any(), any(), "sha-a") } coAnswers { gate.await() }
        coEvery { sdkManager.decodeOpusVoiceToPcm(any()) } returns fakePcmBytes()

        val player = VoiceMessagePlayer(sdkManager, cache, scope, dispatcher) { track }
        player.seekTo("msg-a", 0.2f, sampleEmbedA)
        assertEquals(0.2f, player.state.value.progress, 0.001f)

        player.seekTo("msg-a", 0.75f, sampleEmbedA)
        assertEquals(0.75f, player.state.value.progress, 0.001f)

        gate.complete(byteArrayOf(1, 2, 3))
        scope.runCurrent()

        assertEquals("msg-a", player.state.value.activeMessageId)
        assertFalse(player.state.value.isLoading)
        assertEquals(0.75f, player.state.value.progress, 0.02f)
        verify { track.setPlaybackHeadPosition(seekSampleOffset(0.75f, 4_800)) }
        player.release()
    }

    @Test
    fun `seekTo on inactive bubble without embed remains safe no-op`() {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val player = VoiceMessagePlayer(mockk(), mockk(), scope, dispatcher)

        player.seekTo("msg-a", 0.5f)
        scope.advanceUntilIdle()

        assertNull(player.state.value.activeMessageId)
        assertEquals(0f, player.state.value.progress, 0.001f)
    }
}
