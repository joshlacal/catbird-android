package blue.catbird.ui.delight

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RawRes
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import blue.catbird.R
import blue.catbird.data.settings.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

private const val BIRD_DEFAULT_REPEAT_INTERVAL_MS = 120L
private const val BIRD_MESSAGE_RECEIVED_REPEAT_INTERVAL_MS = 1_500L
private const val BIRD_DEFAULT_CHIRP_DURATION_MS = 165L

/**
 * The ten synthesized in-app clips that make up the bird's voice (`docs/brand/10-delight.md`).
 *
 * Every clip is copied unmodified from `Catbird/Catbird/Resources/Sounds/` (produced by
 * `Catbird/tools/bird-voice/generate.py`). `SUPPORT_THANKS` intentionally reuses [FOLLOW].
 */
enum class BirdSound(
    @param:RawRes val rawResId: Int,
    val minimumRepeatIntervalMs: Long = BIRD_DEFAULT_REPEAT_INTERVAL_MS,
    val chirpDurationMs: Long = BIRD_DEFAULT_CHIRP_DURATION_MS,
) {
    PEEP_1(
        rawResId = R.raw.bird_peep_1,
        chirpDurationMs = 165L,
    ),
    PEEP_2(
        rawResId = R.raw.bird_peep_2,
        chirpDurationMs = 145L,
    ),
    PEEP_3(
        rawResId = R.raw.bird_peep_3,
        chirpDurationMs = 220L,
    ),
    LIKE(
        rawResId = R.raw.bird_like,
        chirpDurationMs = 145L,
    ),
    REPOST(
        rawResId = R.raw.bird_repost,
        chirpDurationMs = 200L,
    ),
    FOLLOW(
        rawResId = R.raw.bird_follow,
        chirpDurationMs = 250L,
    ),
    PUBLISH(
        rawResId = R.raw.bird_publish,
        chirpDurationMs = 305L,
    ),
    MESSAGE_SENT(
        rawResId = R.raw.bird_message_sent,
        chirpDurationMs = 145L,
    ),
    MESSAGE_RECEIVED(
        rawResId = R.raw.bird_message_received,
        minimumRepeatIntervalMs = BIRD_MESSAGE_RECEIVED_REPEAT_INTERVAL_MS,
        chirpDurationMs = 145L,
    ),
    REFRESH(
        rawResId = R.raw.bird_refresh,
        chirpDurationMs = 255L,
    ),
    ;

    companion object {
        const val DEFAULT_REPEAT_INTERVAL_MS = BIRD_DEFAULT_REPEAT_INTERVAL_MS
        const val MESSAGE_RECEIVED_REPEAT_INTERVAL_MS = BIRD_MESSAGE_RECEIVED_REPEAT_INTERVAL_MS
        const val DEFAULT_CHIRP_DURATION_MS = BIRD_DEFAULT_CHIRP_DURATION_MS

        /** The three takes the bird chooses between when poked, never repeating back-to-back. */
        val PEEPS: List<BirdSound> = listOf(PEEP_1, PEEP_2, PEEP_3)
    }
}

/**
 * Pure rate-limiter matching iOS `BirdVoiceThrottle` so rapid taps never machine-gun and
 * incoming message bursts collapse to a single quiet peep.
 */
class BirdVoiceThrottle(
    private val minimumGapMs: Long = DEFAULT_MINIMUM_GAP_MS,
) {
    private var lastAnyMs: Long? = null
    private val lastPlayedMs = HashMap<BirdSound, Long>(BirdSound.entries.size)

    /** Returns `true` and records playback when [sound] is admitted at [nowMs]. */
    fun admit(
        sound: BirdSound,
        nowMs: Long,
    ): Boolean {
        val lastAny = lastAnyMs
        val lastSame = lastPlayedMs[sound]
        val blockedByGlobal = lastAny != null && nowMs - lastAny < minimumGapMs
        val blockedBySame = lastSame != null && nowMs - lastSame < sound.minimumRepeatIntervalMs
        if (blockedByGlobal || blockedBySame) {
            return false
        }
        lastAnyMs = nowMs
        lastPlayedMs[sound] = nowMs
        return true
    }

    fun reset() {
        lastAnyMs = null
        lastPlayedMs.clear()
    }

    companion object {
        /** Shortest gap between any two sounds, in milliseconds (60 ms, matching iOS). */
        const val DEFAULT_MINIMUM_GAP_MS = 60L
    }
}

/** Environment gates checked before [BirdVoice] emits audio. */
internal interface BirdAudioEnvironment {
    fun isInterfaceSoundsEnabled(): Boolean

    fun isAppForeground(): Boolean

    fun isRingerNormal(): Boolean

