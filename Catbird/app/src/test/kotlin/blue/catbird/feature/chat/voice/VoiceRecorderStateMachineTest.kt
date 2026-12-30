package blue.catbird.feature.chat.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceRecorderStateMachineTest {
    @Test
    fun startsInIdleState() {
        val sm = VoiceRecorderStateMachine()
        assertEquals(VoiceRecordingState.Idle, sm.state)
    }

    @Test
    fun startRecordingEntersRecordingState() {
        val sm = VoiceRecorderStateMachine()
        val state = sm.startRecording(locked = true) as VoiceRecordingState.Recording
        assertEquals(0L, state.elapsedMs)
        assertTrue(state.isLocked)
        assertTrue(state.waveformSamples.isEmpty())
    }

    @Test
    fun appendSampleClampsLevelsAndBoundsWaveformHistory() {
        val sm = VoiceRecorderStateMachine(maxWaveformPoints = 4, maxDurationMs = 10_000L)
        sm.startRecording()

        assertFalse(sm.appendSample(-0.5f, 100L))
        assertFalse(sm.appendSample(0.25f, 200L))
        assertFalse(sm.appendSample(1.8f, 300L))
        assertFalse(sm.appendSample(Float.NaN, 400L))
        assertFalse(sm.appendSample(0.6f, 500L))

        val state = sm.state as VoiceRecordingState.Recording
        assertEquals(500L, state.elapsedMs)
        assertEquals(listOf(0.25f, 1.0f, 0.0f, 0.6f), state.waveformSamples)
    }

    @Test
    fun appendSampleSignalsMaxDurationReached() {
        val sm = VoiceRecorderStateMachine(maxDurationMs = 5_000L)
        sm.startRecording()

        assertFalse(sm.appendSample(0.4f, 4_999L))
        assertTrue(sm.appendSample(0.4f, 6_500L))

        val state = sm.state as VoiceRecordingState.Recording
        assertEquals(5_000L, state.elapsedMs)
    }

    @Test
    fun lockRecordingSetsLockedFlag() {
        val sm = VoiceRecorderStateMachine()
        sm.startRecording(locked = false)
        val locked = sm.lockRecording() as VoiceRecordingState.Recording
        assertTrue(locked.isLocked)
    }

    @Test
    fun requestSendRejectsRecordingShorterThanMinimum() {
        val sm = VoiceRecorderStateMachine(minDurationMs = 500L)
        sm.startRecording()
        sm.appendSample(0.3f, 499L)

        assertFalse(sm.requestSend())
        assertEquals(
            VoiceRecordingState.Error(VoiceRecorderErrorReason.RECORDING_TOO_SHORT),
            sm.state,
        )
    }

    @Test
    fun requestSendTransitionsToProcessingWhenDurationValid() {
        val sm = VoiceRecorderStateMachine(minDurationMs = 500L)
        sm.startRecording()
        sm.appendSample(0.5f, 500L)

        assertTrue(sm.requestSend())
        assertEquals(VoiceRecordingState.Processing, sm.state)

        sm.onSendComplete()
        assertEquals(VoiceRecordingState.Idle, sm.state)
    }

    @Test
    fun cancelAndResetReturnToIdle() {
        val sm = VoiceRecorderStateMachine()
        sm.startRecording()
        sm.appendSample(0.5f, 1_000L)
        sm.cancel()
        assertEquals(VoiceRecordingState.Idle, sm.state)

        sm.onError(VoiceRecorderErrorReason.RECORDER_UNAVAILABLE)
        assertTrue(sm.state is VoiceRecordingState.Error)
        sm.reset()
        assertEquals(VoiceRecordingState.Idle, sm.state)
    }

    @Test
    fun appendSampleAndSendAreIgnoredWhenNotRecording() {
        val sm = VoiceRecorderStateMachine()
        assertFalse(sm.appendSample(0.5f, 1_000L))
        assertFalse(sm.requestSend())
        assertFalse(sm.stopForReview())
        assertFalse(sm.sendFromReview())
        assertFalse(sm.retrySend())
        assertEquals(VoiceRecordingState.Idle, sm.state)
    }

    @Test
    fun stopForReviewRejectsRecordingShorterThanMinimum() {
        val sm = VoiceRecorderStateMachine(minDurationMs = 500L)
        sm.startRecording()
        sm.appendSample(0.4f, 499L)

        assertFalse(sm.stopForReview())
        assertEquals(
            VoiceRecordingState.Error(VoiceRecorderErrorReason.RECORDING_TOO_SHORT),
            sm.state,
        )
    }

    @Test
    fun stopForReviewTransitionsToReviewingAndPreservesWaveformAndMaxDurationFlag() {
        val sm = VoiceRecorderStateMachine(minDurationMs = 500L, maxDurationMs = 5_000L)
        sm.startRecording()
        sm.appendSample(0.2f, 1_000L)
        sm.appendSample(0.8f, 5_000L)

        assertTrue(sm.stopForReview(isMaxDurationReached = true))
        val reviewing = sm.state as VoiceRecordingState.Reviewing
        assertEquals(5_000L, reviewing.durationMs)
        assertEquals(listOf(0.2f, 0.8f), reviewing.waveformSamples)
        assertTrue(reviewing.isMaxDurationReached)
    }

    @Test
    fun sendFromReviewAndRetryPreserveClipMetadataAcrossFailures() {
        val sm = VoiceRecorderStateMachine(minDurationMs = 500L)
        sm.startRecording()
        sm.appendSample(0.3f, 800L)
        sm.appendSample(0.9f, 1_600L)

        assertTrue(sm.stopForReview())
        assertTrue(sm.sendFromReview())
        assertEquals(VoiceRecordingState.Processing, sm.state)

        val failed = sm.onSendFailed("Network unavailable") as VoiceRecordingState.SendFailed
        assertEquals(1_600L, failed.durationMs)
        assertEquals(listOf(0.3f, 0.9f), failed.waveformSamples)
        assertEquals("Network unavailable", failed.errorMessage)

        assertTrue(sm.retrySend())
        assertEquals(VoiceRecordingState.Processing, sm.state)

        val failedAgain = sm.onSendFailed("Server timeout") as VoiceRecordingState.SendFailed
        assertEquals(1_600L, failedAgain.durationMs)
        assertEquals(listOf(0.3f, 0.9f), failedAgain.waveformSamples)
        assertEquals("Server timeout", failedAgain.errorMessage)

        assertTrue(sm.retrySend())
        sm.onSendComplete()
        assertEquals(VoiceRecordingState.Idle, sm.state)
    }

    @Test
    fun immediateSendFailureTransitionsToSendFailedWithMetadata() {
        val sm = VoiceRecorderStateMachine(minDurationMs = 500L)
        sm.startRecording()
        sm.appendSample(0.5f, 1_200L)

        assertTrue(sm.requestSend())
        assertEquals(VoiceRecordingState.Processing, sm.state)

        val failed = sm.onSendFailed("Upload failed") as VoiceRecordingState.SendFailed
        assertEquals(1_200L, failed.durationMs)
        assertEquals(listOf(0.5f), failed.waveformSamples)
        assertEquals("Upload failed", failed.errorMessage)
    }

    @Test
    fun discardReturnsToIdleFromReviewingAndSendFailed() {
        val sm = VoiceRecorderStateMachine(minDurationMs = 500L)
        sm.startRecording()
        sm.appendSample(0.6f, 1_000L)
        assertTrue(sm.stopForReview())
        assertEquals(VoiceRecordingState.Idle, sm.discard())

        sm.startRecording()
        sm.appendSample(0.6f, 1_000L)
        assertTrue(sm.requestSend())
        sm.onSendFailed("Offline")
        assertTrue(sm.state is VoiceRecordingState.SendFailed)
        assertEquals(VoiceRecordingState.Idle, sm.discard())
    }
}
