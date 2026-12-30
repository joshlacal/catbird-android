package blue.catbird.feature.chat.voice

import android.media.AudioTrack
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class VoicePreviewPlayerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeBufferedTrack(
        private val bufferCapacityFrames: Int,
        private val resetHeadOnStop: Boolean = false,
    ) {
        var writtenFrames: Int = 0
            private set
        var playedFrames: Int = 0
            private set
        var discardedFrames: Int = 0
            private set
        var stopCalled: Boolean = false
            private set
        var pauseCalled: Boolean = false
            private set
        var flushCalled: Boolean = false
            private set

        private var headPosition: Int = 0
        private var queuedFrames: Int = 0
        private var stopped: Boolean = false

        val audioTrack: AudioTrack =
            mockk<AudioTrack>(relaxed = true) {
                every { playbackHeadPosition } answers { headPosition }
                every { play() } answers {
                    stopped = false
                }
                every { write(any<ShortArray>(), any(), any(), any()) } answers {
                    val size = thirdArg<Int>()
                    writtenFrames += size
                    queuedFrames += size
                    if (queuedFrames > bufferCapacityFrames) {
                        val presented = queuedFrames - bufferCapacityFrames
                        playedFrames += presented
                        headPosition += presented
                        queuedFrames -= presented
                    }
                    size
                }
                every { stop() } answers {
                    stopCalled = true
                    stopped = true
                    if (resetHeadOnStop) {
                        headPosition = 0
                    }
                }
                every { pause() } answers {
                    pauseCalled = true
                }
                every { flush() } answers {
                    flushCalled = true
                    discardedFrames += queuedFrames
                    queuedFrames = 0
                }
            }

        fun advancePlayedFrames(frames: Int) {
            val toPlay = frames.coerceAtMost(queuedFrames)
            playedFrames += toPlay
            if (!stopped || !resetHeadOnStop) {
                headPosition += toPlay
            }
            queuedFrames -= toPlay
        }
    }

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

    @Test
    fun normalCompletionDrainsBufferedFramesBeforeResettingUi() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val totalSamples = VOICE_SAMPLE_RATE_HZ
            val bufferedTailFrames = VOICE_SAMPLE_RATE_HZ / 4
            val pcmFile = createSilentPcmFile("buffered_completion.pcm", durationSeconds = 1)
            val clip =
                RecordedVoiceClip(
                    pcmFile = pcmFile,
                    sampleRate = VOICE_SAMPLE_RATE_HZ,
                    durationMs = 1_000L,
                )
            val fakeTrack = FakeBufferedTrack(bufferCapacityFrames = bufferedTailFrames)
            val player =
                VoicePreviewPlayer(
                    scope = TestScope(dispatcher),
                    ioDispatcher = dispatcher,
                    trackFactory = { fakeTrack.audioTrack },
                )

            player.togglePlayPause(clip)
            runCurrent()

            // Final write has returned, but the buffered tail has not finished playing yet.
            assertEquals(totalSamples, fakeTrack.writtenFrames)
            assertEquals(totalSamples - bufferedTailFrames, fakeTrack.playedFrames)
            assertTrue("Normal completion must call stop() to drain queued frames", fakeTrack.stopCalled)
            assertFalse("Normal completion must not call pause()", fakeTrack.pauseCalled)
            assertFalse("Normal completion must not call flush()", fakeTrack.flushCalled)
            assertEquals(0, fakeTrack.discardedFrames)
            assertTrue(
                "UI must stay playing while buffered tail frames are still draining",
                player.state.value.isPlaying,
            )

            // Half of the buffered tail plays; playback must still be active.
            fakeTrack.advancePlayedFrames(bufferedTailFrames / 2)
            advanceTimeBy(16L)
            runCurrent()
            assertTrue(player.state.value.isPlaying)
            assertEquals(0, fakeTrack.discardedFrames)

            // Remaining buffered tail finishes playing; UI now resets cleanly without flushing.
            fakeTrack.advancePlayedFrames(bufferedTailFrames)
            advanceTimeBy(16L)
            runCurrent()
            assertEquals(totalSamples, fakeTrack.playedFrames)
            assertEquals(0, fakeTrack.discardedFrames)
            assertFalse(fakeTrack.pauseCalled)
            assertFalse(fakeTrack.flushCalled)
            assertFalse(player.state.value.isPlaying)
            assertEquals(0f, player.state.value.progress, 0.001f)
            assertEquals(0L, player.state.value.positionMs)
            assertEquals(1_000L, player.state.value.durationMs)

            player.release()
        }

    @Test
    fun explicitCancelDuringBufferedDrainStopsPromptlyAndDiscardsQueuedFrames() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val bufferedTailFrames = VOICE_SAMPLE_RATE_HZ / 4
            val pcmFile = createSilentPcmFile("buffered_cancel.pcm", durationSeconds = 1)
            val clip =
                RecordedVoiceClip(
                    pcmFile = pcmFile,
                    sampleRate = VOICE_SAMPLE_RATE_HZ,
                    durationMs = 1_000L,
                )

            // 1. Explicit pause() during drain stops immediately and flushes queued tail.
            val pauseTrack = FakeBufferedTrack(bufferCapacityFrames = bufferedTailFrames)
            val pausePlayer =
                VoicePreviewPlayer(
                    scope = TestScope(dispatcher),
                    ioDispatcher = dispatcher,
                    trackFactory = { pauseTrack.audioTrack },
                )
            pausePlayer.togglePlayPause(clip)
            runCurrent()
            assertTrue(pausePlayer.state.value.isPlaying)
            assertTrue(pauseTrack.playedFrames < pauseTrack.writtenFrames)

            pausePlayer.pause()
            assertFalse("Explicit pause must immediately clear isPlaying", pausePlayer.state.value.isPlaying)
            assertTrue("Explicit pause must call pause()", pauseTrack.pauseCalled)
            assertTrue("Explicit pause must call flush()", pauseTrack.flushCalled)
            assertEquals(bufferedTailFrames, pauseTrack.discardedFrames)
            advanceUntilIdle()
            assertFalse(pausePlayer.state.value.isPlaying)
            pausePlayer.release()

            // 2. Explicit stop() during drain stops immediately and flushes queued tail.
            val stopTrack = FakeBufferedTrack(bufferCapacityFrames = bufferedTailFrames)
            val stopPlayer =
                VoicePreviewPlayer(
                    scope = TestScope(dispatcher),
                    ioDispatcher = dispatcher,
                    trackFactory = { stopTrack.audioTrack },
                )
            stopPlayer.togglePlayPause(clip)
            runCurrent()
            assertTrue(stopPlayer.state.value.isPlaying)
            assertTrue(stopTrack.playedFrames < stopTrack.writtenFrames)

            stopPlayer.stop()
            assertEquals(VoicePreviewPlaybackState(), stopPlayer.state.value)
            assertTrue("Explicit stop must call pause()", stopTrack.pauseCalled)
            assertTrue("Explicit stop must call flush()", stopTrack.flushCalled)
            assertEquals(bufferedTailFrames, stopTrack.discardedFrames)
            advanceUntilIdle()
            assertEquals(VoicePreviewPlaybackState(), stopPlayer.state.value)
            assertTrue("Retained PCM file must stay on disk after stop()", pcmFile.exists())
        }

    @Test
    fun cancelledWriteCannotAdvancePositionOfLaterSeek() {
        val executor = Executors.newFixedThreadPool(2)
        val ioDispatcher = executor.asCoroutineDispatcher()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + ioDispatcher)
        try {
            val pcmFile = createSilentPcmFile("cancelled_write_seek.pcm", durationSeconds = 2)
            val totalSamples = 2 * VOICE_SAMPLE_RATE_HZ
            val clip = RecordedVoiceClip(pcmFile = pcmFile, sampleRate = VOICE_SAMPLE_RATE_HZ, durationMs = 2_000L)
            val firstWriteEntered = CountDownLatch(1)
            val allowFirstWriteReturn = CountDownLatch(1)
            val firstWriteExited = CountDownLatch(1)
            val shouldBlockWrite = AtomicBoolean(true)
            val postSeekOffsets = mutableListOf<Int>()
            val postSeekWriteStarted = CountDownLatch(1)
            val played = AtomicInteger(0)

            val player =
                VoicePreviewPlayer(
                    scope = scope,
                    ioDispatcher = ioDispatcher,
                    trackFactory = {
                        mockk<AudioTrack>(relaxed = true) {
                            every { playbackHeadPosition } answers { played.get() }
                            every { write(any<ShortArray>(), any(), any(), any()) } answers {
                                val offset = secondArg<Int>()
                                val size = thirdArg<Int>()
                                if (shouldBlockWrite.compareAndSet(true, false)) {
                                    firstWriteEntered.countDown()
                                    allowFirstWriteReturn.await(5, TimeUnit.SECONDS)
                                    firstWriteExited.countDown()
                                } else {
                                    postSeekOffsets.add(offset)
                                    postSeekWriteStarted.countDown()
                                    played.addAndGet(size)
                                }
                                size
                            }
                        }
                    },
                )

            player.togglePlayPause(clip)
            assertTrue("First write must start", firstWriteEntered.await(5, TimeUnit.SECONDS))
            player.pause()
            player.seekTo(clip, 0.5f)
            allowFirstWriteReturn.countDown()
            assertTrue("Cancelled write must finish returning", firstWriteExited.await(5, TimeUnit.SECONDS))
            Thread.sleep(50)

            assertFalse(player.state.value.isPlaying)
            assertEquals(0.5f, player.state.value.progress, 0.001f)
            assertEquals(1_000L, player.state.value.positionMs)

            player.togglePlayPause(clip)
            assertTrue("Post-seek write must start", postSeekWriteStarted.await(5, TimeUnit.SECONDS))
            assertEquals(seekSampleOffset(0.5f, totalSamples), postSeekOffsets.first())
            player.release()
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun cancelledWriteCannotAdvancePositionOfLaterRetry() {
        val executor = Executors.newFixedThreadPool(2)
        val ioDispatcher = executor.asCoroutineDispatcher()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + ioDispatcher)
        try {
            val pcmFile = createSilentPcmFile("cancelled_write_retry.pcm", durationSeconds = 2)
            val totalSamples = 2 * VOICE_SAMPLE_RATE_HZ
            val clip = RecordedVoiceClip(pcmFile = pcmFile, sampleRate = VOICE_SAMPLE_RATE_HZ, durationMs = 2_000L)
            val blockedWriteEntered = CountDownLatch(1)
            val allowBlockedWriteReturn = CountDownLatch(1)
            val blockedWriteExited = CountDownLatch(1)
            val retryCompleted = CountDownLatch(1)
            val retryTrackOffsets = mutableListOf<Int>()
            val trackCounter = AtomicInteger(0)

            val player =
                VoicePreviewPlayer(
                    scope = scope,
                    ioDispatcher = ioDispatcher,
                    trackFactory = {
                        val currentTrack = trackCounter.incrementAndGet()
                        val played = AtomicInteger(0)
                        mockk<AudioTrack>(relaxed = true) {
                            every { playbackHeadPosition } answers { played.get() }
                            every { write(any<ShortArray>(), any(), any(), any()) } answers {
                                val offset = secondArg<Int>()
                                val size = thirdArg<Int>()
                                if (currentTrack == 1) {
                                    blockedWriteEntered.countDown()
                                    allowBlockedWriteReturn.await(5, TimeUnit.SECONDS)
                                    blockedWriteExited.countDown()
                                } else {
                                    retryTrackOffsets.add(offset)
                                    played.addAndGet(size)
                                    if (offset + size >= totalSamples) retryCompleted.countDown()
                                }
                                size
                            }
                        }
                    },
                )

            player.togglePlayPause(clip)
            assertTrue("Initial write must block", blockedWriteEntered.await(5, TimeUnit.SECONDS))
            player.stop()
            player.togglePlayPause(clip)
            allowBlockedWriteReturn.countDown()
            assertTrue("Cancelled write must exit", blockedWriteExited.await(5, TimeUnit.SECONDS))
            assertTrue("Retry playback must complete", retryCompleted.await(5, TimeUnit.SECONDS))
            assertEquals(0, retryTrackOffsets.first())
            player.release()
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun normalCompletionWithStopResettingPlaybackHeadUsesBoundedDrainAndReplaysWithoutHanging() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val totalSamples = VOICE_SAMPLE_RATE_HZ
            val bufferedTailFrames = VOICE_SAMPLE_RATE_HZ / 4 // 250 ms queued tail
            val pcmFile = createSilentPcmFile("reset_head_on_stop.pcm", durationSeconds = 1)
            val clip =
                RecordedVoiceClip(
                    pcmFile = pcmFile,
                    sampleRate = VOICE_SAMPLE_RATE_HZ,
                    durationMs = 1_000L,
                )
            val tracks = mutableListOf<FakeBufferedTrack>()
            val player =
                VoicePreviewPlayer(
                    scope = TestScope(dispatcher),
                    ioDispatcher = dispatcher,
                    trackFactory = {
                        FakeBufferedTrack(
                            bufferCapacityFrames = bufferedTailFrames,
                            resetHeadOnStop = true,
                        ).also(tracks::add).audioTrack
                    },
                )

            player.togglePlayPause(clip)
            runCurrent()

            val firstTrack = tracks.single()
            assertEquals(totalSamples, firstTrack.writtenFrames)
            assertTrue("Normal completion must call stop()", firstTrack.stopCalled)
            assertEquals(
                "Android AudioTrack.stop() resets playbackHeadPosition to 0",
                0,
                firstTrack.audioTrack.playbackHeadPosition,
            )
            assertFalse(firstTrack.pauseCalled)
            assertFalse(firstTrack.flushCalled)
            assertEquals(0, firstTrack.discardedFrames)
            assertTrue("Player must stay active while queued tail drains", player.state.value.isPlaying)

            // Wait almost the full 250 ms tail duration: head stays 0, player must remain active.
            advanceTimeBy(240L)
            runCurrent()
            assertTrue("Player must remain active until queued tail has had time to play", player.state.value.isPlaying)
            assertFalse(firstTrack.pauseCalled)
            assertFalse(firstTrack.flushCalled)

            // Once the bounded fallback elapses, playback completes cleanly without hanging.
            firstTrack.advancePlayedFrames(bufferedTailFrames)
            advanceUntilIdle()
            assertFalse("Bounded fallback must finish playback without hanging", player.state.value.isPlaying)
            assertEquals(0f, player.state.value.progress, 0.001f)
            assertEquals(0L, player.state.value.positionMs)
            assertEquals(1_000L, player.state.value.durationMs)
            assertEquals(0, firstTrack.discardedFrames)

            // Replay the retained clip immediately on the same track without hanging.
            val sameTrackReplayStates = playAndCollectStates(player, clip)
            assertEquals(1, tracks.size)
            assertEquals(2 * totalSamples, firstTrack.writtenFrames)
            assertTrue(sameTrackReplayStates.any { it.isPlaying && it.progress > 0f && it.positionMs > 0L })
            assertFalse(player.state.value.isPlaying)
            assertEquals(0f, player.state.value.progress, 0.001f)
            assertTrue("Retained PCM clip must remain on disk", pcmFile.exists())

            player.release()
        }

    @Test
    fun explicitInterruptDuringResetHeadDrainStopsPromptlyAndAllowsReplay() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val bufferedTailFrames = VOICE_SAMPLE_RATE_HZ / 4 // 250 ms queued tail
            val pcmFile = createSilentPcmFile("reset_head_interrupt.pcm", durationSeconds = 1)
            val clip =
                RecordedVoiceClip(
                    pcmFile = pcmFile,
                    sampleRate = VOICE_SAMPLE_RATE_HZ,
                    durationMs = 1_000L,
                )
            val tracks = mutableListOf<FakeBufferedTrack>()
            val player =
                VoicePreviewPlayer(
                    scope = TestScope(dispatcher),
                    ioDispatcher = dispatcher,
                    trackFactory = {
                        FakeBufferedTrack(
                            bufferCapacityFrames = bufferedTailFrames,
                            resetHeadOnStop = true,
                        ).also(tracks::add).audioTrack
                    },
                )

            // 1. Prompt pause() during bounded fallback drain.
            player.togglePlayPause(clip)
            runCurrent()
            val pauseTrack = tracks[0]
            assertTrue(player.state.value.isPlaying)
            assertEquals(0, pauseTrack.audioTrack.playbackHeadPosition)

            player.pause()
            assertFalse("Pause must interrupt bounded drain promptly", player.state.value.isPlaying)
            assertTrue(pauseTrack.pauseCalled)
            assertTrue(pauseTrack.flushCalled)
            assertEquals(bufferedTailFrames, pauseTrack.discardedFrames)
            advanceUntilIdle()
            assertFalse(player.state.value.isPlaying)

            // 2. Prompt stop() during bounded fallback drain, then replay retained clip cleanly.
            player.stop()
            player.togglePlayPause(clip)
            runCurrent()
            val stopTrack = tracks[1]
            assertTrue(player.state.value.isPlaying)
            assertEquals(0, stopTrack.audioTrack.playbackHeadPosition)

            player.stop()
            assertEquals(VoicePreviewPlaybackState(), player.state.value)
            assertTrue(stopTrack.pauseCalled)
            assertTrue(stopTrack.flushCalled)
            assertEquals(bufferedTailFrames, stopTrack.discardedFrames)
            assertTrue("Retained PCM clip must remain on disk for replay", pcmFile.exists())

            val replayStates = playAndCollectStates(player, clip)
            assertEquals(3, tracks.size)
            assertTrue(replayStates.any { it.isPlaying && it.progress > 0f && it.positionMs > 0L })
            assertFalse("Replay after stop() must complete without hanging", player.state.value.isPlaying)
            assertEquals(0f, player.state.value.progress, 0.001f)
            assertEquals(0L, player.state.value.positionMs)
            assertEquals(1_000L, player.state.value.durationMs)
            assertTrue(pcmFile.exists())

            player.release()
        }
}
