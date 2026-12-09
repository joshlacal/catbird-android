package blue.catbird.ui.delight

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import blue.catbird.R
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.feature.settings.AccessibilitySettingsScreen
import blue.catbird.feature.settings.AccessibilitySettingsViewModel
import blue.catbird.theme.CatbirdTheme
import blue.catbird.ui.components.HapticFeedbackController
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class CatbirdFeedbackTest {
    @get:Rule
    val composeRule = createComposeRule()

    private class FakeEnvironment(
        var soundsEnabled: Boolean = true,
        var nowMs: Long = 10_000L,
    ) : BirdAudioEnvironment {
        override fun isInterfaceSoundsEnabled(): Boolean = soundsEnabled

        override fun isAppForeground(): Boolean = true

        override fun isRingerNormal(): Boolean = true

        override fun isCallOrMicActive(): Boolean = false

        override fun nowMs(): Long = nowMs
    }

    private class RecordingPlayer : BirdSoundPlayer {
        val played = mutableListOf<BirdSound>()

        override fun prepare(sound: BirdSound) = Unit

        override fun play(sound: BirdSound) {
            played.add(sound)
        }

        override fun release() = Unit
    }

    @Test
    fun feedbackMoments_matchAllElevenRowsOfDelightSpec() {
        assertEquals(11, FeedbackMoment.entries.size)

        // Doing lands firmly with sound; undoing is lighter and silent.
        assertEquals(FeedbackHaptic.MEDIUM, FeedbackMoment.LIKE.haptic)
        assertEquals(BirdSound.LIKE, FeedbackMoment.LIKE.sound)
        assertEquals(FeedbackHaptic.LIGHT, FeedbackMoment.UNLIKE.haptic)
        assertNull(FeedbackMoment.UNLIKE.sound)

        assertEquals(FeedbackHaptic.MEDIUM, FeedbackMoment.REPOST.haptic)
        assertEquals(BirdSound.REPOST, FeedbackMoment.REPOST.sound)
        assertEquals(FeedbackHaptic.LIGHT, FeedbackMoment.UNREPOST.haptic)
        assertNull(FeedbackMoment.UNREPOST.sound)

        assertEquals(FeedbackHaptic.SUCCESS, FeedbackMoment.FOLLOW.haptic)
        assertEquals(BirdSound.FOLLOW, FeedbackMoment.FOLLOW.sound)

        assertEquals(FeedbackHaptic.SUCCESS, FeedbackMoment.POST_PUBLISHED.haptic)
        assertEquals(BirdSound.PUBLISH, FeedbackMoment.POST_PUBLISHED.sound)

        assertEquals(FeedbackHaptic.SOFT, FeedbackMoment.MESSAGE_SENT.haptic)
        assertEquals(BirdSound.MESSAGE_SENT, FeedbackMoment.MESSAGE_SENT.sound)

        assertEquals(FeedbackHaptic.LIGHT, FeedbackMoment.MESSAGE_RECEIVED.haptic)
        assertEquals(BirdSound.MESSAGE_RECEIVED, FeedbackMoment.MESSAGE_RECEIVED.sound)

        assertEquals(FeedbackHaptic.LIGHT, FeedbackMoment.FEED_REFRESHED.haptic)
        assertEquals(BirdSound.REFRESH, FeedbackMoment.FEED_REFRESHED.sound)

        assertEquals(FeedbackHaptic.LIGHT, FeedbackMoment.BIRD_POKE.haptic)
        assertEquals(BirdSound.PEEP_1, FeedbackMoment.BIRD_POKE.sound)

        // supportThanks intentionally reuses bird_follow.wav with success haptic.
        assertEquals(FeedbackHaptic.SUCCESS, FeedbackMoment.SUPPORT_THANKS.haptic)
        assertEquals(BirdSound.FOLLOW, FeedbackMoment.SUPPORT_THANKS.sound)

        // Every sounding moment except supportThanks has a distinct sound.
        val distinctSounds =
            FeedbackMoment.entries
                .filter { it != FeedbackMoment.SUPPORT_THANKS }
                .mapNotNull { it.sound }
        assertEquals(distinctSounds.size, distinctSounds.toSet().size)
    }

    @Test
    fun play_firesHapticAndSoundTogetherWhenEnabled() {
        val env = FakeEnvironment()
        val player = RecordingPlayer()
        val voice = BirdVoice(env, player, random = Random(1))
        val view = mockk<View>(relaxed = true)
        val feedback =
            CatbirdFeedback(
                birdVoice = voice,
                isHapticsEnabled = { true },
                hapticPerformer = CatbirdFeedback::performAndroidHaptic,
                purrPerformer = CatbirdFeedback::performAndroidPetPurr,
            )

        val sound = feedback.play(FeedbackMoment.LIKE, view = view)
        assertEquals(BirdSound.LIKE, sound)
        assertEquals(listOf(BirdSound.LIKE), player.played)
        verify(exactly = 1) { view.performHapticFeedback(FeedbackHaptic.MEDIUM.toAndroidConstant()) }
    }

    @Test
    fun play_gatesHapticsIndependentlyFromSounds() {
        val env = FakeEnvironment(soundsEnabled = true)
        val player = RecordingPlayer()
        val voice = BirdVoice(env, player, random = Random(1))
        val view = mockk<View>(relaxed = true)
        val hapticMock = mockk<HapticFeedback>(relaxed = true)
        val hapticController = HapticFeedbackController(hapticMock, hapticsDisabled = false)

        val feedback =
            CatbirdFeedback(
                birdVoice = voice,
                isHapticsEnabled = { false },
                hapticPerformer = CatbirdFeedback::performAndroidHaptic,
                purrPerformer = CatbirdFeedback::performAndroidPetPurr,
            )

        feedback.play(FeedbackMoment.FOLLOW, view = view, hapticHelper = hapticController)
        feedback.performPetPurr(view = view, hapticHelper = hapticController)

        verify(exactly = 0) { view.performHapticFeedback(any<Int>()) }
        verify(exactly = 0) { view.performHapticFeedback(any<Int>(), any<Int>()) }
        verify(exactly = 0) { hapticMock.performHapticFeedback(any()) }
        assertEquals(listOf(BirdSound.FOLLOW), player.played)
    }

    @Test
    fun play_fallsBackToHapticHelperWhenViewIsNull() {
        val env = FakeEnvironment()
        val player = RecordingPlayer()
        val voice = BirdVoice(env, player, random = Random(1))
        val hapticMock = mockk<HapticFeedback>(relaxed = true)
        val helper = HapticFeedbackController(hapticMock, hapticsDisabled = false)
        val feedback =
            CatbirdFeedback(
                birdVoice = voice,
                isHapticsEnabled = { true },
                hapticPerformer = CatbirdFeedback::performAndroidHaptic,
                purrPerformer = CatbirdFeedback::performAndroidPetPurr,
            )

        feedback.play(FeedbackMoment.UNLIKE, view = null, hapticHelper = helper)
        verify(exactly = 1) { hapticMock.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        assertTrue("UNLIKE must remain silent", player.played.isEmpty())
    }

    @Test
    fun feedRefreshOutcome_mewsOnlyForGenuineNewPostsAtTop() {
        assertTrue(FeedRefreshOutcome.broughtNewPosts(listOf("a", "b"), listOf("new", "a", "b")))
        assertFalse(FeedRefreshOutcome.broughtNewPosts(listOf("a", "b"), listOf("a", "b")))
        assertFalse(FeedRefreshOutcome.broughtNewPosts(listOf("a", "b", "c"), listOf("c", "a", "b")))
        assertTrue(FeedRefreshOutcome.broughtNewPosts(emptyList(), listOf("a")))
        assertFalse(FeedRefreshOutcome.broughtNewPosts(listOf("a"), emptyList()))
        assertFalse(FeedRefreshOutcome.broughtNewPosts(emptyList(), emptyList()))

        val known = (0 until FeedRefreshOutcome.LEADING_WINDOW).map { "known-$it" }
        assertFalse(FeedRefreshOutcome.broughtNewPosts(known, known + "older-page"))
    }

    @Test
    fun settingsRepository_interfaceSoundsDefaultsTrueAndFlowsUpdate() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val repo = SettingsRepository(context)

            assertTrue(repo.interfaceSoundsEnabled)
            assertTrue(repo.uiPreferences.interfaceSoundsEnabled)
            assertTrue(repo.observeInterfaceSoundsEnabled().first())
            assertTrue(repo.observeUiPreferences().first().interfaceSoundsEnabled)

            repo.interfaceSoundsEnabled = false
            assertFalse(repo.interfaceSoundsEnabled)
            assertFalse(repo.observeInterfaceSoundsEnabled().first())
            assertFalse(repo.observeUiPreferences().first().interfaceSoundsEnabled)

            repo.interfaceSoundsEnabled = true
            assertTrue(repo.observeInterfaceSoundsEnabled().first())
        }

    @Test
    fun accessibilitySettingsScreen_togglesInterfaceSoundsAndPlaysPeepWhenReEnabled() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = SettingsRepository(context)
        repo.interfaceSoundsEnabled = true
        val viewModel = AccessibilitySettingsViewModel(repo)

        val playedMoments = mutableListOf<FeedbackMoment>()
        val recordingFeedback =
            object : CatbirdFeedback(
                birdVoice = null,
                isHapticsEnabled = { false },
                hapticPerformer = { _, _, _ -> },
                purrPerformer = { _, _ -> },
            ) {
                override fun play(
                    moment: FeedbackMoment,
                    view: View?,
                    hapticHelper: HapticFeedbackController?,
                    preferredPeep: BirdSound?,
                ): BirdSound? {
                    playedMoments.add(moment)
                    return moment.sound
                }
            }

        composeRule.setContent {
            CompositionLocalProvider(LocalCatbirdFeedback provides recordingFeedback) {
                CatbirdTheme {
                    AccessibilitySettingsScreen(
                        onBack = {},
                        viewModel = viewModel,
                    )
                }
            }
        }

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("Interface sounds"))
        composeRule.onNodeWithText("Interface sounds").assertExists()
        composeRule.onNodeWithTag("interface_sounds_switch").assertIsOn()

        // Turning off should persist false and stay silent.
        composeRule.onNodeWithTag("interface_sounds_switch").performClick()
        composeRule.waitForIdle()
        assertFalse(repo.interfaceSoundsEnabled)
        composeRule.onNodeWithTag("interface_sounds_switch").assertIsOff()
        assertTrue(playedMoments.isEmpty())

        // Turning back on should persist true and answer with a BIRD_POKE preview.
        composeRule.onNodeWithTag("interface_sounds_switch").performClick()
        composeRule.waitForIdle()
        assertTrue(repo.interfaceSoundsEnabled)
        composeRule.onNodeWithTag("interface_sounds_switch").assertIsOn()
        assertEquals(listOf(FeedbackMoment.BIRD_POKE), playedMoments)
    }

    @Test
    fun delightStrings_areLocalizedInEnglishSpanishAndJapanese() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val locales =
            mapOf(
                Locale.ENGLISH to "Interface sounds",
                Locale.forLanguageTag("es") to "Sonidos de la interfaz",
                Locale.JAPANESE to "インターフェースサウンド",
            )
        for ((locale, expectedTitle) in locales) {
            val config = Configuration(baseContext.resources.configuration).apply { setLocale(locale) }
            val localizedContext = baseContext.createConfigurationContext(config)
            assertEquals(expectedTitle, localizedContext.getString(R.string.accessibility_interface_sounds_title))
            assertTrue(localizedContext.getString(R.string.accessibility_interface_sounds_description).isNotBlank())
            assertTrue(localizedContext.getString(R.string.bird_companion_loading_description).isNotBlank())
        }
    }
}
