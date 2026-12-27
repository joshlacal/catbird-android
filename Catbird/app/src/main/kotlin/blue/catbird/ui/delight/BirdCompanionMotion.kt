package blue.catbird.ui.delight

import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import blue.catbird.theme.CatbirdMotionSpecs
import blue.catbird.ui.components.HapticFeedbackController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign
import kotlin.random.Random

/** Result of registering a tap in [BirdPokeTracker]. */
internal enum class PokeOutcome {
    SINGLE_POKE,
    ESCALATED_DOUBLE_HOP,
}

/**
 * Tracks rapid poke taps so 3 quick taps within [escalationWindowMs] (1.2s) earn a playful
 * double-hop flutter, followed by a brief cooldown.
 */
internal class BirdPokeTracker(
    private val escalationWindowMs: Long = ESCALATION_WINDOW_MS,
    private val cooldownMs: Long = ESCALATION_COOLDOWN_MS,
) {
    private val recentTapTimes = ArrayDeque<Long>(4)
    private var cooldownUntilMs: Long = Long.MIN_VALUE

    fun registerTap(nowMs: Long): PokeOutcome {
        while (recentTapTimes.isNotEmpty() && nowMs - recentTapTimes.first() > escalationWindowMs) {
            recentTapTimes.removeFirst()
        }
        recentTapTimes.addLast(nowMs)
        return if (recentTapTimes.size >= ESCALATION_TAP_COUNT && nowMs >= cooldownUntilMs) {
            recentTapTimes.clear()
            cooldownUntilMs = nowMs + cooldownMs
            PokeOutcome.ESCALATED_DOUBLE_HOP
        } else {
            PokeOutcome.SINGLE_POKE
        }
    }

    fun reset() {
        recentTapTimes.clear()
        cooldownUntilMs = Long.MIN_VALUE
    }

    companion object {
        const val ESCALATION_TAP_COUNT = 3
        const val ESCALATION_WINDOW_MS = 1_200L
        const val ESCALATION_COOLDOWN_MS = 4_000L
    }
}

internal data class PetMoveResult(
    val isPetting: Boolean,
    val enteredPetting: Boolean,
    val purrPulse: Boolean,
    val leanFraction: Float,
)

internal data class PetReleaseResult(
    val wasPetting: Boolean,
    val shouldReleasePeep: Boolean,
)

/**
 * Classifies gentle horizontal rubs over the top half of the bird into quiet petting discovery,
 * rate-limiting soft haptic purr pulses and requesting a quiet release peep.
 */
