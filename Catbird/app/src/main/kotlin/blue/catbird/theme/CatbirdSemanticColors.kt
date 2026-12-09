package blue.catbird.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import blue.catbird.brand.BrandConstants

/**
 * Mode-aware semantic and social-engagement colors meeting WCAG 2.1 AA (>= 4.5:1)
 * contrast on both light surfaces (`#FFFFFF`, [LightSurfaceContainerLow]) and dark
 * surfaces ([DimSurface], [TrueBlackSurface]).
 */
@Immutable
data class CatbirdSemanticColors(
    val repost: Color,
    val like: Color,
    val warning: Color,
    val danger: Color,
    val success: Color,
    val encryptionShield: Color,
    val encryptionText: Color,
    val feedBadge: Color,
    val hotBadge: Color,
    val brandSuccess: Color = BrandConstants.Success,
    val brandWarning: Color = BrandConstants.Warning,
    val brandDanger: Color = BrandConstants.Danger,
    val brandEncryptionShield: Color = BrandConstants.EncryptionShield,
)

val LightCatbirdSemanticColors =
    CatbirdSemanticColors(
        repost = Color(0xFF157347), // 5.87:1 on #FFFFFF, 5.49:1 on LightSurfaceContainerLow
        like = Color(0xFFC62828), // 5.62:1 on #FFFFFF, 5.25:1 on LightSurfaceContainerLow
        warning = Color(0xFF9A5B00), // 5.43:1 on #FFFFFF, 5.07:1 on LightSurfaceContainerLow
        danger = Color(0xFFC62828), // 5.62:1 on #FFFFFF, 5.25:1 on LightSurfaceContainerLow
        success = Color(0xFF157347), // 5.87:1 on #FFFFFF, 5.49:1 on LightSurfaceContainerLow
        encryptionShield = Color(0xFF157347), // 5.87:1 on #FFFFFF, 5.49:1 on LightSurfaceContainerLow
        encryptionText = Color(0xFF157347), // 5.87:1 on #FFFFFF, 5.49:1 on LightSurfaceContainerLow
        feedBadge = Color(0xFF793AAF), // 6.89:1 on #FFFFFF, 6.44:1 on LightSurfaceContainerLow
        hotBadge = Color(0xFFB83B00), // 5.73:1 on #FFFFFF, 5.36:1 on LightSurfaceContainerLow
    )

val DarkCatbirdSemanticColors =
    CatbirdSemanticColors(
        repost = Color(0xFF4ADE80), // 9.44:1 on DimSurface, 11.36:1 on TrueBlackSurface
        like = Color(0xFFFF6B72), // 5.95:1 on DimSurface, 7.16:1 on TrueBlackSurface
        warning = Color(0xFFFFB340), // 9.23:1 on DimSurface, 11.10:1 on TrueBlackSurface
        danger = Color(0xFFFF6961), // 5.83:1 on DimSurface, 7.02:1 on TrueBlackSurface
        success = BrandConstants.Success, // 7.41:1 on DimSurface, 8.92:1 on TrueBlackSurface
        encryptionShield = BrandConstants.EncryptionShield, // 7.41:1 on DimSurface, 8.92:1 on TrueBlackSurface
        encryptionText = Color(0xFF4ADE80), // 9.44:1 on DimSurface, 11.36:1 on TrueBlackSurface
        feedBadge = BrandConstants.LavenderAccentDark, // 8.55:1 on DimSurface, 10.29:1 on TrueBlackSurface
        hotBadge = Color(0xFFFF8A65), // 7.11:1 on DimSurface, 8.56:1 on TrueBlackSurface
    )

val LocalCatbirdSemanticColors = staticCompositionLocalOf { LightCatbirdSemanticColors }
