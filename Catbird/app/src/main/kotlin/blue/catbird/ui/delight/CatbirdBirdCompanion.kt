package blue.catbird.ui.delight

import android.annotation.SuppressLint
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import blue.catbird.R
import blue.catbird.theme.CatbirdMotion
import blue.catbird.theme.CatbirdMotionSpecs
import blue.catbird.theme.LocalAccessibilityPreferences
import blue.catbird.ui.components.rememberHapticFeedbackController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay

/** What the bird is doing on screen (`docs/brand/10-delight.md`). */
enum class BirdRole {
    /** Standing in for progress where the wait is part of the brand (launch, sign-in). */
    LOADING,

    /** Keeping a friendly empty or waiting screen quiet company. Hidden from TalkBack. */
    COMPANION,
}

/** Ambient posture and expression vocabulary for [CatbirdBirdCompanion]. */
enum class BirdMood {
    /** Default calm presence; idle companions settle into sleepy after ~28 seconds untouched. */
    NEUTRAL,

    /** Alert and attentive with a subtle head-cock (sign-in, empty timeline, new chat). */
    CURIOUS,

    /** Unhurried contemplative tilt for deliberate loads. */
    THINKING,

    /** Cozy half-closed lids, waking briskly on touch. */
    SLEEPY,

    /** Warm centered squint reserved for rare earned warmth (e.g. Support Catbird tip). */
    HAPPY,
}

/**
 * The 7 Blender-rendered 3D companion WebP sprites produced by `brand-blender-art`
 * on a `1.4×` transparent overhang canvas (`res/drawable-nodpi/bird_companion_*.webp`).
 */
enum class BirdSpritePose(
    val resourceName: String,
) {
    REST("bird_companion_rest"),
    BLINK("bird_companion_blink"),
    CURIOUS("bird_companion_curious"),
    THINKING("bird_companion_thinking"),
    SLEEPY("bird_companion_sleepy"),
    HAPPY("bird_companion_happy"),
    CHIRP("bird_companion_chirp"),
}

/**
 * Typed registry holding the 7 `bird_companion_*` drawable resource IDs.
 *
 * When [Unbound] (the default), [CatbirdBirdCompanion] resolves the 7 drawables by canonical name
 * from app resources so this module compiles and passes tests both before and after
 * `brand-blender-art` merges its WebP assets. Once merged, `@integrator` may bind direct
 * `R.drawable.bird_companion_*` references via [LocalBirdSpriteDrawables] to skip runtime name
 * lookup and guarantee R8 resource retention.
 */
@Immutable
data class BirdSpriteDrawables(
    @param:DrawableRes val rest: Int = 0,
    @param:DrawableRes val blink: Int = 0,
    @param:DrawableRes val curious: Int = 0,
    @param:DrawableRes val thinking: Int = 0,
    @param:DrawableRes val sleepy: Int = 0,
    @param:DrawableRes val happy: Int = 0,
    @param:DrawableRes val chirp: Int = 0,
) {
    @DrawableRes
    fun drawableResFor(pose: BirdSpritePose): Int =
        when (pose) {
            BirdSpritePose.REST -> rest
            BirdSpritePose.BLINK -> blink
            BirdSpritePose.CURIOUS -> curious
            BirdSpritePose.THINKING -> thinking
            BirdSpritePose.SLEEPY -> sleepy
            BirdSpritePose.HAPPY -> happy
            BirdSpritePose.CHIRP -> chirp
        }

    fun hasAnySprite(): Boolean =
        rest != 0 ||
            blink != 0 ||
            curious != 0 ||
            thinking != 0 ||
            sleepy != 0 ||
            happy != 0 ||
            chirp != 0

    fun isComplete(): Boolean =
        rest != 0 &&
            blink != 0 &&
            curious != 0 &&
            thinking != 0 &&
            sleepy != 0 &&
            happy != 0 &&
            chirp != 0

    companion object {
        val Unbound = BirdSpriteDrawables()

        @SuppressLint("DiscouragedApi")
        fun resolveFromResources(context: Context): BirdSpriteDrawables {
            val resources = context.resources
            val packageName = context.packageName

            fun lookup(pose: BirdSpritePose): Int = resources.getIdentifier(pose.resourceName, "drawable", packageName)
            return BirdSpriteDrawables(
                rest = lookup(BirdSpritePose.REST),
                blink = lookup(BirdSpritePose.BLINK),
                curious = lookup(BirdSpritePose.CURIOUS),
                thinking = lookup(BirdSpritePose.THINKING),
                sleepy = lookup(BirdSpritePose.SLEEPY),
                happy = lookup(BirdSpritePose.HAPPY),
                chirp = lookup(BirdSpritePose.CHIRP),
            )
        }
    }
}