internal class BirdPetClassifier(
    private val purrIntervalMs: Long = PURR_INTERVAL_MS,
) {
    private var isPetting = false
    private var cumulativeHorizontalNorm = 0f
    private var reversals = 0
    private var lastHorizontalDirection = 0f
    private var lastPurrAtMs = Long.MIN_VALUE

    fun reset() {
        isPetting = false
        cumulativeHorizontalNorm = 0f
        reversals = 0
        lastHorizontalDirection = 0f
        lastPurrAtMs = Long.MIN_VALUE
    }

    fun onHorizontalDrag(
        x: Float,
        y: Float,
        dx: Float,
        boxSizePx: Float,
        nowMs: Long,
    ): PetMoveResult {
        val inTopHalf = boxSizePx > 0f && y in 0f..(boxSizePx * CROWN_MAX_Y_FRACTION)
        return if (boxSizePx <= 0f || (!inTopHalf && !isPetting)) {
            IDLE_RESULT
        } else {
            evaluateCrownDrag(x = x, dx = dx, boxSizePx = boxSizePx, inTopHalf = inTopHalf, nowMs = nowMs)
        }
    }

    private fun evaluateCrownDrag(
        x: Float,
        dx: Float,
        boxSizePx: Float,
        inTopHalf: Boolean,
        nowMs: Long,
    ): PetMoveResult {
        val dxNorm = dx / boxSizePx
        val absDxNorm = abs(dxNorm)
        recordHorizontalTravel(dxNorm, absDxNorm)

        val entered = shouldEnterPetting(inTopHalf)
        if (entered) {
            isPetting = true
            lastPurrAtMs = nowMs
        }

        val purrPulse = shouldEmitPurr(entered, absDxNorm, nowMs)
        val lean = ((x / boxSizePx) - 0.5f).coerceIn(-0.5f, 0.5f) * 2f
        return PetMoveResult(
            isPetting = isPetting,
            enteredPetting = entered,
            purrPulse = purrPulse,
            leanFraction = if (isPetting) lean else 0f,
        )
    }

    private fun recordHorizontalTravel(
        dxNorm: Float,
        absDxNorm: Float,
    ) {
        if (absDxNorm < MIN_STEP_NORM) return
        cumulativeHorizontalNorm += absDxNorm
        val dir = sign(dxNorm)
        if (lastHorizontalDirection != 0f && dir != lastHorizontalDirection) {
            reversals += 1
        }
        lastHorizontalDirection = dir
    }

    private fun shouldEnterPetting(inTopHalf: Boolean): Boolean {
        val reachedThreshold =
            (reversals >= 1 && cumulativeHorizontalNorm >= REVERSAL_TRAVEL_THRESHOLD) ||
                cumulativeHorizontalNorm >= CONTINUOUS_TRAVEL_THRESHOLD
        return !isPetting && inTopHalf && reachedThreshold
    }

    private fun shouldEmitPurr(
        entered: Boolean,
        absDxNorm: Float,
        nowMs: Long,
    ): Boolean {
        val repeatPurr =
            !entered &&
                isPetting &&
                absDxNorm >= MIN_PURR_STEP_NORM &&
                nowMs - lastPurrAtMs >= purrIntervalMs
        if (repeatPurr) {
            lastPurrAtMs = nowMs
        }
        return entered || repeatPurr
    }

    fun onRelease(): PetReleaseResult {
        val wasPetting = isPetting
        reset()
        return PetReleaseResult(
            wasPetting = wasPetting,
            shouldReleasePeep = wasPetting,
        )
    }

    companion object {
        const val CROWN_MAX_Y_FRACTION = 0.55f
        const val PURR_INTERVAL_MS = 140L
        const val MIN_STEP_NORM = 0.015f
        const val MIN_PURR_STEP_NORM = 0.012f
        const val REVERSAL_TRAVEL_THRESHOLD = 0.22f
        const val CONTINUOUS_TRAVEL_THRESHOLD = 0.45f
        private val IDLE_RESULT =
            PetMoveResult(
                isPetting = false,
                enteredPetting = false,
                purrPulse = false,
                leanFraction = 0f,
            )
    }
}

/** Pure precedence resolver selecting which of the 7 3D sprites should be displayed right now. */
internal fun resolveBirdSpritePose(
    reduceMotion: Boolean,
    mood: BirdMood,
    isChirping: Boolean,
    isPetting: Boolean,
    isHappyPulse: Boolean,
    isBlinking: Boolean,
    isAutoSleepy: Boolean,
): BirdSpritePose =
    when {
        reduceMotion -> BirdSpritePose.REST
        isChirping -> BirdSpritePose.CHIRP
        isPetting || isHappyPulse || mood == BirdMood.HAPPY -> BirdSpritePose.HAPPY
        isBlinking -> BirdSpritePose.BLINK
        mood == BirdMood.SLEEPY || isAutoSleepy -> BirdSpritePose.SLEEPY
        mood == BirdMood.CURIOUS -> BirdSpritePose.CURIOUS
        mood == BirdMood.THINKING -> BirdSpritePose.THINKING
        else -> BirdSpritePose.REST
    }

internal data class BirdPostureTarget(
    val tiltDeg: Float,
    val scaleX: Float,
    val scaleY: Float,
) {
    companion object {
        val Rest = BirdPostureTarget(tiltDeg = 0f, scaleX = 1f, scaleY = 1f)

        fun forState(
            reduceMotion: Boolean,
            mood: BirdMood,
            isPetting: Boolean,
            petLeanFraction: Float,
            effectiveSleepy: Boolean,
        ): BirdPostureTarget =
            when {
                reduceMotion -> Rest
                isPetting -> BirdPostureTarget(tiltDeg = petLeanFraction * 6f, scaleX = 1.05f, scaleY = 0.95f)
                effectiveSleepy -> BirdPostureTarget(tiltDeg = 2.5f, scaleX = 1.03f, scaleY = 0.96f)
                mood == BirdMood.CURIOUS -> BirdPostureTarget(tiltDeg = -6.5f, scaleX = 1f, scaleY = 1f)
                mood == BirdMood.THINKING -> BirdPostureTarget(tiltDeg = 4.5f, scaleX = 1f, scaleY = 1f)
                else -> Rest
            }
    }
}

