package blue.catbird.ui.delight

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import blue.catbird.data.settings.SettingsRepository
import blue.catbird.ui.components.HapticFeedbackController
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tactile intensity tier for [FeedbackMoment], matching `docs/brand/10-delight.md`.
 * Doing something lands firmly; undoing and arriving events land lighter.
 */
enum class FeedbackHaptic {
    LIGHT,
    SOFT,
    MEDIUM,
    SUCCESS,
    ;

    /** Maps to the closest native Android [HapticFeedbackConstants] value for the current API level. */
    fun toAndroidConstant(): Int =
        when (this) {
            LIGHT -> HapticFeedbackConstants.CLOCK_TICK
            SOFT ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    HapticFeedbackConstants.TEXT_HANDLE_MOVE
                } else {
                    HapticFeedbackConstants.CLOCK_TICK
                }
            MEDIUM -> HapticFeedbackConstants.CONTEXT_CLICK
            SUCCESS ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    HapticFeedbackConstants.CONFIRM
                } else {
                    HapticFeedbackConstants.CONTEXT_CLICK
                }
        }
}

/**
 * All 11 earned feedback moments defined in `docs/brand/10-delight.md`.
 *
 * Ordinary taps, selections, and drags are not moments: they keep plain system haptics
 * and stay silent. Adding a moment is a brand design decision.
 */
enum class FeedbackMoment(
    val haptic: FeedbackHaptic,
    val sound: BirdSound?,
) {
    /** Liking a post: medium haptic + one low, round bloop. */
    LIKE(FeedbackHaptic.MEDIUM, BirdSound.LIKE),

    /** Taking a like back: light haptic, silent. */
    UNLIKE(FeedbackHaptic.LIGHT, null),

    /** Reposting: medium haptic + echoed two-note chirp. */
    REPOST(FeedbackHaptic.MEDIUM, BirdSound.REPOST),

    /** Undoing a repost: light haptic, silent. */
    UNREPOST(FeedbackHaptic.LIGHT, null),

    /** Following someone: success haptic + rising fifth hello. */
    FOLLOW(FeedbackHaptic.SUCCESS, BirdSound.FOLLOW),

    /** A post, reply, or thread went out: success haptic + three rising take-off peeps. */
    POST_PUBLISHED(FeedbackHaptic.SUCCESS, BirdSound.PUBLISH),

    /** A chat message leaves: soft haptic + upward whoop. */
    MESSAGE_SENT(FeedbackHaptic.SOFT, BirdSound.MESSAGE_SENT),

    /** A chat message arrives while open: light haptic + quieter downward whoop. */
    MESSAGE_RECEIVED(FeedbackHaptic.LIGHT, BirdSound.MESSAGE_RECEIVED),

    /** Pull-to-refresh brought unseen posts into the timeline: light haptic + short catbird mew. */
    FEED_REFRESHED(FeedbackHaptic.LIGHT, BirdSound.REFRESH),

    /** Tapping the mascot: light haptic + one of 3 non-repeating peeps. */
    BIRD_POKE(FeedbackHaptic.LIGHT, BirdSound.PEEP_1),

    /** Completed Support Catbird tip: success haptic + reuses the warm follow hello. */
    SUPPORT_THANKS(FeedbackHaptic.SUCCESS, BirdSound.FOLLOW),
}

/**
 * Determines whether a pull-to-refresh brought unseen posts into the top of the timeline,
 * so [FeedbackMoment.FEED_REFRESHED] only mews for genuine news (`docs/brand/10-delight.md`).
 */
object FeedRefreshOutcome {
    const val LEADING_WINDOW = 20

    fun broughtNewPosts(
        before: List<String>,
        after: List<String>,
    ): Boolean {
        if (after.isEmpty()) return false
        val known = before.toHashSet()
        return after.take(LEADING_WINDOW).any { id -> id !in known }
    }
}

/**
 * Single named entry point for Catbird's Delight moments (`docs/brand/10-delight.md`).
 *
 * Fires the moment's Android haptic (gated on Settings → Accessibility → Disable haptic feedback)
 * and its [BirdVoice] clip together. Call sites never choose a haptic constant or `.wav` file.
 */