/**
 * Optional typed drawable binding for the 7 Blender 3D companion sprites.
 *
 * Integration hook once `brand-blender-art` merges:
 * ```kotlin
 * LocalBirdSpriteDrawables provides BirdSpriteDrawables(
 *     rest = R.drawable.bird_companion_rest,
 *     blink = R.drawable.bird_companion_blink,
 *     curious = R.drawable.bird_companion_curious,
 *     thinking = R.drawable.bird_companion_thinking,
 *     sleepy = R.drawable.bird_companion_sleepy,
 *     happy = R.drawable.bird_companion_happy,
 *     chirp = R.drawable.bird_companion_chirp,
 * )
 * ```
 */
val LocalBirdSpriteDrawables = staticCompositionLocalOf { BirdSpriteDrawables.Unbound }

/**
 * Optional override for Reduce Motion in Delight components and tests.
 * When `null` (default), [rememberReduceMotionEnabled] reads Android's system
 * "Remove animations" preference (`Settings.Global.ANIMATOR_DURATION_SCALE == 0f`).
 */
val LocalReduceMotionOverride = staticCompositionLocalOf<Boolean?> { null }

/** Reads Android's system "Remove animations" accessibility preference safely. */
fun isSystemReduceMotionEnabled(context: Context): Boolean =
    runCatching {
        val scale =
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1.0f,
            )
        scale == 0f
    }.getOrDefault(false)

/** Observes Reduce Motion live, honoring [LocalReduceMotionOverride] before system scale. */
@Composable
fun rememberReduceMotionEnabled(): Boolean {
    val override = LocalReduceMotionOverride.current
    if (override != null) return override
    val context = LocalContext.current
    var reduced by remember(context) { mutableStateOf(isSystemReduceMotionEnabled(context)) }
    DisposableEffect(context) {
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        val observer =
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    reduced = isSystemReduceMotionEnabled(context)
                }
            }
        runCatching {
            context.contentResolver.registerContentObserver(uri, false, observer)
        }
        onDispose {
            runCatching { context.contentResolver.unregisterContentObserver(observer) }
        }
    }
    return reduced
}

/** Shared timing and stage constants matching `docs/brand/10-delight.md`. */
object BirdCompanionDefaults {
    /** Stage overhang multiplier (`0.2×` per side) so hops and tilts never clip parent bounds. */
    const val STAGE_SCALE = 1.4f
    const val OVERHANG_FRACTION = 0.2f
    const val SLEEPY_AUTO_IDLE_DELAY_MS = 28_000L
    const val BLINK_MIN_INTERVAL_MS = 3_200L
    const val BLINK_MAX_INTERVAL_MS = 6_500L
    const val BLINK_HOLD_DURATION_MS = 140L
    const val DOUBLE_BLINK_GAP_MS = 160L
    const val DOUBLE_BLINK_CHANCE = 0.15f
    const val GREET_SETTLE_DELAY_MS = 120L
    const val BREATHING_MIN_SCALE = 1.00f
    const val BREATHING_MAX_SCALE = 1.015f
    const val BREATHING_HALF_CYCLE_MS = 1_400
    const val SLEEPY_BREATHING_HALF_CYCLE_MS = 1_900
    const val HAPPY_PULSE_DURATION_MS = 460L
}

