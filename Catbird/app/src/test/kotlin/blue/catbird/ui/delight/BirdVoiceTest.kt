package blue.catbird.ui.delight

import android.content.Context
import android.media.AudioManager
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import blue.catbird.data.settings.SettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class BirdVoiceTest {
    private class FakeAudioEnvironment(
        var soundsEnabled: Boolean = true,
        var foreground: Boolean = true,
        var ringerNormal: Boolean = true,
        var callOrMicActive: Boolean = false,
        var timeMs: Long = 10_000L,
    ) : BirdAudioEnvironment {
        override fun isInterfaceSoundsEnabled(): Boolean = soundsEnabled

        override fun isAppForeground(): Boolean = foreground

        override fun isRingerNormal(): Boolean = ringerNormal

        override fun isCallOrMicActive(): Boolean = callOrMicActive

        override fun nowMs(): Long = timeMs
    }

    private class RecordingSoundPlayer : BirdSoundPlayer {
        val prepared = mutableListOf<BirdSound>()
        val played = mutableListOf<BirdSound>()
        var released = false

        override fun prepare(sound: BirdSound) {
            prepared.add(sound)
        }

        override fun play(sound: BirdSound) {
            played.add(sound)
        }

        override fun release() {
            released = true
        }
    }

    @Test
    fun allTenSynthesizedBirdVoiceWavsExistAndContainPcmAudio() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(10, BirdSound.entries.size)

        for (sound in BirdSound.entries) {
            val bytes = context.resources.openRawResource(sound.rawResId).use { it.readBytes() }
            assertTrue("${sound.name} WAV payload unexpectedly small (${bytes.size} B)", bytes.size > 44)
            assertEquals("RIFF", String(bytes.copyOfRange(0, 4), Charsets.US_ASCII))
            assertEquals("WAVE", String(bytes.copyOfRange(8, 12), Charsets.US_ASCII))
        }
    }

    @Test
    fun throttle_firstSoundAlwaysAdmitted() {
        val throttle = BirdVoiceThrottle()
        assertTrue(throttle.admit(BirdSound.LIKE, 1_000L))
    }

    @Test
    fun throttle_dropsSoundsCloserThanGlobalMinimumGap() {
        val throttle = BirdVoiceThrottle()
        assertTrue(throttle.admit(BirdSound.LIKE, 1_000L))
        assertFalse(throttle.admit(BirdSound.REPOST, 1_030L))
        assertTrue(throttle.admit(BirdSound.REPOST, 1_060L))
    }

    @Test
    fun throttle_collapsesIncomingMessageBurstIntoSingleSound() {
        val throttle = BirdVoiceThrottle()
        assertTrue(throttle.admit(BirdSound.MESSAGE_RECEIVED, 10_000L))
        assertFalse(throttle.admit(BirdSound.MESSAGE_RECEIVED, 10_400L))
        assertFalse(throttle.admit(BirdSound.MESSAGE_RECEIVED, 11_400L))
        assertTrue(throttle.admit(BirdSound.MESSAGE_RECEIVED, 11_500L))
    }

    @Test
    fun throttle_droppedSoundDoesNotExtendWaitWindow() {
        val throttle = BirdVoiceThrottle()
        assertTrue(throttle.admit(BirdSound.MESSAGE_RECEIVED, 10_000L))
        assertFalse(throttle.admit(BirdSound.MESSAGE_RECEIVED, 11_400L))
        assertTrue(throttle.admit(BirdSound.MESSAGE_RECEIVED, 11_500L))
    }

    @Test
    fun throttle_repeatIntervalIsPerSound() {
        val throttle = BirdVoiceThrottle()
        assertTrue(throttle.admit(BirdSound.MESSAGE_RECEIVED, 10_000L))
        assertTrue(throttle.admit(BirdSound.MESSAGE_SENT, 10_500L))
    }

    @Test
    fun birdVoice_respectsSettingForegroundRingerAndCallGates() {
        val env = FakeAudioEnvironment()
        val player = RecordingSoundPlayer()
        val voice = BirdVoice(env, player, random = Random(7))

        assertTrue(voice.play(BirdSound.LIKE))
        assertEquals(listOf(BirdSound.LIKE), player.played)

        env.timeMs += 500L
        env.soundsEnabled = false
        assertFalse(voice.play(BirdSound.REPOST))

        env.soundsEnabled = true
        env.foreground = false
        env.timeMs += 500L
        assertFalse(voice.play(BirdSound.REPOST))

        env.foreground = true
        env.ringerNormal = false
        env.timeMs += 500L
        assertFalse(voice.play(BirdSound.REPOST))

        env.ringerNormal = true
        env.callOrMicActive = true
        env.timeMs += 500L
        assertFalse(voice.play(BirdSound.REPOST))

        env.callOrMicActive = false
        env.timeMs += 500L
        assertTrue(voice.play(BirdSound.REPOST))
        assertEquals(listOf(BirdSound.LIKE, BirdSound.REPOST), player.played)
    }

    @Test
    fun birdVoice_peepNeverRepeatsBackToBackAndHonorsPreferredWhenDistinct() {
        val env = FakeAudioEnvironment()
        val player = RecordingSoundPlayer()
        val voice = BirdVoice(env, player, random = Random(42))

        var previous: BirdSound? = null
        repeat(50) {
            env.timeMs += 500L
            val next = voice.peep()
            assertTrue("Expected peep in PEEPS, got $next", next in BirdSound.PEEPS)
            assertNotEquals("Peep repeated twice in a row", previous, next)
            previous = next
        }

        // Preferred peep is chosen when distinct from previous, avoided when equal to previous.
        env.timeMs += 500L
        val preferred = BirdSound.PEEPS.first { it != previous }
        assertEquals(preferred, voice.peep(preferring = preferred))
        env.timeMs += 500L
        assertNotEquals(preferred, voice.peep(preferring = preferred))
    }

    @Test
    fun birdVoice_peepStillReturnsTakeWhenMutedForVisualChirpSync() {
        val env = FakeAudioEnvironment(soundsEnabled = false)
        val player = RecordingSoundPlayer()
        val voice = BirdVoice(env, player, random = Random(11))

        val first = voice.peep()
        val second = voice.peep()
        assertTrue(first in BirdSound.PEEPS)
        assertTrue(second in BirdSound.PEEPS)
        assertNotEquals(first, second)
        assertTrue("Muted voice must not play audio", player.played.isEmpty())
    }

    @Test
    fun birdVoice_playMomentRoutesSilentAndActiveMoments() {
        val env = FakeAudioEnvironment()
        val player = RecordingSoundPlayer()
        val voice = BirdVoice(env, player, random = Random(3))

        assertNull(voice.play(FeedbackMoment.UNLIKE))
        assertNull(voice.play(FeedbackMoment.UNREPOST))
        assertTrue(player.played.isEmpty())

        assertEquals(BirdSound.FOLLOW, voice.play(FeedbackMoment.SUPPORT_THANKS))
        assertEquals(listOf(BirdSound.FOLLOW), player.played)

        env.timeMs += 500L
        val pokeSound = voice.play(FeedbackMoment.BIRD_POKE)
        assertTrue(pokeSound in BirdSound.PEEPS)
        assertEquals(2, player.played.size)
    }

    @Test
    fun birdVoice_preparePreloadsAllClipsOnlyWhenEnabled() {
        val env = FakeAudioEnvironment(soundsEnabled = false)
        val player = RecordingSoundPlayer()
        val voice = BirdVoice(env, player)

        voice.prepare()
        assertTrue(player.prepared.isEmpty())

        env.soundsEnabled = true
        voice.prepare()
        assertEquals(BirdSound.entries, player.prepared)
    }

    @Test
    fun androidEnvironment_obeysRingerModeAndVoiceCallModeWithoutRequestingAudioFocus() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = SettingsRepository(context)
        repo.interfaceSoundsEnabled = true
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val shadowAudio = shadowOf(audioManager)

        val env =
            AndroidBirdAudioEnvironment(
                context = context,
                settingsRepository = repo,
                foregroundChecker = { true },
            )

        audioManager.ringerMode = AudioManager.RINGER_MODE_NORMAL
        audioManager.mode = AudioManager.MODE_NORMAL
        assertTrue(env.isRingerNormal())
        assertFalse(env.isCallOrMicActive())

        audioManager.ringerMode = AudioManager.RINGER_MODE_VIBRATE
        assertFalse(env.isRingerNormal())

        audioManager.ringerMode = AudioManager.RINGER_MODE_SILENT
        assertFalse(env.isRingerNormal())

        audioManager.ringerMode = AudioManager.RINGER_MODE_NORMAL
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        assertTrue(env.isCallOrMicActive())

        audioManager.mode = AudioManager.MODE_IN_CALL
        assertTrue(env.isCallOrMicActive())

        audioManager.mode = AudioManager.MODE_NORMAL
        assertFalse(env.isCallOrMicActive())
        assertNull("BirdVoice must never request audio focus", shadowAudio.lastAudioFocusRequest)
    }
}
