package blue.catbird.feature.chat.components

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import blue.catbird.data.chat.TypingIndicatorManager
import blue.catbird.data.chat.TypingIndicatorState
import blue.catbird.theme.CatbirdDurations
import blue.catbird.theme.CatbirdMotionSpecs
import blue.catbird.theme.LocalAccessibilityPreferences

@Composable
fun TypingIndicatorBubble(
    typingState: TypingIndicatorState,
    modifier: Modifier = Modifier,
) {
    if (typingState is TypingIndicatorState.None) return

    val label =
        remember(typingState) {
            TypingIndicatorManager.formatTypingText(typingState)
        }
    if (label.isBlank()) return

    Row(
        modifier = modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ThreeDotPulsingAnimation()
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun ThreeDotPulsingAnimation() {
    val reduceMotion = LocalAccessibilityPreferences.current.reduceMotion
    val alphas =
        if (reduceMotion) {
            Triple(0.45f, 0.70f, 0.95f)
        } else {
            val infiniteTransition = rememberInfiniteTransition(label = "dots")
            val alpha1 by infiniteTransition.animateFloat(
                initialValue = 0.2f,
                targetValue = 1f,
                animationSpec = CatbirdMotionSpecs.ambientPulse(durationMillis = CatbirdDurations.TYPING_PULSE),
                label = "dot1",
            )
            val alpha2 by infiniteTransition.animateFloat(
                initialValue = 0.2f,
                targetValue = 1f,
                animationSpec =
                    CatbirdMotionSpecs.ambientPulse(
                        durationMillis = CatbirdDurations.TYPING_PULSE,
                        delayMillis = CatbirdDurations.TYPING_STAGGER,
                    ),
                label = "dot2",
            )
            val alpha3 by infiniteTransition.animateFloat(
                initialValue = 0.2f,
                targetValue = 1f,
                animationSpec =
                    CatbirdMotionSpecs.ambientPulse(
                        durationMillis = CatbirdDurations.TYPING_PULSE,
                        delayMillis = CatbirdDurations.TYPING_STAGGER * 2,
                    ),
                label = "dot3",
            )
            Triple(alpha1, alpha2, alpha3)
        }

    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Box(modifier = Modifier.size(5.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = alphas.first)))
        Box(modifier = Modifier.size(5.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = alphas.second)))
        Box(modifier = Modifier.size(5.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = alphas.third)))
    }
}