internal data class BirdGestureCallbacks(
    val onPoke: () -> Unit,
    val onWake: () -> Unit,
    val onPurr: () -> Unit,
    val onPetReleasePeep: () -> Unit,
    val nowMs: () -> Long,
)

@Immutable
internal data class BirdCompanionMotionSpecs(
    val fastSpatial: FiniteAnimationSpec<Float>,
    val defaultSpatial: FiniteAnimationSpec<Float>,
) {
    companion object {
        private val DefaultScheme = MotionScheme.expressive()
        val Default =
            BirdCompanionMotionSpecs(
                fastSpatial = DefaultScheme.fastSpatialSpec(),
                defaultSpatial = DefaultScheme.defaultSpatialSpec(),
            )
        val Reduced =
            BirdCompanionMotionSpecs(
                fastSpatial = snap(),
                defaultSpatial = snap(),
            )
    }
}

@Stable
internal class BirdCompanionMotionState {
    var motionSpecs: BirdCompanionMotionSpecs = BirdCompanionMotionSpecs.Default
    var isBlinking by mutableStateOf(false)
    var isChirping by mutableStateOf(false)
    var isPetting by mutableStateOf(false)
    var isHappyPulse by mutableStateOf(false)
    var isAutoSleepy by mutableStateOf(false)
    var petLeanFraction by mutableFloatStateOf(0f)
    var interactionCounter by mutableIntStateOf(0)

    val hopOffsetY = Animatable(0f)
    val impulseScaleX = Animatable(1f)
    val impulseScaleY = Animatable(1f)
    val impulseRotationZ = Animatable(0f)

    val pokeTracker = BirdPokeTracker()
    val petClassifier = BirdPetClassifier()
    var chirpJob: Job? = null
    var happyPulseJob: Job? = null
    var hopJob: Job? = null
    private var chirpToken = 0L
    private var happyPulseToken = 0L

    fun clearPettingState() {
        petClassifier.reset()
        isPetting = false
        petLeanFraction = 0f
    }

    suspend fun resetForReduceMotion() {
        chirpToken += 1L
        happyPulseToken += 1L
        chirpJob?.cancel()
        happyPulseJob?.cancel()
        hopJob?.cancel()
        isBlinking = false
        isChirping = false
        isHappyPulse = false
        isAutoSleepy = false
        clearPettingState()
        pokeTracker.reset()
        hopOffsetY.snapTo(0f)
        impulseScaleX.snapTo(1f)
        impulseScaleY.snapTo(1f)
        impulseRotationZ.snapTo(0f)
    }

    fun noteTouchAndWake(scope: CoroutineScope) {
        val wasSleeping = isAutoSleepy
        interactionCounter += 1
        if (wasSleeping) {
            isAutoSleepy = false
            scope.launch { BirdSpringChoreography.runSilentWakeRuffle(impulseRotationZ, motionSpecs.defaultSpatial) }
        }
    }

    fun flashChirp(
        scope: CoroutineScope,
        durationMs: Long,
    ) {
        val token = ++chirpToken
        chirpJob?.cancel()
        isChirping = true
        chirpJob =
            scope.launch {
                try {
                    delay(durationMs)
                } finally {
                    if (chirpToken == token) {
                        isChirping = false
                    }
                }
            }
    }

