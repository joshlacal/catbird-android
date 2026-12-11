package blue.catbird.feature.profile.invite

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import blue.catbird.R

internal enum class InviteTheme(
    @StringRes val label: Int,
    val startColor: Color,
    val endColor: Color,
    val ink: Color,
) {
    Dawn(R.string.profile_invite_dawn, Color(0xFFFFE0E0), Color(0xFFFAB3B3), Color.Black),
    Sunlight(R.string.profile_invite_sunlight, Color(0xFFFFF2BF), Color(0xFFFFC761), Color.Black),
    Day(R.string.profile_invite_day, Color(0xFFD9EDFF), Color(0xFF94CCFA), Color.Black),
    Dusk(R.string.profile_invite_dusk, Color(0xFF89472E), Color(0xFF663777), Color.White),
    Twilight(R.string.profile_invite_twilight, Color(0xFF594099), Color(0xFF262666), Color.White),
    Night(R.string.profile_invite_night, Color(0xFF262E40), Color(0xFF171724), Color.White),
}
