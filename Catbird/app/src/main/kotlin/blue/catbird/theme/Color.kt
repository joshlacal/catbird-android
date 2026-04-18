package blue.catbird.theme

import androidx.compose.ui.graphics.Color

// Accent seed colors (for manual override, bypassing dynamic color).
// Values mirror docs/brand/tokens/Color.pkl (the Pkl-generated types under
// blue.catbird.brand are the authoritative source; these literals are here
// because the `seed` property is consumed by static Compose initializers
// that can't yet load from AssetManager. See blue.catbird.brand.Brand for
// the runtime-loaded typed access pattern.)
enum class AccentColor(val seed: Color) {
    Catbird(Color(0xFF143F9C)),   // renamed from Bluesky; brand primary
    Twilight(Color(0xFF5856D6)),
    Lavender(Color(0xFF9B72CF)),
    Sunrise(Color(0xFFFF955E)),
    Aurora(Color(0xFF30B0AE)),
    Dusk(Color(0xFFD66091)),
    Midnight(Color(0xFF3154A5)),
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

// Chat bubble colors
val SentBubble = Color(0xFF143F9C)  // Catbird brand primary
val ReceivedBubbleDim = Color(0xFF2A2D36)
val ReceivedBubbleTrueBlack = Color(0xFF1A1A1A)