    fun triggerPokeAnimation(
        scope: CoroutineScope,
        sizePx: Float,
        escalated: Boolean,
    ) {
        if (escalated) {
            val token = ++happyPulseToken
            happyPulseJob?.cancel()
            isHappyPulse = true
            happyPulseJob =
                scope.launch {
                    try {
                        delay(BirdCompanionDefaults.HAPPY_PULSE_DURATION_MS)
                    } finally {
                        if (happyPulseToken == token) {
                            isHappyPulse = false
                        }
                    }
                }
        }
        hopJob?.cancel()
        hopJob =
            scope.launch {
                if (escalated) {
                    BirdSpringChoreography.runEscalatedDoubleHop(
                        scope = this,
                        sizePx = sizePx,
                        state = this@BirdCompanionMotionState,
                    )
                } else {
                    BirdSpringChoreography.runPokeJiggle(
                        scope = this,
                        sizePx = sizePx,
                        state = this@BirdCompanionMotionState,
                    )
                }
            }
    }
}

internal object BirdSpringChoreography {
    suspend fun runOrganicBlinkLoop(state: BirdCompanionMotionState) {
        while (true) {
            val waitMs =
                Random.nextLong(
                    BirdCompanionDefaults.BLINK_MIN_INTERVAL_MS,
                    BirdCompanionDefaults.BLINK_MAX_INTERVAL_MS + 1L,
                )
            delay(waitMs)
            if (!state.isChirping && !state.isPetting && !state.isHappyPulse) {
                state.isBlinking = true
                delay(BirdCompanionDefaults.BLINK_HOLD_DURATION_MS)
                state.isBlinking = false
                val shouldDoubleBlink =
                    Random.nextFloat() < BirdCompanionDefaults.DOUBLE_BLINK_CHANCE &&
                        !state.isChirping &&
                        !state.isPetting
                if (shouldDoubleBlink) {
                    delay(BirdCompanionDefaults.DOUBLE_BLINK_GAP_MS)
                    state.isBlinking = true
                    delay(BirdCompanionDefaults.BLINK_HOLD_DURATION_MS)
                    state.isBlinking = false
                }
            }
        }
    }

    suspend fun runSilentGreetHop(
        sizePx: Float,
        state: BirdCompanionMotionState,
    ) {
        val specs = state.motionSpecs
        state.hopOffsetY.animateTo(
            targetValue = -sizePx * 0.12f,
            animationSpec = specs.fastSpatial,
        )
        state.hopOffsetY.animateTo(targetValue = 0f, animationSpec = specs.defaultSpatial)
        state.impulseScaleX.snapTo(1.04f)
        state.impulseScaleY.snapTo(0.96f)
        state.impulseScaleX.animateTo(1f, animationSpec = specs.defaultSpatial)
        state.impulseScaleY.animateTo(1f, animationSpec = specs.defaultSpatial)
    }

    suspend fun runSilentWakeRuffle(
        impulseRotationZ: Animatable<Float, *>,
        settleSpec: FiniteAnimationSpec<Float> = BirdCompanionMotionSpecs.Default.defaultSpatial,
    ) {
        impulseRotationZ.animateTo(4.5f, animationSpec = CatbirdMotionSpecs.impulse(durationMillis = 55))
        impulseRotationZ.animateTo(-4.5f, animationSpec = CatbirdMotionSpecs.impulse(durationMillis = 65))
        impulseRotationZ.animateTo(0f, animationSpec = settleSpec)
    }

    suspend fun runPokeJiggle(
        scope: CoroutineScope,
        sizePx: Float,
        state: BirdCompanionMotionState,
    ) {
        val specs = state.motionSpecs
        val squashX = scope.launch { state.impulseScaleX.animateTo(1.12f, animationSpec = CatbirdMotionSpecs.impulse(durationMillis = 55)) }
        val squashY = scope.launch { state.impulseScaleY.animateTo(0.88f, animationSpec = CatbirdMotionSpecs.impulse(durationMillis = 55)) }
        squashX.join()
        squashY.join()

        val riseHop =
            scope.launch {
                state.hopOffsetY.animateTo(
                    targetValue = -sizePx * 0.14f,
                    animationSpec = specs.fastSpatial,
                )
                state.hopOffsetY.animateTo(targetValue = 0f, animationSpec = specs.defaultSpatial)
            }
        val stretchX =
            scope.launch {
                state.impulseScaleX.animateTo(0.94f, animationSpec = CatbirdMotionSpecs.impulse(durationMillis = 70))
                state.impulseScaleX.animateTo(1f, animationSpec = specs.defaultSpatial)
            }
        val stretchY =
            scope.launch {
                state.impulseScaleY.animateTo(1.08f, animationSpec = CatbirdMotionSpecs.impulse(durationMillis = 70))
                state.impulseScaleY.animateTo(1f, animationSpec = specs.defaultSpatial)
            }
        val wiggle =
            scope.launch {
                state.impulseRotationZ.animateTo(5f, animationSpec = CatbirdMotionSpecs.impulse(durationMillis = 65))
                state.impulseRotationZ.animateTo(0f, animationSpec = specs.defaultSpatial)
            }
        riseHop.join()
        stretchX.join()
        stretchY.join()
        wiggle.join()
    }

