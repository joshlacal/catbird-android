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
    val onAccentLight: Color,
    val onAccentDark: Color,
) {
    Catbird (BrandConstants.CatbirdAccentLight,  BrandConstants.CatbirdAccentDark,
             BrandConstants.CatbirdAccentText,   BrandConstants.CatbirdAccentTextDark,
             BrandConstants.CatbirdOnAccentLight, BrandConstants.CatbirdOnAccentDark),
    Twilight(BrandConstants.TwilightAccentLight, BrandConstants.TwilightAccentDark,
             BrandConstants.TwilightAccentText,  BrandConstants.TwilightAccentTextDark,
             BrandConstants.TwilightOnAccentLight, BrandConstants.TwilightOnAccentDark),
    Lavender(BrandConstants.LavenderAccentLight, BrandConstants.LavenderAccentDark,
             BrandConstants.LavenderAccentText,  BrandConstants.LavenderAccentTextDark,
             BrandConstants.LavenderOnAccentLight, BrandConstants.LavenderOnAccentDark),
    Sunrise (BrandConstants.SunriseAccentLight,  BrandConstants.SunriseAccentDark,
             BrandConstants.SunriseAccentText,   BrandConstants.SunriseAccentTextDark,
             BrandConstants.SunriseOnAccentLight, BrandConstants.SunriseOnAccentDark),
    Aurora  (BrandConstants.AuroraAccentLight,   BrandConstants.AuroraAccentDark,
             BrandConstants.AuroraAccentText,    BrandConstants.AuroraAccentTextDark,
             BrandConstants.AuroraOnAccentLight, BrandConstants.AuroraOnAccentDark),
    Dusk    (BrandConstants.DuskAccentLight,     BrandConstants.DuskAccentDark,
             BrandConstants.DuskAccentText,      BrandConstants.DuskAccentTextDark,
             BrandConstants.DuskOnAccentLight,   BrandConstants.DuskOnAccentDark),
    Midnight(BrandConstants.MidnightAccentLight, BrandConstants.MidnightAccentDark,
             BrandConstants.MidnightAccentText,  BrandConstants.MidnightAccentTextDark,
             BrandConstants.MidnightOnAccentLight, BrandConstants.MidnightOnAccentDark);

    companion object {
        fun fromTokenKey(tokenKey: String): AccentColor = when (tokenKey.trim().lowercase()) {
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
    Dim,       // Surface: #1d1f26, Background: #111318
    TrueBlack, // Surface: #0a0a0a, Background: #000000
}

// Light surfaces & content
val LightSurface = Color(0xFFFFFFFF)
val LightBackground = Color(0xFFFFFFFF)
val LightSurfaceContainerLowest = Color(0xFFFFFFFF)
val LightSurfaceContainerLow = Color(0xFFF7F7F9)
val LightSurfaceContainer = Color(0xFFF2F2F5)
val LightSurfaceContainerHigh = Color(0xFFECECF0)
val LightSurfaceContainerHighest = Color(0xFFE5E5EB)
val LightOnSurface = Color(0xFF111318)
val LightOnSurfaceVariant = Color(0xFF5E616C)
val LightOutline = Color(0xFF8E9099)
val LightOutlineVariant = Color(0xFFC4C6D0)

// Dim dark surfaces & content
val DimSurface = Color(0xFF1D1F26)
val DimBackground = Color(0xFF111318)
val DimSurfaceContainerLowest = Color(0xFF111318)
val DimSurfaceContainerLow = Color(0xFF1D1F26)
val DimSurfaceContainer = Color(0xFF23252D)
val DimSurfaceContainerHigh = Color(0xFF2A2D36)
val DimSurfaceContainerHighest = Color(0xFF323540)
val DimOnSurface = Color(0xFFE6E6EC)
val DimOnSurfaceVariant = Color(0xFFA8A8B0)
val DimOutline = Color(0xFF3F4350)
val DimOutlineVariant = Color(0xFF2A2D36)

// True black surfaces & content
val TrueBlackSurface = Color(0xFF0A0A0A)
val TrueBlackBackground = Color(0xFF000000)
val TrueBlackSurfaceContainerLowest = Color(0xFF000000)
val TrueBlackSurfaceContainerLow = Color(0xFF0A0A0A)
val TrueBlackSurfaceContainer = Color(0xFF121212)
val TrueBlackSurfaceContainerHigh = Color(0xFF1A1A1A)
val TrueBlackSurfaceContainerHighest = Color(0xFF222222)
val TrueBlackOnSurface = Color(0xFFF5F5F7)
val TrueBlackOnSurfaceVariant = Color(0xFF8E8E93)
val TrueBlackOutline = Color(0xFF2A2A2A)
val TrueBlackOutlineVariant = Color(0xFF1A1A1A)

// Chat bubble colors — sent-message bubble uses the brand primary from
// the generated BrandConstants. See Catbird.pkl for the source of truth.
val SentBubble: Color = BrandConstants.CatbirdAccentLight
val ReceivedBubbleDim = Color(0xFF2A2D36)
val ReceivedBubbleTrueBlack = Color(0xFF1A1A1A)

