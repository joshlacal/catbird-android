package blue.catbird.feature.chat.voice

import android.media.AudioTrack
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class VoicePreviewPlayerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createSilentPcmFile(
        name: String,
        durationSeconds: Int = 3,
        sampleRate: Int = VOICE_SAMPLE_RATE_HZ,
    ): File {
        val sampleCount = durationSeconds * sampleRate
        return tempFolder.newFile(name).apply {
            writeBytes(ByteArray(sampleCount * 2))
        }
    }

    private fun fakeStreamAudioTrack(
        onPlay: (() -> Unit)? = null,
        onWrite: ((Int, Int) -> Int)? = null,
    ): AudioTrack =
        mockk<AudioTrack>(relaxed = true) {
            every { play() } answers {
                onPlay?.invoke()
            }
            every { write(any<ShortArray>(), any(), any(), any()) } answers {
                val offset = secondArg<Int>()
                val size = thirdArg<Int>()
                onWrite?.invoke(offset, size) ?: size
            }
        }

    private fun TestScope.playAndCollectStates(
        player: VoicePreviewPlayer,
        clip: RecordedVoiceClip,
    ): List<VoicePreviewPlaybackState> {
        val observed = mutableListOf<VoicePreviewPlaybackState>()
        val collector =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                player.state.toList(observed)
            }
        player.togglePlayPause(clip)
        advanceUntilIdle()
        collector.cancel()
        return observed
    }

    @Test
    fun stopAndReplaySameRetainedClipProgressesAndCompletesWhileKeepingFileForRetry() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val pcmFile = createSilentPcmFile("three_second_silent.pcm", durationSeconds = 3)
            val clip =
                RecordedVoiceClip(
                    pcmFile = pcmFile,
                    sampleRate = VOICE_SAMPLE_RATE_HZ,
                    durationMs = 3_000L,
                )
            val createdTracks = mutableListOf<AudioTrack>()
            val player =
                VoicePreviewPlayer(
                    scope = TestScope(dispatcher),
                    ioDispatcher = dispatcher,
                    trackFactory = { fakeStreamAudioTrack().also(createdTracks::add) },
                )

            // Initial preview playback completes normally.
            val firstRunStates = playAndCollectStates(player, clip)
            assertTrue(
                "Initial preview must observe playing state with non-zero progress and position",
                firstRunStates.any { it.isPlaying && it.progress > 0f && it.positionMs > 0L },
            )
            assertFalse(player.state.value.isPlaying)
            assertEquals(0f, player.state.value.progress, 0.001f)
            assertEquals(0L, player.state.value.positionMs)
            assertEquals(3_000L, player.state.value.durationMs)
            assertEquals(1, createdTracks.size)

            // Stop as the send handler does before an upload attempt that fails.
            player.stop()
            assertEquals(VoicePreviewPlaybackState(), player.state.value)
            verify { createdTracks[0].release() }
            assertTrue("Retained PCM clip must remain on disk for retry after stop()", pcmFile.exists())

            // Replay the exact same retained clip after upload failure.
            val replayStates = playAndCollectStates(player, clip)
            assertEquals("Replay after stop() must create a fresh AudioTrack", 2, createdTracks.size)
            verify(atLeast = 1) { createdTracks[1].play() }
            assertTrue(
                "Replay must observe playing state with actual progress > 0 and positionMs > 0",
                replayStates.any { it.isPlaying && it.progress > 0f && it.positionMs > 0L },
            )
            assertTrue(
                "Replay must reach full progress before completion reset",
                replayStates.any { it.progress >= 0.99f && it.positionMs >= 2_900L },
            )
            assertFalse("Replay must reset isPlaying=false upon completion", player.state.value.isPlaying)
            assertEquals(0f, player.state.value.progress, 0.001f)
            assertEquals(0L, player.state.value.positionMs)
            assertEquals(3_000L, player.state.value.durationMs)
            assertTrue("Retained PCM clip must still exist for retry after replay", pcmFile.exists())

            player.release()
        }

    @Test
    fun failedTrackCreationPlayAndWriteResetIsPlayingWhileKeepingClipAvailable() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val pcmFile = createSilentPcmFile("failed_start_clip.pcm", durationSeconds = 1)
            val clip =
                RecordedVoiceClip(
                    pcmFile = pcmFile,
                    sampleRate = VOICE_SAMPLE_RATE_HZ,
                    durationMs = 1_000L,
                )

            // 1. Track factory throws during initialization.
            val failingFactoryPlayer =
                VoicePreviewPlayer(
                    scope = TestScope(dispatcher),
                    ioDispatcher = dispatcher,
                    trackFactory = { error("AudioTrack failed to initialize") },
                )
            failingFactoryPlayer.togglePlayPause(clip)
            advanceUntilIdle()
            assertFalse(failingFactoryPlayer.state.value.isPlaying)
            assertEquals(0f, failingFactoryPlayer.state.value.progress, 0.001f)
            assertEquals(0L, failingFactoryPlayer.state.value.positionMs)
            assertTrue("Clip file must stay available after track init failure", pcmFile.exists())

            // 2. track.play() throws.
            val failingPlayPlayer =
                VoicePreviewPlayer(
                    scope = TestScope(dispatcher),
                    ioDispatcher = dispatcher,
                    trackFactory = {
                        fakeStreamAudioTrack(
                            onPlay = { throw IllegalStateException("AudioTrack play failed") },
                        )
                    },
                )
            failingPlayPlayer.togglePlayPause(clip)
            advanceUntilIdle()
            assertFalse(failingPlayPlayer.state.value.isPlaying)
            assertTrue("Clip file must stay available after play() failure", pcmFile.exists())
            failingPlayPlayer.release()

            // 3. track.write() returns an AudioTrack error code.
            val failingWritePlayer =
                VoicePreviewPlayer(
                    scope = TestScope(dispatcher),
                    ioDispatcher = dispatcher,
                    trackFactory = {
                        fakeStreamAudioTrack(
                            onWrite = { _, _ -> AudioTrack.ERROR_INVALID_OPERATION },
                        )
                    },
                )
            failingWritePlayer.togglePlayPause(clip)
            advanceUntilIdle()
            assertFalse(
                "Failed AudioTrack.write() must reset isPlaying=false",
                failingWritePlayer.state.value.isPlaying,
            )
            assertTrue("Clip file must stay available after write() failure", pcmFile.exists())
            failingWritePlayer.release()
        }

    @Test
    fun seekAfterStopStartsReplayFromSoughtOffsetAndCompletes() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val pcmFile = createSilentPcmFile("seek_after_stop.pcm", durationSeconds = 2)
            val clip =
                RecordedVoiceClip(
                    pcmFile = pcmFile,
                    sampleRate = VOICE_SAMPLE_RATE_HZ,
                    durationMs = 2_000L,
                )
            val writtenOffsets = mutableListOf<Int>()
            val player =
                VoicePreviewPlayer(
                    scope = TestScope(dispatcher),
                    ioDispatcher = dispatcher,
                    trackFactory = {
                        fakeStreamAudioTrack(
                            onWrite = { offset, size ->
                                writtenOffsets.add(offset)
                                size
                            },
                        )
                    },
                )

            player.togglePlayPause(clip)
            advanceUntilIdle()
            player.stop()
            writtenOffsets.clear()

            player.seekTo(clip, 0.5f)
            assertFalse(player.state.value.isPlaying)
            assertEquals(0.5f, player.state.value.progress, 0.001f)
            assertEquals(1_000L, player.state.value.positionMs)

            player.togglePlayPause(clip)
            advanceUntilIdle()

            val expectedStartOffset = seekSampleOffset(0.5f, 2 * VOICE_SAMPLE_RATE_HZ)
            assertTrue("Replay should have written samples", writtenOffsets.isNotEmpty())
            assertEquals(expectedStartOffset, writtenOffsets.first())
            assertFalse(player.state.value.isPlaying)
            assertEquals(0f, player.state.value.progress, 0.001f)
            assertTrue(pcmFile.exists())

            player.release()
        }
}
