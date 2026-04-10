package blue.catbird.theme

import androidx.compose.ui.graphics.Color

// Accent seed colors (for manual override, bypassing dynamic color)
enum class AccentColor(val seed: Color) {
    Bluesky(Color(0xFF3B82F6)),
    Twilight(Color(0xFF6366F1)),
    Lavender(Color(0xFFA78BFA)),
    Sunrise(Color(0xFFF97316)),
    Aurora(Color(0xFF14B8A6)),
    Dusk(Color(0xFFEC4899)),
    Midnight(Color(0xFF1E3A5F)),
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
val SentBubble = Color(0xFF3B82F6)
val ReceivedBubbleDim = Color(0xFF2A2D36)
val ReceivedBubbleTrueBlack = Color(0xFF1A1A1A)
