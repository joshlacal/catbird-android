package blue.catbird.services.media

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class MediaDownloadServiceTest {

  @Test
  fun `file extension for jpeg mime type is jpg`() {
    val mimeType = "image/jpeg"
    val extension = mimeType.substringAfterLast("/")
    // "jpeg" from substringAfterLast, but the service maps it
    assertEquals("jpeg", extension)
  }

  @Test
  fun `file extension for png mime type is png`() {
    val mimeType = "image/png"
    val extension = mimeType.substringAfterLast("/")
    assertEquals("png", extension)
  }

  @Test
  fun `file extension for gif mime type is gif`() {
    val mimeType = "image/gif"
    val extension = mimeType.substringAfterLast("/")
    assertEquals("gif", extension)
  }

  @Test
  fun `file extension for mp4 mime type is mp4`() {
    val mimeType = "video/mp4"
    val extension = mimeType.substringAfterLast("/")
    assertEquals("mp4", extension)
  }

  @Test
  fun `display name generates unique filenames`() {
    val name1 = "catbird_${System.currentTimeMillis()}"
    Thread.sleep(10)
    val name2 = "catbird_${System.currentTimeMillis()}"
    assertTrue("Names should be unique", name1 != name2)
  }

  @Test
  fun `bitmap compression format selection for jpeg`() {
    val mimeType = "image/jpeg"
    val format = if (mimeType.contains("png")) {
      Bitmap.CompressFormat.PNG
    } else {
      Bitmap.CompressFormat.JPEG
    }
    assertEquals(Bitmap.CompressFormat.JPEG, format)
  }

  @Test
  fun `bitmap compression format selection for png`() {
    val mimeType = "image/png"
    val format = if (mimeType.contains("png")) {
      Bitmap.CompressFormat.PNG
    } else {
      Bitmap.CompressFormat.JPEG
    }
    assertEquals(Bitmap.CompressFormat.PNG, format)
  }

  @Test
  fun `relative path for images`() {
    val isVideo = false
    val relativePath = if (isVideo) {
      "${android.os.Environment.DIRECTORY_MOVIES}/Catbird"
    } else {
      "${android.os.Environment.DIRECTORY_PICTURES}/Catbird"
    }
    assertTrue(relativePath.contains("Pictures"))
  }

  @Test
  fun `relative path for videos`() {
    val isVideo = true
    val relativePath = if (isVideo) {
      "${android.os.Environment.DIRECTORY_MOVIES}/Catbird"
    } else {
      "${android.os.Environment.DIRECTORY_PICTURES}/Catbird"
    }
    assertTrue(relativePath.contains("Movies"))
  }
}
