package blue.catbird.theme

import androidx.compose.ui.graphics.Color
import blue.catbird.brand.BrandConstants

// Accent seed colors. Values come from the auto-generated BrandConstants
// object (emitted by the postProcessBrandTokens Gradle task from
// docs/brand/tokens/Catbird.pkl). Modifying this file should never be
// required when token values change — regenerate and the Color literals
// below update automatically.
//
// `seed` and `dark` are chrome/fill colors (AA-large). `text` and
// `textDark` are the AA-normal text-safe derivations — use those for
// inline links, @mentions, hashtags. `gradientPartner` is the lighter
// 135° brand gradient stop (`seed` -> `gradientPartner`).
enum class AccentColor(
    val seed: Color,
    val dark: Color,
    val text: Color,
    val textDark: Color,
    val gradientPartner: Color,
    val onAccentLight: Color,
    val onAccentDark: Color,
) {
    Catbird(
        seed = BrandConstants.CatbirdAccentLight,
        dark = BrandConstants.CatbirdAccentDark,
        text = BrandConstants.CatbirdAccentText,
        textDark = BrandConstants.CatbirdAccentTextDark,
        gradientPartner = BrandConstants.CatbirdGradientPartner,
        onAccentLight = BrandConstants.CatbirdOnAccentLight,
        onAccentDark = BrandConstants.CatbirdOnAccentDark,
    ),
    Twilight(
        seed = BrandConstants.TwilightAccentLight,
        dark = BrandConstants.TwilightAccentDark,
        text = BrandConstants.TwilightAccentText,
        textDark = BrandConstants.TwilightAccentTextDark,
        gradientPartner = BrandConstants.TwilightGradientPartner,
        onAccentLight = BrandConstants.TwilightOnAccentLight,
        onAccentDark = BrandConstants.TwilightOnAccentDark,
    ),
    Lavender(
        seed = BrandConstants.LavenderAccentLight,
        dark = BrandConstants.LavenderAccentDark,
        text = BrandConstants.LavenderAccentText,
        textDark = BrandConstants.LavenderAccentTextDark,
        gradientPartner = BrandConstants.LavenderGradientPartner,
        onAccentLight = BrandConstants.LavenderOnAccentLight,
        onAccentDark = BrandConstants.LavenderOnAccentDark,
    ),
    Sunrise(
        seed = BrandConstants.SunriseAccentLight,
        dark = BrandConstants.SunriseAccentDark,
        text = BrandConstants.SunriseAccentText,
        textDark = BrandConstants.SunriseAccentTextDark,
        gradientPartner = BrandConstants.SunriseGradientPartner,
        onAccentLight = BrandConstants.SunriseOnAccentLight,
        onAccentDark = BrandConstants.SunriseOnAccentDark,
    ),
    Aurora(
        seed = BrandConstants.AuroraAccentLight,
        dark = BrandConstants.AuroraAccentDark,
        text = BrandConstants.AuroraAccentText,
        textDark = BrandConstants.AuroraAccentTextDark,
        gradientPartner = BrandConstants.AuroraGradientPartner,
        onAccentLight = BrandConstants.AuroraOnAccentLight,
        onAccentDark = BrandConstants.AuroraOnAccentDark,
    ),
    Dusk(
        seed = BrandConstants.DuskAccentLight,
        dark = BrandConstants.DuskAccentDark,
        text = BrandConstants.DuskAccentText,
        textDark = BrandConstants.DuskAccentTextDark,
        gradientPartner = BrandConstants.DuskGradientPartner,
        onAccentLight = BrandConstants.DuskOnAccentLight,
        onAccentDark = BrandConstants.DuskOnAccentDark,
    ),
    Midnight(
        seed = BrandConstants.MidnightAccentLight,
        dark = BrandConstants.MidnightAccentDark,
        text = BrandConstants.MidnightAccentText,
        textDark = BrandConstants.MidnightAccentTextDark,
        gradientPartner = BrandConstants.MidnightGradientPartner,
        onAccentLight = BrandConstants.MidnightOnAccentLight,
        onAccentDark = BrandConstants.MidnightOnAccentDark,
    ),
    ;

    companion object {
        fun fromTokenKey(tokenKey: String): AccentColor =
            when (tokenKey.trim().lowercase()) {
                "catbird", "blue" -> Catbird
                "twilight", "indigo" -> Twilight
                "lavender", "purple" -> Lavender
                "sunrise", "orange" -> Sunrise
                "aurora", "teal" -> Aurora
                "dusk", "pink" -> Dusk
                "midnight" -> Midnight
                else -> Catbird
            }
    }
}