    fun isCallOrMicActive(): Boolean

    fun nowMs(): Long
}

/** Low-level playback sink abstracted so [BirdVoice] can be unit-tested without an audio HAL. */
internal interface BirdSoundPlayer {
    fun prepare(sound: BirdSound)

    fun play(sound: BirdSound)

    fun release()
}

internal class AndroidBirdAudioEnvironment(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val foregroundChecker: () -> Boolean = ::defaultIsAppForeground,
) : BirdAudioEnvironment {
    private val audioManager: AudioManager? by lazy {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    override fun isInterfaceSoundsEnabled(): Boolean = settingsRepository.interfaceSoundsEnabled

    override fun isAppForeground(): Boolean = foregroundChecker()

    override fun isRingerNormal(): Boolean {
        val manager = audioManager ?: return false
        return runCatching { manager.ringerMode == AudioManager.RINGER_MODE_NORMAL }
            .getOrDefault(false)
    }

    override fun isCallOrMicActive(): Boolean {
        val manager = audioManager ?: return false
        return runCatching {
            isVoiceCallMode(manager.mode) || manager.activeRecordingConfigurations.isNotEmpty()
        }.getOrDefault(false)
    }

    override fun nowMs(): Long = SystemClock.elapsedRealtime()

    internal companion object {
        fun isVoiceCallMode(mode: Int): Boolean {
            val baseVoiceMode =
                mode == AudioManager.MODE_IN_CALL ||
                    mode == AudioManager.MODE_IN_COMMUNICATION ||
                    mode == AudioManager.MODE_RINGTONE
            val api33VoiceMode =
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    (
                        mode == AudioManager.MODE_CALL_SCREENING ||
                            mode == AudioManager.MODE_CALL_REDIRECT ||
                            mode == AudioManager.MODE_COMMUNICATION_REDIRECT
                    )
            return baseVoiceMode || api33VoiceMode
        }

        fun defaultIsAppForeground(): Boolean =
            runCatching {
                ProcessLifecycleOwner
                    .get()
                    .lifecycle
                    .currentState
                    .isAtLeast(Lifecycle.State.STARTED)
            }.getOrDefault(true)
    }
}

/**
 * `SoundPool`-backed player configured with `USAGE_ASSISTANCE_SONIFICATION` and
 * `CONTENT_TYPE_SONIFICATION`. Never requests audio focus so music and video mix cleanly.
 */
internal class SoundPoolBirdSoundPlayer(
    private val context: Context,
) : BirdSoundPlayer {
    private val lock = Any()
    private var soundPool: SoundPool? = null
    private val sampleIds = HashMap<BirdSound, Int>(BirdSound.entries.size)
    private val loadedSampleIds = HashSet<Int>(BirdSound.entries.size)
    private var pendingSampleId: Int? = null
    private var pendingRequestedAtMs: Long = 0L

    override fun prepare(sound: BirdSound) {
        synchronized(lock) {
            ensureSampleIdLocked(sound)
        }
    }

    override fun play(sound: BirdSound) {
        synchronized(lock) {
            val pool = ensureSoundPoolLocked() ?: return
            val sampleId = ensureSampleIdLocked(sound) ?: return
            if (sampleId in loadedSampleIds) {
                playLoadedSample(pool, sampleId)
            } else {
                // First tap before async SoundPool decode finishes: defer once briefly.
                pendingSampleId = sampleId
                pendingRequestedAtMs = SystemClock.elapsedRealtime()
            }
        }
    }

    override fun release() {
        synchronized(lock) {
            runCatching { soundPool?.release() }
            soundPool = null
            sampleIds.clear()
            loadedSampleIds.clear()
            pendingSampleId = null
        }
    }

    private fun ensureSoundPoolLocked(): SoundPool? {
        soundPool?.let { return it }
        val attributes =
            AudioAttributes
                .Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        val created =
            runCatching {
                SoundPool
                    .Builder()
                    .setMaxStreams(MAX_STREAMS)
                    .setAudioAttributes(attributes)
                    .build()
                    .also { pool ->
                        pool.setOnLoadCompleteListener { loadedPool, sampleId, status ->
                            onSampleLoaded(loadedPool, sampleId, status)
                        }
                    }
            }.onFailure { err ->
                Timber.w(err, "Failed to initialize SoundPool for BirdVoice")
            }.getOrNull()
        soundPool = created
        return created
    }

    private fun onSampleLoaded(
        pool: SoundPool,
        sampleId: Int,
        status: Int,
    ) {
        if (status != 0) return
        synchronized(lock) {
            loadedSampleIds.add(sampleId)
            val ageMs = SystemClock.elapsedRealtime() - pendingRequestedAtMs
            if (pendingSampleId == sampleId && ageMs <= PENDING_PLAY_MAX_AGE_MS) {
                pendingSampleId = null
                playLoadedSample(pool, sampleId)
            }
        }
    }

    private fun ensureSampleIdLocked(sound: BirdSound): Int? =
        sampleIds[sound] ?: ensureSoundPoolLocked()?.let { pool ->
            runCatching {
                pool.load(context, sound.rawResId, SOUND_LOAD_PRIORITY)
            }.onFailure { err ->
                Timber.w(err, "Failed to load BirdSound %s", sound.name)
            }.getOrNull()
                ?.takeIf { it > 0 }
                ?.also { sampleIds[sound] = it }
        }

    private fun playLoadedSample(
        pool: SoundPool,
        sampleId: Int,
    ) {
        runCatching {
            pool.play(sampleId, FULL_VOLUME, FULL_VOLUME, STREAM_PRIORITY, NO_LOOP, NORMAL_RATE)
        }.onFailure { err ->
            Timber.w(err, "Failed to play BirdVoice sample %d", sampleId)
        }
    }

    companion object {
        private const val MAX_STREAMS = 4
        private const val SOUND_LOAD_PRIORITY = 1
        private const val STREAM_PRIORITY = 1
        private const val NO_LOOP = 0
        private const val FULL_VOLUME = 1.0f
        private const val NORMAL_RATE = 1.0f
        private const val PENDING_PLAY_MAX_AGE_MS = 200L
    }
}

/**
 * The mascot's voice: Catbird's interface sounds on Android (`docs/brand/10-delight.md`).
 *
 * Call sites should go through [CatbirdFeedback.play] rather than invoking [BirdVoice]
 * directly so every moment fires its haptic and sound together.
 */
@Singleton
class BirdVoice internal constructor(
    private val environment: BirdAudioEnvironment,
    private val player: BirdSoundPlayer,
    private val throttle: BirdVoiceThrottle = BirdVoiceThrottle(),
    private val random: Random = Random.Default,
) {
    private val lock = Any()
    private var lastPeep: BirdSound? = null

    @Inject
    constructor(
        @ApplicationContext context: Context,
        settingsRepository: SettingsRepository,
    ) : this(
        environment = AndroidBirdAudioEnvironment(context, settingsRepository),
        player = SoundPoolBirdSoundPlayer(context),
    )

    /** Preloads all 10 clips into `SoundPool` when interface sounds are enabled. */
    fun prepare() {
        if (!environment.isInterfaceSoundsEnabled()) return
        BirdSound.entries.forEach { sound -> player.prepare(sound) }
    }

    /** True when sounds are enabled, app is foregrounded, ringer is normal, and mic/call is idle. */
    fun canPlayNow(): Boolean =
        environment.isInterfaceSoundsEnabled() &&
            environment.isAppForeground() &&
            environment.isRingerNormal() &&
            !environment.isCallOrMicActive()

    /** Plays [sound] if all environment gates and rate limits allow it. */
    fun play(sound: BirdSound): Boolean {
        val admitted =
            canPlayNow() &&
                synchronized(lock) { throttle.admit(sound, environment.nowMs()) }
        if (admitted) {
            player.play(sound)
        }
        return admitted
    }

    /**
     * Plays the sound mapped to [moment], or stays silent for silent moments (`UNLIKE`, `UNREPOST`).
     * Returns the selected [BirdSound] (including non-repeating peeps for [FeedbackMoment.BIRD_POKE])
     * even when muted or rate-limited so visual animations can sync to the clip.
     */
    fun play(
        moment: FeedbackMoment,
        preferredPeep: BirdSound? = null,
    ): BirdSound? =
        when {
            moment == FeedbackMoment.BIRD_POKE -> peep(preferring = preferredPeep)
            moment.sound != null -> {
                play(moment.sound)
                moment.sound
            }
            else -> null
        }

    /**
     * Selects one of `bird_peep_1..3`, never repeating the same take twice in a row,
     * plays it if allowed, and always returns the chosen take so the bird can animate a chirp.
     */
    fun peep(preferring: BirdSound? = null): BirdSound {
        val next =
            synchronized(lock) {
                val chosen =
                    if (preferring != null && preferring in BirdSound.PEEPS && preferring != lastPeep) {
                        preferring
                    } else {
                        val candidates = BirdSound.PEEPS.filter { it != lastPeep }
                        candidates[random.nextInt(candidates.size)]
                    }
                lastPeep = chosen
                chosen
            }
        play(next)
        return next
    }

    /** Releases underlying `SoundPool` native memory. */
    fun release() {
        player.release()
    }
}
