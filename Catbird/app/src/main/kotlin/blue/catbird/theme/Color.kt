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
// inline links, @mentions, hashtags.
enum class AccentColor(
    val seed: Color,
    val dark: Color,
    val text: Color,
    val textDark: Color,
) {
    Catbird (BrandConstants.CatbirdAccentLight,  BrandConstants.CatbirdAccentDark,
             BrandConstants.CatbirdAccentText,   BrandConstants.CatbirdAccentTextDark),
    Twilight(BrandConstants.TwilightAccentLight, BrandConstants.TwilightAccentDark,
             BrandConstants.TwilightAccentText,  BrandConstants.TwilightAccentTextDark),
    Lavender(BrandConstants.LavenderAccentLight, BrandConstants.LavenderAccentDark,
             BrandConstants.LavenderAccentText,  BrandConstants.LavenderAccentTextDark),
    Sunrise (BrandConstants.SunriseAccentLight,  BrandConstants.SunriseAccentDark,
             BrandConstants.SunriseAccentText,   BrandConstants.SunriseAccentTextDark),
    Aurora  (BrandConstants.AuroraAccentLight,   BrandConstants.AuroraAccentDark,
             BrandConstants.AuroraAccentText,    BrandConstants.AuroraAccentTextDark),
    Dusk    (BrandConstants.DuskAccentLight,     BrandConstants.DuskAccentDark,
             BrandConstants.DuskAccentText,      BrandConstants.DuskAccentTextDark),
    Midnight(BrandConstants.MidnightAccentLight, BrandConstants.MidnightAccentDark,
             BrandConstants.MidnightAccentText,  BrandConstants.MidnightAccentTextDark),
}

enum class DarkThemeMode {
    Dim,       // Surface: #1d1f26, Background: #111318
    TrueBlack, // Surface: #0a0a0a, Background: #000000
}

// Dim dark surfaces
val DimSurface = Color(0xFF1D1F26)
val DimBackground = Color(0xFF111318)
val DimSurfaceContainer = Color(0xFF23252D)
val DimSurfaceContainerHigh = Color(0xFF2A2D36)

// True black surfaces
val TrueBlackSurface = Color(0xFF0A0A0A)
val TrueBlackBackground = Color(0xFF000000)
val TrueBlackSurfaceContainer = Color(0xFF121212)
val TrueBlackSurfaceContainerHigh = Color(0xFF1A1A1A)

// Chat bubble colors — sent-message bubble uses the brand primary from
// the generated BrandConstants. See Catbird.pkl for the source of truth.
val SentBubble: Color = BrandConstants.CatbirdAccentLight
val ReceivedBubbleDim = Color(0xFF2A2D36)
val ReceivedBubbleTrueBlack = Color(0xFF1A1A1A)
