package blue.catbird.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ThemeResourceXmlTest {

    @Test
    fun themesXml_inheritsMaterial3DayNight() {
        val themesFile = File("src/main/res/values/themes.xml")
        assertTrue("themes.xml must exist", themesFile.exists())
        val content = themesFile.readText()
        assertTrue("Theme.Catbird must extend Theme.Material3.DayNight.NoActionBar",
            content.contains("parent=\"Theme.Material3.DayNight.NoActionBar\""))
        assertTrue("Theme.Catbird.Splash must extend Theme.SplashScreen",
            content.contains("parent=\"Theme.SplashScreen\""))
    }

    @Test
    fun splashBackground_nightModeMatchesDimBackground() {
        val nightColorsFile = File("src/main/res/values-night/colors.xml")
        assertTrue("values-night/colors.xml must exist", nightColorsFile.exists())
        val content = nightColorsFile.readText()
        assertTrue("Night splash_background must match #FF111318 (DimBackground)",
            content.contains("<color name=\"splash_background\">#FF111318</color>"))
    }

    @Test
    fun splashBackground_lightModeIsWhite() {
        val lightColorsFile = File("src/main/res/values/colors.xml")
        assertTrue("values/colors.xml must exist", lightColorsFile.exists())
        val content = lightColorsFile.readText()
        assertTrue("Light splash_background must match #FFFFFFFF",
            content.contains("<color name=\"splash_background\">#FFFFFFFF</color>"))
    }
}