    suspend fun runEscalatedDoubleHop(
        scope: CoroutineScope,
        sizePx: Float,
        state: BirdCompanionMotionState,
    ) {
        val specs = state.motionSpecs
        val hops =
            scope.launch {
                state.hopOffsetY.animateTo(
                    targetValue = -sizePx * 0.19f,
                    animationSpec = specs.fastSpatial,
                )
                state.hopOffsetY.animateTo(
                    targetValue = 0f,
                    animationSpec = specs.fastSpatial,
                )
                state.hopOffsetY.animateTo(
                    targetValue = -sizePx * 0.13f,
                    animationSpec = specs.fastSpatial,
                )
                state.hopOffsetY.animateTo(targetValue = 0f, animationSpec = specs.defaultSpatial)
            }
        val scaleX =
            scope.launch {
                state.impulseScaleX.animateTo(1.10f, animationSpec = CatbirdMotionSpecs.impulse(durationMillis = 55))
                state.impulseScaleX.animateTo(0.93f, animationSpec = CatbirdMotionSpecs.impulse(durationMillis = 75))
                state.impulseScaleX.animateTo(1.06f, animationSpec = CatbirdMotionSpecs.impulse(durationMillis = 65))
                state.impulseScaleX.animateTo(1f, animationSpec = specs.defaultSpatial)
            }
        val scaleY =
            scope.launch {
                state.impulseScaleY.animateTo(0.90f, animationSpec = CatbirdMotionSpecs.impulse(durationMillis = 55))
                state.impulseScaleY.animateTo(1.09f, animationSpec = CatbirdMotionSpecs.impulse(durationMillis = 75))
                state.impulseScaleY.animateTo(0.95f, animationSpec = CatbirdMotionSpecs.impulse(durationMillis = 65))
                state.impulseScaleY.animateTo(1f, animationSpec = specs.defaultSpatial)
            }
        val roll =
            scope.launch {
                state.impulseRotationZ.animateTo(-10f, animationSpec = CatbirdMotionSpecs.impulse(durationMillis = 85))
                state.impulseRotationZ.animateTo(10f, animationSpec = CatbirdMotionSpecs.impulse(durationMillis = 110))
                state.impulseRotationZ.animateTo(0f, animationSpec = specs.defaultSpatial)
            }
        hops.join()
        scaleX.join()
        scaleY.join()
        roll.join()
    }
}

internal object BirdGestureHandler {
    internal enum class Axis {
        NONE,
        HORIZONTAL_PET,
        VERTICAL_SCROLL,
    }

    @Suppress("LongParameterList")
    fun performPoke(
        motionState: BirdCompanionMotionState,
        scope: CoroutineScope,
        sizePx: Float,
        nowMs: Long,
        feedback: CatbirdFeedback,
        hapticView: View?,
        hapticHelper: HapticFeedbackController,
        onEscalated: (() -> Unit)?,
        onPoke: (() -> Unit)?,
    ) {
        motionState.noteTouchAndWake(scope)
        val escalated = motionState.pokeTracker.registerTap(nowMs) == PokeOutcome.ESCALATED_DOUBLE_HOP
        val chosenSound =
            feedback.play(
                moment = FeedbackMoment.BIRD_POKE,
                view = hapticView,
                hapticHelper = hapticHelper,
                preferredPeep = if (escalated) BirdSound.PEEP_3 else null,
            )
        motionState.flashChirp(scope, chosenSound?.chirpDurationMs ?: BirdSound.DEFAULT_CHIRP_DURATION_MS)
        motionState.triggerPokeAnimation(scope = scope, sizePx = sizePx, escalated = escalated)
        if (escalated) {
            onEscalated?.invoke()
        }
        onPoke?.invoke()
    }

