package blue.catbird.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Catbird brand colors based on Bluesky's blue theme.
 *
 * Primary color: Bluesky blue — used for primary actions, active states, and branding
 * Secondary color: Complementary blue — used for secondary actions and accents
 * Tertiary color: Purple accent — used for highlights and special features
 */

// ---------------------------------------------------------------------------
// Brand palette
// ---------------------------------------------------------------------------

// Primary Catbird/Bluesky Blue
val CatbirdBlue = Color(0xFF1185FE)
val CatbirdBlueDark = Color(0xFF0A6FE0)
val CatbirdBlueLight = Color(0xFF4DA3FF)

// Secondary Blues
val SecondaryBlue = Color(0xFF0066CC)
val SecondaryBlueDark = Color(0xFF0052A3)
val SecondaryBlueLight = Color(0xFF3385D6)

// Tertiary Purple
val TertiaryPurple = Color(0xFF7856FF)
val TertiaryPurpleDark = Color(0xFF5B3FCC)
val TertiaryPurpleLight = Color(0xFF9B7FFF)

// ---------------------------------------------------------------------------
// Light theme — base surfaces
// ---------------------------------------------------------------------------

val LightBackground = Color(0xFFFCFCFC)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceVariant = Color(0xFFF5F5F5)
val LightOnBackground = Color(0xFF1A1A1A)
val LightOnSurface = Color(0xFF1A1A1A)
val LightOnSurfaceVariant = Color(0xFF666666)

// Light theme — surface container hierarchy (M3 tonal elevation)
val LightSurfaceContainerLowest = Color(0xFFFFFFFF)
val LightSurfaceContainerLow = Color(0xFFF8F8F8)
val LightSurfaceContainer = Color(0xFFF2F2F2)
val LightSurfaceContainerHigh = Color(0xFFECECEC)
val LightSurfaceContainerHighest = Color(0xFFE6E6E6)

// Light theme semantic
val LightOutline = Color(0xFFE0E0E0)
val LightOutlineVariant = Color(0xFFF0F0F0)
val LightError = Color(0xFFD32F2F)
val LightOnError = Color(0xFFFFFFFF)
val LightErrorContainer = Color(0xFFFFEBEE)
val LightOnErrorContainer = Color(0xFFB71C1C)

// ---------------------------------------------------------------------------
// Dark theme — base surfaces
// ---------------------------------------------------------------------------

val DarkBackground = Color(0xFF0F0F0F)
val DarkSurface = Color(0xFF1A1A1A)
val DarkSurfaceVariant = Color(0xFF2A2A2A)
val DarkOnBackground = Color(0xFFE5E5E5)
val DarkOnSurface = Color(0xFFE5E5E5)
val DarkOnSurfaceVariant = Color(0xFF999999)

// Dark theme — surface container hierarchy
val DarkSurfaceContainerLowest = Color(0xFF0A0A0A)
val DarkSurfaceContainerLow = Color(0xFF151515)
val DarkSurfaceContainer = Color(0xFF1E1E1E)
val DarkSurfaceContainerHigh = Color(0xFF282828)
val DarkSurfaceContainerHighest = Color(0xFF333333)

// Dark theme semantic
val DarkOutline = Color(0xFF3A3A3A)
val DarkOutlineVariant = Color(0xFF2A2A2A)
val DarkError = Color(0xFFEF5350)
val DarkOnError = Color(0xFF1A1A1A)
val DarkErrorContainer = Color(0xFF4A1A1A)
val DarkOnErrorContainer = Color(0xFFFFCDD2)

// ---------------------------------------------------------------------------
// Semantic status colors — success / warning / info
// ---------------------------------------------------------------------------

// Success (green)
val SuccessGreen = Color(0xFF4CAF50)
val SuccessGreenDark = Color(0xFF66BB6A)
val SuccessContainer = Color(0xFFE8F5E9)
val SuccessContainerDark = Color(0xFF1B3A1B)
val OnSuccessContainer = Color(0xFF1B5E20)
val OnSuccessContainerDark = Color(0xFFA5D6A7)

// Warning (amber)
val WarningAmber = Color(0xFFFF9800)
val WarningAmberDark = Color(0xFFFFB74D)
val WarningContainer = Color(0xFFFFF3E0)
val WarningContainerDark = Color(0xFF3A2A00)
val OnWarningContainer = Color(0xFFE65100)
val OnWarningContainerDark = Color(0xFFFFCC80)

// Info (blue, distinct from primary)
val InfoBlue = Color(0xFF2196F3)
val InfoBlueDark = Color(0xFF64B5F6)
val InfoContainer = Color(0xFFE3F2FD)
val InfoContainerDark = Color(0xFF0D2744)
val OnInfoContainer = Color(0xFF0D47A1)
val OnInfoContainerDark = Color(0xFF90CAF9)

// ---------------------------------------------------------------------------
// Message-specific colors
// ---------------------------------------------------------------------------

