package blue.catbird.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Shape definitions for Catbird following Material3 design guidelines.
 *
 * Material3 provides three shape categories:
 * - Small: UI elements like chips, buttons, small cards
 * - Medium: Cards, dialogs, larger interactive elements
 * - Large: Bottom sheets, navigation drawers, large containers
 *
 * Catbird uses moderately rounded corners for a modern, friendly appearance
 * that aligns with the Bluesky aesthetic.
 */
val CatbirdShapes = Shapes(
    // Small shapes for compact elements
    extraSmall = RoundedCornerShape(4.dp),   // Tags, small chips
    small = RoundedCornerShape(8.dp),        // Buttons, small cards

    // Medium shapes for standard elements
    medium = RoundedCornerShape(12.dp),      // Cards, dialogs, message bubbles

    // Large shapes for prominent elements
    large = RoundedCornerShape(16.dp),       // Large cards, image containers
    extraLarge = RoundedCornerShape(24.dp)   // Bottom sheets, large containers
)

/**
 * Custom shapes for specific use cases in Catbird.
 */
object CatbirdCustomShapes {
    /**
     * Message bubble shapes for chat interface.
     * Different corner radii for sent vs received messages.
     */
    val MessageBubbleSent = RoundedCornerShape(
        topStart = 16.dp,
        topEnd = 4.dp,
        bottomStart = 16.dp,
        bottomEnd = 16.dp
    )

    val MessageBubbleReceived = RoundedCornerShape(
        topStart = 4.dp,
        topEnd = 16.dp,
        bottomStart = 16.dp,
        bottomEnd = 16.dp
    )

    /**
     * Avatar shape - fully rounded circle
     */
    val Avatar = RoundedCornerShape(50)

    /**
     * Profile image shape - slightly rounded
     */
    val ProfileImage = RoundedCornerShape(8.dp)

    /**
     * Bottom sheet shape - rounded top corners only
     */
    val BottomSheet = RoundedCornerShape(
        topStart = 24.dp,
        topEnd = 24.dp,
        bottomStart = 0.dp,
        bottomEnd = 0.dp
    )

    /**
     * Dialog shape - evenly rounded
     */
    val Dialog = RoundedCornerShape(24.dp)

    /**
     * Input field shape
     */
    val InputField = RoundedCornerShape(12.dp)
}