/**
 * Lightweight Compose Catbird mascot powered by the 7 Blender-rendered 3D WebP sprites
 * (`bird_companion_{rest,blink,curious,thinking,sleepy,happy,chirp}`) and Material 3 Expressive
 * springs, with zero real-time 3D GPU shader cost.
 */
@SuppressLint("ModifierParameter")
@Composable
fun CatbirdBirdCompanion(
    size: Dp = 72.dp,
    role: BirdRole = BirdRole.COMPANION,
    mood: BirdMood = BirdMood.NEUTRAL,
    onPoke: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    CatbirdBirdCompanionInternal(
        modifier = modifier,
        size = size,
        role = role,
        mood = mood,
        onPoke = onPoke,
    )
}

@Composable
internal fun CatbirdBirdCompanionInternal(
    modifier: Modifier = Modifier,
    size: Dp = 72.dp,
    role: BirdRole = BirdRole.COMPANION,
    mood: BirdMood = BirdMood.NEUTRAL,
    onPoke: (() -> Unit)? = null,
    sleepyDelayMs: Long = BirdCompanionDefaults.SLEEPY_AUTO_IDLE_DELAY_MS,
    nowMsProvider: () -> Long = { SystemClock.elapsedRealtime() },
    onPoseChanged: ((BirdSpritePose) -> Unit)? = null,
    onEscalatedDoubleHop: (() -> Unit)? = null,
    onRecomposed: (() -> Unit)? = null,
) {
    onRecomposed?.let { SideEffect(it) }
    val context = LocalContext.current
    val density = LocalDensity.current
    val reduceMotion = rememberEffectiveBirdReduceMotion()
    val scope = rememberCoroutineScope()
    val motionState = remember { BirdCompanionMotionState() }
    motionState.motionSpecs = rememberBirdMotionSpecs(reduceMotion)
    val spriteDrawables = rememberResolvedBirdSprites(context)

    val stageSize = size * BirdCompanionDefaults.STAGE_SCALE
    val sizePx = with(density) { size.toPx() }
    val loadingDescription = stringResource(R.string.bird_companion_loading_description)

    BirdCompanionLifecycleEffects(motionState, role, mood, reduceMotion, sizePx, sleepyDelayMs)

    val effectiveSleepy = !reduceMotion && (mood == BirdMood.SLEEPY || motionState.isAutoSleepy)
    // Animated values stay State holders and are read only inside graphicsLayer below, so idle
    // breathing / posture springs update the layer without recomposing this subtree each frame.
    val breathingScale = rememberBirdBreathingScale(reduceMotion, effectiveSleepy)
    val posture =
        rememberBirdPostureTransforms(
            BirdPostureTarget.forState(reduceMotion, mood, motionState.isPetting, motionState.petLeanFraction, effectiveSleepy),
            mood == BirdMood.THINKING,
        )
    val gestureCallbacks =
        rememberBirdGestureCallbacks(motionState, scope, sizePx, nowMsProvider, onPoke, onEscalatedDoubleHop)

    val activePose =
        resolveBirdSpritePose(
            reduceMotion = reduceMotion,
            mood = mood,
            isChirping = motionState.isChirping,
            isPetting = motionState.isPetting,
            isHappyPulse = motionState.isHappyPulse,
            isBlinking = motionState.isBlinking,
            isAutoSleepy = motionState.isAutoSleepy,
        )
    LaunchedEffect(activePose) { onPoseChanged?.invoke(activePose) }

    val resolvedDrawableRes =
        spriteDrawables.drawableResFor(activePose).takeIf { it != 0 }
            ?: spriteDrawables.rest.takeIf { it != 0 }
    val imagePadding = if (resolvedDrawableRes == null) size * BirdCompanionDefaults.OVERHANG_FRACTION else 0.dp
    val drawableToDraw = resolvedDrawableRes ?: R.drawable.entry_perched_catbird

    Box(
        modifier =
            modifier
                .size(stageSize)
                .attachBirdCompanionGestures(
                    reduceMotion = reduceMotion,
                    sizePx = sizePx,
                    motionState = motionState,
                    callbacks = gestureCallbacks,
                ),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(id = drawableToDraw),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(imagePadding)
                    .clearAndSetSemantics {
                        if (role == BirdRole.LOADING) {
                            contentDescription = loadingDescription
                        }
                    }.graphicsLayer {
                        clip = false
                        translationY = if (reduceMotion) 0f else motionState.hopOffsetY.value
                        scaleX =
                            if (reduceMotion) 1f else breathingScale.value * posture.scaleX.value * motionState.impulseScaleX.value
                        scaleY =
                            if (reduceMotion) 1f else breathingScale.value * posture.scaleY.value * motionState.impulseScaleY.value
                        rotationZ = if (reduceMotion) 0f else posture.tiltDeg.value + motionState.impulseRotationZ.value
                    },
        )
    }
}