val MessageBubbleSent = Color(0xFF1185FE)
val MessageBubbleSentDark = Color(0xFF0A6FE0)
val MessageBubbleReceived = Color(0xFFE8E8E8)
val MessageBubbleReceivedDark = Color(0xFF2A2A2A)
val MessageTextSent = Color(0xFFFFFFFF)
val MessageTextReceived = Color(0xFF1A1A1A)
val MessageTextReceivedDark = Color(0xFFE5E5E5)

// ---------------------------------------------------------------------------
// Status colors
// ---------------------------------------------------------------------------

val OnlineStatus = Color(0xFF4CAF50)
val AwayStatus = Color(0xFFFFA726)
val OfflineStatus = Color(0xFF999999)

// ---------------------------------------------------------------------------
// Link colors
// ---------------------------------------------------------------------------

val LinkColor = Color(0xFF1185FE)
val LinkColorDark = Color(0xFF4DA3FF)
val LinkVisited = Color(0xFF7856FF)
val LinkVisitedDark = Color(0xFF9B7FFF)

// ---------------------------------------------------------------------------
// Mention / Highlight colors
// ---------------------------------------------------------------------------

val MentionBackground = Color(0xFFE3F2FD)
val MentionBackgroundDark = Color(0xFF1A3A5A)
val MentionText = Color(0xFF0D47A1)
val MentionTextDark = Color(0xFF64B5F6)

// ---------------------------------------------------------------------------
// Divider colors
// ---------------------------------------------------------------------------

val DividerLight = Color(0xFFE0E0E0)
val DividerDark = Color(0xFF3A3A3A)

// ---------------------------------------------------------------------------
// Scrim colors for modals/overlays
// ---------------------------------------------------------------------------

val ScrimLight = Color(0x52000000)
val ScrimDark = Color(0x80000000)

// ---------------------------------------------------------------------------
// Extended (semantic) color scheme — exposed via CatbirdTheme.extendedColors
// ---------------------------------------------------------------------------

/**
 * Extended colors that sit alongside [MaterialTheme.colorScheme].
 *
 * These capture semantic meanings (success, warning, info) and
 * app-specific tokens (message bubbles, links, status indicators)
 * that Material 3 does not provide out of the box.
 */
@Immutable
data class CatbirdExtendedColors(
    // Semantic status
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val info: Color,
    val onInfo: Color,
    val infoContainer: Color,
    val onInfoContainer: Color,

    // Message bubbles
    val messageBubbleSent: Color,
    val messageBubbleReceived: Color,
    val messageTextSent: Color,
    val messageTextReceived: Color,

    // Online presence
    val statusOnline: Color,
    val statusAway: Color,
    val statusOffline: Color,

    // Links
    val link: Color,
    val linkVisited: Color,

    // Mentions
    val mentionBackground: Color,
    val mentionText: Color,

    // Divider
    val divider: Color,
)

/** Light-theme extended colors. */
val LightExtendedColors = CatbirdExtendedColors(
    success = SuccessGreen,
    onSuccess = Color.White,
    successContainer = SuccessContainer,
    onSuccessContainer = OnSuccessContainer,
    warning = WarningAmber,
    onWarning = Color.White,
    warningContainer = WarningContainer,
    onWarningContainer = OnWarningContainer,
    info = InfoBlue,
    onInfo = Color.White,
    infoContainer = InfoContainer,
    onInfoContainer = OnInfoContainer,
    messageBubbleSent = MessageBubbleSent,
    messageBubbleReceived = MessageBubbleReceived,
    messageTextSent = MessageTextSent,
    messageTextReceived = MessageTextReceived,
    statusOnline = OnlineStatus,
    statusAway = AwayStatus,
    statusOffline = OfflineStatus,
    link = LinkColor,
    linkVisited = LinkVisited,
    mentionBackground = MentionBackground,
    mentionText = MentionText,
    divider = DividerLight,
)

/** Dark-theme extended colors. */
val DarkExtendedColors = CatbirdExtendedColors(
    success = SuccessGreenDark,
    onSuccess = Color.Black,
    successContainer = SuccessContainerDark,
    onSuccessContainer = OnSuccessContainerDark,
    warning = WarningAmberDark,
    onWarning = Color.Black,
    warningContainer = WarningContainerDark,
    onWarningContainer = OnWarningContainerDark,
    info = InfoBlueDark,
    onInfo = Color.Black,
    infoContainer = InfoContainerDark,
    onInfoContainer = OnInfoContainerDark,
    messageBubbleSent = MessageBubbleSentDark,
    messageBubbleReceived = MessageBubbleReceivedDark,
    messageTextSent = MessageTextSent,
    messageTextReceived = MessageTextReceivedDark,
    statusOnline = OnlineStatus,
    statusAway = AwayStatus,
    statusOffline = OfflineStatus,
    link = LinkColorDark,
    linkVisited = LinkVisitedDark,
    mentionBackground = MentionBackgroundDark,
    mentionText = MentionTextDark,
    divider = DividerDark,
)

/** CompositionLocal providing [CatbirdExtendedColors]. */
val LocalCatbirdColors = staticCompositionLocalOf { LightExtendedColors }