@Singleton
open class CatbirdFeedback internal constructor(
    private val birdVoice: BirdVoice?,
    private val isHapticsEnabled: () -> Boolean,
    private val hapticPerformer: (View?, HapticFeedbackController?, FeedbackHaptic) -> Unit,
    private val purrPerformer: (View?, HapticFeedbackController?) -> Unit,
) {
    @Inject
    constructor(
        birdVoice: BirdVoice,
        settingsRepository: SettingsRepository,
    ) : this(
        birdVoice = birdVoice,
        isHapticsEnabled = { !settingsRepository.hapticsDisabled },
        hapticPerformer = ::performAndroidHaptic,
        purrPerformer = ::performAndroidPetPurr,
    )

    /**
     * Fires [moment]'s haptic and sound together.
     *
     * Returns the selected [BirdSound] (or `null` for silent undo moments) so visual
     * animations such as [CatbirdBirdCompanion]'s chirp frame can sync to the chosen clip.
     */
    open fun play(
        moment: FeedbackMoment,
        view: View? = null,
        hapticHelper: HapticFeedbackController? = null,
        preferredPeep: BirdSound? = null,
    ): BirdSound? {
        if (isHapticsEnabled()) {
            hapticPerformer(view, hapticHelper, moment.haptic)
        }
        val fallbackSound =
            if (moment == FeedbackMoment.BIRD_POKE && preferredPeep != null && preferredPeep in BirdSound.PEEPS) {
                preferredPeep
            } else {
                moment.sound
            }
        return birdVoice?.play(moment, preferredPeep) ?: fallbackSound
    }

    /** Soft low-amplitude tactile pulse used during quiet companion head-petting discovery. */
    open fun performPetPurr(
        view: View? = null,
        hapticHelper: HapticFeedbackController? = null,
    ) {
        if (isHapticsEnabled()) {
            purrPerformer(view, hapticHelper)
        }
    }

    /** Preloads bird voice clips so the first tap responds without latency. */
    open fun prepare() {
        birdVoice?.prepare()
    }

    companion object {
        /** Silent, no-op implementation used as the fallback default for [LocalCatbirdFeedback]. */
        val NoOp: CatbirdFeedback =
            CatbirdFeedback(
                birdVoice = null,
                isHapticsEnabled = { false },
                hapticPerformer = { _, _, _ -> },
                purrPerformer = { _, _ -> },
            )

        internal fun performAndroidHaptic(
            view: View?,
            hapticHelper: HapticFeedbackController?,
            haptic: FeedbackHaptic,
        ) {
            if (view != null) {
                view.performHapticFeedback(haptic.toAndroidConstant())
                return
            }
            if (hapticHelper != null) {
                when (haptic) {
                    FeedbackHaptic.SUCCESS -> hapticHelper.performSuccess()
                    FeedbackHaptic.MEDIUM -> hapticHelper.performLongPress()
                    FeedbackHaptic.LIGHT, FeedbackHaptic.SOFT -> hapticHelper.performTap()
                }
            }
        }

        internal fun performAndroidPetPurr(
            view: View?,
            hapticHelper: HapticFeedbackController?,
        ) {
            if (view != null) {
                val constant =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
                    } else {
                        HapticFeedbackConstants.CLOCK_TICK
                    }
                view.performHapticFeedback(constant)
            } else {
                hapticHelper?.performTap()
            }
        }
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface CatbirdDelightEntryPoint {
    fun catbirdFeedback(): CatbirdFeedback
}

/**
 * CompositionLocal supplying the active [CatbirdFeedback] instance.
 *
 * Provide the Hilt singleton at the root activity/theme, or override with a recording fake
 * in Compose tests. When left at [CatbirdFeedback.NoOp], [rememberCatbirdFeedback] resolves
 * the Hilt singleton automatically if available.
 */
val LocalCatbirdFeedback = staticCompositionLocalOf<CatbirdFeedback> { CatbirdFeedback.NoOp }

/**
 * Returns the nearest [LocalCatbirdFeedback], falling back to the Hilt `@Singleton`
 * [CatbirdFeedback] from the application graph (or [CatbirdFeedback.NoOp] in unit tests).
 */
@Composable
fun rememberCatbirdFeedback(): CatbirdFeedback {
    val local = LocalCatbirdFeedback.current
    if (local !== CatbirdFeedback.NoOp) return local
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            EntryPointAccessors
                .fromApplication(
                    context.applicationContext,
                    CatbirdDelightEntryPoint::class.java,
                ).catbirdFeedback()
        }.getOrElse { CatbirdFeedback.NoOp }
    }
}