enum class DarkThemeMode {
    Dim, // Background: #111318 -> Surface: #1D1F26 -> Container: #23252D -> High: #2A2D36
    TrueBlack, // Background: #000000 -> Surface: #0A0A0A -> Container: #121212 -> High: #1A1A1A
}

// Light surfaces & content (Color.pkl v0.2.1)
val LightSurface = BrandConstants.LightElevated
val LightBackground = BrandConstants.LightCanvas
val LightSurfaceContainerLowest = BrandConstants.LightCanvas
val LightSurfaceContainerLow = Color(0xFFF7F7F9)
val LightSurfaceContainer = BrandConstants.LightCard
val LightSurfaceContainerHigh = Color(0xFFECECF0)
val LightSurfaceContainerHighest = Color(0xFFE5E5EB)
val LightOnSurface = BrandConstants.LightOnSurface
val LightOnSurfaceVariant = BrandConstants.LightOnSurfaceVariant
val LightOutline = BrandConstants.BorderLightProminent
val LightOutlineVariant = BrandConstants.BorderLightSubtle

// Dim dark surfaces & content (Color.pkl v0.2.1)
val DimSurface = BrandConstants.DimSurface
val DimBackground = BrandConstants.DimBackground
val DimSurfaceContainerLowest = BrandConstants.DimBackground
val DimSurfaceContainerLow = BrandConstants.DimSurface
val DimSurfaceContainer = BrandConstants.DimSurfaceContainer
val DimSurfaceContainerHigh = BrandConstants.DimSurfaceContainerHigh
val DimSurfaceContainerHighest = Color(0xFF323540)
val DimOnSurface = BrandConstants.DimOnSurface
val DimOnSurfaceVariant = BrandConstants.DimOnSurfaceVariant
val DimOutline = BrandConstants.BorderDimProminent
val DimOutlineVariant = BrandConstants.BorderDimSubtle

// True black surfaces & content (Color.pkl v0.2.1)
val TrueBlackSurface = BrandConstants.TrueBlackSurface
val TrueBlackBackground = BrandConstants.TrueBlackBackground
val TrueBlackSurfaceContainerLowest = BrandConstants.TrueBlackBackground
val TrueBlackSurfaceContainerLow = BrandConstants.TrueBlackSurface
val TrueBlackSurfaceContainer = BrandConstants.TrueBlackSurfaceContainer
val TrueBlackSurfaceContainerHigh = BrandConstants.TrueBlackSurfaceContainerHigh
val TrueBlackSurfaceContainerHighest = Color(0xFF222222)
val TrueBlackOnSurface = BrandConstants.TrueBlackOnSurface
val TrueBlackOnSurfaceVariant = BrandConstants.TrueBlackOnSurfaceVariant
val TrueBlackOutline = BrandConstants.BorderTrueBlackProminent
val TrueBlackOutlineVariant = BrandConstants.BorderTrueBlackSubtle

// Chat bubble colors — sent-message bubble uses the brand primary / 135° gradient
// from CatbirdGradients. Received bubbles map to surface container steps per mode.
val SentBubble: Color = BrandConstants.CatbirdAccentLight
val ReceivedBubbleLight = Color(0xFFE9E9EB)
val ReceivedBubbleDim = BrandConstants.DimSurfaceContainerHigh
val ReceivedBubbleTrueBlack = BrandConstants.TrueBlackSurfaceContainerHigh
