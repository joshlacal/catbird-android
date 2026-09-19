package blue.catbird.ui.video

import android.content.Context
import android.os.Build
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import io.mockk.mockk
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = android.app.Application::class)
class MediaSessionTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `MediaSessionHelper initializes and attaches to Player`() {
        val mockPlayer = mockk<Player>(relaxed = true)
        val helper = MediaSessionHelper(context, mockPlayer)

        helper.attachSession("Video Headline", "Catbird Feed")
        assertNotNull(helper)

        helper.releaseSession()
    }
}