@Composable
private fun rememberEffectiveBirdReduceMotion(): Boolean =
    LocalReduceMotionOverride.current
        ?: (LocalAccessibilityPreferences.current.reduceMotion || rememberReduceMotionEnabled())

@Composable
private fun rememberBirdMotionSpecs(reduceMotion: Boolean): BirdCompanionMotionSpecs {
    val fastSpatial = CatbirdMotion.spatialFast<Float>()
    val defaultSpatial = CatbirdMotion.spatialDefault<Float>()
    return remember(fastSpatial, defaultSpatial, reduceMotion) {
        if (reduceMotion) {
            BirdCompanionMotionSpecs.Reduced
        } else {
            BirdCompanionMotionSpecs(fastSpatial = fastSpatial, defaultSpatial = defaultSpatial)
        }
    }
}

@Composable
private fun rememberResolvedBirdSprites(context: Context): BirdSpriteDrawables {
    val bound = LocalBirdSpriteDrawables.current
    return remember(bound, context) {
        if (bound.hasAnySprite()) bound else BirdSpriteDrawables.resolveFromResources(context)
    }
}

@Composable
private fun rememberBirdGestureCallbacks(
    motionState: BirdCompanionMotionState,
    scope: CoroutineScope,
    sizePx: Float,
    nowMsProvider: () -> Long,
    onPoke: (() -> Unit)?,
    onEscalatedDoubleHop: (() -> Unit)?,
): BirdGestureCallbacks {
    val view = LocalView.current
    val hapticsDisabled = LocalAccessibilityPreferences.current.hapticsDisabled
    val hapticHelper = rememberHapticFeedbackController(hapticsDisabled = hapticsDisabled)
    val feedback = rememberCatbirdFeedback()

    val currentOnPoke by rememberUpdatedState(onPoke)
    val currentOnEscalated by rememberUpdatedState(onEscalatedDoubleHop)
    val currentFeedback by rememberUpdatedState(feedback)
    val currentHapticsDisabled by rememberUpdatedState(hapticsDisabled)
    val currentHapticHelper by rememberUpdatedState(hapticHelper)
    val currentView by rememberUpdatedState(view)
    val currentNowMs by rememberUpdatedState(nowMsProvider)

    // Memoized: rebuilt only when the captured motion state, scope or size change; everything
    // else is read through rememberUpdatedState at call time.
    return remember(motionState, scope, sizePx) {
        BirdGestureCallbacks(
            onPoke = {
                BirdGestureHandler.performPoke(
                    motionState = motionState,
                    scope = scope,
                    sizePx = sizePx,
                    nowMs = currentNowMs(),
                    feedback = currentFeedback,
                    hapticView = if (currentHapticsDisabled) null else currentView,
                    hapticHelper = currentHapticHelper,
                    onEscalated = currentOnEscalated,
                    onPoke = currentOnPoke,
                )
            },
            onWake = { motionState.noteTouchAndWake(scope) },
            onPurr = {
                currentFeedback.performPetPurr(
                    view = if (currentHapticsDisabled) null else currentView,
                    hapticHelper = currentHapticHelper,
                )
            },
            onPetReleasePeep = {
                motionState.interactionCounter += 1
                val sound =
                    currentFeedback.play(
                        moment = FeedbackMoment.BIRD_POKE,
                        view = if (currentHapticsDisabled) null else currentView,
                        hapticHelper = currentHapticHelper,
                    )
                motionState.flashChirp(scope, sound?.chirpDurationMs ?: BirdSound.DEFAULT_CHIRP_DURATION_MS)
            },
            nowMs = { currentNowMs() },
        )
    }
}

