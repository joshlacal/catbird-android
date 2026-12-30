package blue.catbird.feature.chat.voice

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import blue.catbird.R
import blue.catbird.feature.chat.VoiceRecordingStateEffects
import blue.catbird.theme.CatbirdTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class VoiceAccountChangedSnackbarComposeTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val controllerScopes = mutableListOf<CoroutineScope>()

    @After
    fun tearDown() {
        controllerScopes.forEach { it.cancel() }
        controllerScopes.clear()
    }

    private fun newControllerScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also(controllerScopes::add)

    private fun createSyntheticSilentPcm(name: String): File =
        tempFolder.newFile(name).apply {
            // 200 ms of 16-bit mono silence at 16 kHz (synthetic fixture; no microphone needed).
            writeBytes(ByteArray(6_400))
        }

    private fun createClip(
        pcmFile: File,
        ownerAccountDid: String = "did:plc:accountA",
        conversationId: String = "convo-1",
    ): RecordedVoiceClip =
        RecordedVoiceClip(
            pcmFile = pcmFile,
            durationMs = 2_400L,
            sampleRate = VOICE_SAMPLE_RATE_HZ,
            waveformSamples = listOf(0.2f, 0.5f, 0.8f),
            ownerAccountDid = ownerAccountDid,
            conversationId = conversationId,
        )

    private fun setVoiceScreenHarness(
        controller: VoiceSendController,
        snackbarHostState: SnackbarHostState,
        onVoiceMessageSent: () -> Unit,
    ) {
        composeTestRule.setContent {
            CatbirdTheme(darkTheme = false) {
                val coroutineScope = rememberCoroutineScope()
                val voiceSendState by controller.state.collectAsStateWithLifecycle()
                val voiceMessageSentCount by controller.sentCount.collectAsStateWithLifecycle()
                val hostState = remember { snackbarHostState }

                VoiceRecordingStateEffects(
                    conversationId = "convo-1",
                    voiceRecordingState = voiceSendState,
                    voiceMessageSentCount = voiceMessageSentCount,
                    snackbarHostState = hostState,
                    coroutineScope = coroutineScope,
                    onStopPreview = {},
                    onClearError = controller::clearError,
                    onVoiceMessageSent = onVoiceMessageSent,
                )

                Scaffold(snackbarHost = { SnackbarHost(hostState) }) { padding ->
                    Box(modifier = Modifier.padding(padding)) {
                        if (voiceSendState.showsRecorderBar) {
                            VoiceRecorderBar(
                                state = voiceSendState,
                                onCancel = controller::discard,
                                onSend = {},
                                onRetrySend = { controller.retry() },
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `retrying stale failed clip after account switch keeps localized snackbar visible after Idle is restored`() {
        val pcmFile = createSyntheticSilentPcm("stale_retry_snackbar.pcm")
        var activeAccountDid = "did:plc:accountA"
        var sendAttempts = 0
        var sentFeedbackCount = 0
        val snackbarHostState = SnackbarHostState()
        val controller =
            VoiceSendController(
                scope = newControllerScope(),
                conversationId = "convo-1",
                currentAccountDid = { activeAccountDid },
                performSend = {
                    sendAttempts += 1
                    VoiceSendOutcome.Failed("Temporary network error")
                },
            )
        setVoiceScreenHarness(controller, snackbarHostState) { sentFeedbackCount += 1 }

        composeTestRule.runOnIdle { assertTrue(controller.send(createClip(pcmFile))) }
        composeTestRule.waitForIdle()
        assertTrue(controller.state.value is VoiceRecordingState.SendFailed)
        assertTrue("Retained clip must remain on disk before retry", pcmFile.exists())

        activeAccountDid = "did:plc:accountB"
        composeTestRule.onNodeWithContentDescription("Retry sending voice message").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.mainClock.advanceTimeBy(500L)
        composeTestRule.waitForIdle()

        assertEquals(VoiceRecordingState.Idle, controller.state.value)
        assertNull(controller.retainedClip())
        assertFalse("Stale PCM clip must be deleted on account-changed retry", pcmFile.exists())
        assertEquals("Stale retry must not invoke performSend again", 1, sendAttempts)
        assertEquals(0L, controller.sentCount.value)
        assertEquals("No stale success feedback may fire", 0, sentFeedbackCount)

        val expectedMessage =
            RuntimeEnvironment.getApplication().getString(R.string.voice_account_changed_discarded)
        assertEquals(
            "Localized account-changed snackbar must remain visible after Idle is restored",
            expectedMessage,
            snackbarHostState.currentSnackbarData?.visuals?.message,
        )
        composeTestRule.onNodeWithText(expectedMessage).assertIsDisplayed()
    }

    @Test
    fun `late success callback after account switch cleans up file and fires no stale sent feedback`() {
        val pcmFile = createSyntheticSilentPcm("late_success_feedback.pcm")
        var activeAccountDid = "did:plc:accountA"
        var sentFeedbackCount = 0
        val snackbarHostState = SnackbarHostState()
        val controller =
            VoiceSendController(
                scope = newControllerScope(),
                conversationId = "convo-1",
                currentAccountDid = { activeAccountDid },
                performSend = {
                    activeAccountDid = "did:plc:accountB"
                    VoiceSendOutcome.Sent
                },
            )
        setVoiceScreenHarness(controller, snackbarHostState) { sentFeedbackCount += 1 }

        composeTestRule.runOnIdle { assertTrue(controller.send(createClip(pcmFile))) }
        composeTestRule.waitForIdle()
        composeTestRule.mainClock.advanceTimeBy(500L)
        composeTestRule.waitForIdle()

        assertEquals(VoiceRecordingState.Idle, controller.state.value)
        assertFalse("Temp PCM file must still be cleaned up after late success", pcmFile.exists())
        assertEquals(0L, controller.sentCount.value)
        assertEquals("No stale success feedback may fire when account changed", 0, sentFeedbackCount)
        assertNull(snackbarHostState.currentSnackbarData)
    }

    @Test
    fun `same account retry success fires sent feedback once without account changed snackbar`() {
        val pcmFile = createSyntheticSilentPcm("same_account_retry_feedback.pcm")
        val activeAccountDid = "did:plc:accountA"
        var sendAttempts = 0
        var sentFeedbackCount = 0
        val snackbarHostState = SnackbarHostState()
        val controller =
            VoiceSendController(
                scope = newControllerScope(),
                conversationId = "convo-1",
                currentAccountDid = { activeAccountDid },
                performSend = {
                    sendAttempts += 1
                    if (sendAttempts == 1) {
                        VoiceSendOutcome.Failed("Temporary network error")
                    } else {
                        VoiceSendOutcome.Sent
                    }
                },
            )
        setVoiceScreenHarness(controller, snackbarHostState) { sentFeedbackCount += 1 }

        composeTestRule.runOnIdle { assertTrue(controller.send(createClip(pcmFile))) }
        composeTestRule.waitForIdle()
        assertTrue(controller.state.value is VoiceRecordingState.SendFailed)

        composeTestRule.onNodeWithContentDescription("Retry sending voice message").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.mainClock.advanceTimeBy(500L)
        composeTestRule.waitForIdle()

        assertEquals(VoiceRecordingState.Idle, controller.state.value)
        assertFalse(pcmFile.exists())
        assertEquals(2, sendAttempts)
        assertEquals(1L, controller.sentCount.value)
        assertEquals(1, sentFeedbackCount)
        assertNull(snackbarHostState.currentSnackbarData)
    }
}