    internal fun handleRelease(
        change: PointerInputChange,
        lockedAxis: Axis,
        motionState: BirdCompanionMotionState,
        callbacks: BirdGestureCallbacks,
    ) {
        val release = motionState.petClassifier.onRelease()
        motionState.isPetting = false
        motionState.petLeanFraction = 0f
        if (!change.changedToUp()) return
        if (release.shouldReleasePeep) {
            callbacks.onPetReleasePeep()
        } else if (lockedAxis == Axis.NONE) {
            change.consume()
            callbacks.onPoke()
        }
    }

    @Suppress("LongParameterList")
    internal fun resolveAxis(
        current: Axis,
        totalDx: Float,
        totalDy: Float,
        touchSlop: Float,
        startedInCrown: Boolean,
        onLockHorizontalPet: () -> Unit,
    ): Axis {
        if (current != Axis.NONE) return current
        val absX = abs(totalDx)
        val absY = abs(totalDy)
        return when {
            absY > touchSlop && absY > absX * 1.2f -> Axis.VERTICAL_SCROLL
            absX > touchSlop && startedInCrown -> {
                onLockHorizontalPet()
                Axis.HORIZONTAL_PET
            }
            absX > touchSlop -> Axis.VERTICAL_SCROLL
            else -> Axis.NONE
        }
    }

    internal fun handleHorizontalPetMove(
        change: PointerInputChange,
        deltaX: Float,
        boxSizePx: Float,
        motionState: BirdCompanionMotionState,
        callbacks: BirdGestureCallbacks,
    ) {
        change.consume()
        val petUpdate =
            motionState.petClassifier.onHorizontalDrag(
                x = change.position.x,
                y = change.position.y,
                dx = deltaX,
                boxSizePx = boxSizePx,
                nowMs = callbacks.nowMs(),
            )
        motionState.isPetting = petUpdate.isPetting
        motionState.petLeanFraction = petUpdate.leanFraction
        if (petUpdate.purrPulse) {
            callbacks.onPurr()
        }
    }
}

internal fun Modifier.attachBirdCompanionGestures(
    reduceMotion: Boolean,
    sizePx: Float,
    motionState: BirdCompanionMotionState,
    callbacks: BirdGestureCallbacks,
): Modifier =
    if (reduceMotion) {
        this
    } else {
        pointerInput(reduceMotion, sizePx) {
            val touchSlop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val boxSizePx =
                    this@pointerInput
                        .size
                        .width
                        .toFloat()
                        .coerceAtLeast(1f)
                val startedInCrown = down.position.y <= boxSizePx * BirdPetClassifier.CROWN_MAX_Y_FRACTION
                var totalDx = 0f
                var totalDy = 0f
                var lockedAxis = BirdGestureHandler.Axis.NONE
                var tracking = true

                try {
                    while (tracking) {
                        val event = awaitPointerEvent()
                        val change: PointerInputChange? = event.changes.firstOrNull { it.id == down.id }
                        if (change == null) {
                            tracking = false
                        } else if (!change.pressed) {
                            BirdGestureHandler.handleRelease(change, lockedAxis, motionState, callbacks)
                            tracking = false
                        } else {
                            val delta = change.positionChange()
                            totalDx += delta.x
                            totalDy += delta.y
                            lockedAxis =
                                BirdGestureHandler.resolveAxis(
                                    lockedAxis,
                                    totalDx,
                                    totalDy,
                                    touchSlop,
                                    startedInCrown,
                                    callbacks.onWake,
                                )
                            if (lockedAxis == BirdGestureHandler.Axis.HORIZONTAL_PET) {
                                BirdGestureHandler.handleHorizontalPetMove(change, delta.x, boxSizePx, motionState, callbacks)
                            }
                        }
                    }
                } finally {
                    motionState.clearPettingState()
                }
            }
        }
    }