@Composable
private fun BirdCompanionLifecycleEffects(
    motionState: BirdCompanionMotionState,
    role: BirdRole,
    mood: BirdMood,
    reduceMotion: Boolean,
    sizePx: Float,
    sleepyDelayMs: Long,
) {
    LaunchedEffect(reduceMotion) {
        if (reduceMotion) motionState.resetForReduceMotion()
    }

    LaunchedEffect(role, reduceMotion) {
        if (role == BirdRole.COMPANION && !reduceMotion) {
            delay(BirdCompanionDefaults.GREET_SETTLE_DELAY_MS)
            BirdSpringChoreography.runSilentGreetHop(sizePx, motionState)
        }
    }

    LaunchedEffect(reduceMotion) {
        if (!reduceMotion) BirdSpringChoreography.runOrganicBlinkLoop(motionState)
    }

    LaunchedEffect(role, mood, reduceMotion, motionState.interactionCounter) {
        if (role != BirdRole.COMPANION || mood != BirdMood.NEUTRAL || reduceMotion) {
            motionState.isAutoSleepy = false
            return@LaunchedEffect
        }
        motionState.isAutoSleepy = false
        delay(sleepyDelayMs)
        if (!motionState.isPetting && !motionState.isChirping) {
            motionState.isAutoSleepy = true
        }
    }
}

@Composable
private fun rememberBirdBreathingScale(
    reduceMotion: Boolean,
    effectiveSleepy: Boolean,
): State<Float> {
    if (reduceMotion) return remember { mutableFloatStateOf(1.0f) }
    val infiniteTransition = rememberInfiniteTransition(label = "bird_breathing")
    val halfCycle =
        if (effectiveSleepy) {
            BirdCompanionDefaults.SLEEPY_BREATHING_HALF_CYCLE_MS
        } else {
            BirdCompanionDefaults.BREATHING_HALF_CYCLE_MS
        }
    return infiniteTransition.animateFloat(
        initialValue = BirdCompanionDefaults.BREATHING_MIN_SCALE,
        targetValue = BirdCompanionDefaults.BREATHING_MAX_SCALE,
        animationSpec = CatbirdMotionSpecs.ambientPulse(durationMillis = halfCycle),
        label = "bird_breathing_scale",
    )
}

/** Posture spring values as State holders; read them in a draw/layer lambda, not in composition. */
@Stable
private class BirdPostureStates(
    val tiltDeg: State<Float>,
    val scaleX: State<Float>,
    val scaleY: State<Float>,
)

@Composable
private fun rememberBirdPostureTransforms(
    target: BirdPostureTarget,
    useSlowTiltSpring: Boolean,
): BirdPostureStates {
    val tilt =
        animateFloatAsState(
            targetValue = target.tiltDeg,
            animationSpec = if (useSlowTiltSpring) CatbirdMotion.spatialSlow() else CatbirdMotion.spatialDefault(),
            label = "bird_ambient_tilt",
        )
    val scaleX =
        animateFloatAsState(
            targetValue = target.scaleX,
            animationSpec = CatbirdMotion.spatialDefault(),
            label = "bird_posture_scale_x",
        )
    val scaleY =
        animateFloatAsState(
            targetValue = target.scaleY,
            animationSpec = CatbirdMotion.spatialDefault(),
            label = "bird_posture_scale_y",
        )
    return remember(tilt, scaleX, scaleY) { BirdPostureStates(tilt, scaleX, scaleY) }
}
