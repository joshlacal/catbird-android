package blue.catbird.services.deeplink

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import android.app.Application

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ShareIntentHandlerTest {

  // -----------------------------------------------------------------------
  // ACTION_SEND — text/plain
  // -----------------------------------------------------------------------

  @Test
  fun `ACTION_SEND with text returns ShareText`() {
    val intent = Intent(Intent.ACTION_SEND).apply {
      type = "text/plain"
      putExtra(Intent.EXTRA_TEXT, "Check out this post!")
    }
    val result = ShareIntentHandler.handle(intent)
    assertTrue(result is ShareIntentResult.ShareText)
    assertEquals("Check out this post!", (result as ShareIntentResult.ShareText).text)
  }

  @Test
  fun `ACTION_SEND with text but no EXTRA_TEXT is Unsupported`() {
    val intent = Intent(Intent.ACTION_SEND).apply {
      type = "text/plain"
    }
    val result = ShareIntentHandler.handle(intent)
    assertTrue(result is ShareIntentResult.Unsupported)
  }

  // -----------------------------------------------------------------------
  // ACTION_SEND — image/*
  // -----------------------------------------------------------------------

  @Test
  fun `ACTION_SEND with image returns ShareImage`() {
    val imageUri = Uri.parse("content://media/external/images/12345")
    val intent = Intent(Intent.ACTION_SEND).apply {
      type = "image/jpeg"
      putExtra(Intent.EXTRA_STREAM, imageUri)
    }
    val result = ShareIntentHandler.handle(intent)
    assertTrue(result is ShareIntentResult.ShareImage)
    assertEquals(imageUri, (result as ShareIntentResult.ShareImage).imageUri)
    assertNull(result.text)
  }

  @Test
  fun `ACTION_SEND with image and text returns ShareImage with text`() {
    val imageUri = Uri.parse("content://media/external/images/12345")
    val intent = Intent(Intent.ACTION_SEND).apply {
      type = "image/png"
      putExtra(Intent.EXTRA_STREAM, imageUri)
      putExtra(Intent.EXTRA_TEXT, "Caption for image")
    }
    val result = ShareIntentHandler.handle(intent)
    assertTrue(result is ShareIntentResult.ShareImage)
    val share = result as ShareIntentResult.ShareImage
    assertEquals(imageUri, share.imageUri)
    assertEquals("Caption for image", share.text)
  }

  @Test
  fun `ACTION_SEND with image but no stream is Unsupported`() {
    val intent = Intent(Intent.ACTION_SEND).apply {
      type = "image/jpeg"
    }
    val result = ShareIntentHandler.handle(intent)
    assertTrue(result is ShareIntentResult.Unsupported)
  }

  // -----------------------------------------------------------------------
  // ACTION_SEND_MULTIPLE — image/*
  // -----------------------------------------------------------------------

  @Test
  fun `ACTION_SEND_MULTIPLE with images returns ShareImages`() {
    val uris = arrayListOf(
      Uri.parse("content://media/external/images/1"),
      Uri.parse("content://media/external/images/2"),
      Uri.parse("content://media/external/images/3"),
    )
    val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
      type = "image/jpeg"
      putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    }
    val result = ShareIntentHandler.handle(intent)
    assertTrue(result is ShareIntentResult.ShareImages)
    assertEquals(3, (result as ShareIntentResult.ShareImages).imageUris.size)
  }

  @Test
  fun `ACTION_SEND_MULTIPLE with non-image type is Unsupported`() {
    val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
      type = "text/plain"
    }
    val result = ShareIntentHandler.handle(intent)
    assertTrue(result is ShareIntentResult.Unsupported)
  }

  @Test
  fun `ACTION_SEND_MULTIPLE with empty stream list is Unsupported`() {
    val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
      type = "image/jpeg"
      putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf())
    }
    val result = ShareIntentHandler.handle(intent)
    assertTrue(result is ShareIntentResult.Unsupported)
  }

  // -----------------------------------------------------------------------
  // ACTION_VIEW
  // -----------------------------------------------------------------------

  @Test
  fun `ACTION_VIEW with URI returns DeepLink`() {
    val uri = Uri.parse("https://bsky.app/profile/alice.bsky.social")
    val intent = Intent(Intent.ACTION_VIEW, uri)
    val result = ShareIntentHandler.handle(intent)
    assertTrue(result is ShareIntentResult.DeepLink)
    assertEquals(uri, (result as ShareIntentResult.DeepLink).uri)
  }

  @Test
  fun `ACTION_VIEW without URI is Unsupported`() {
    val intent = Intent(Intent.ACTION_VIEW)
    val result = ShareIntentHandler.handle(intent)
    assertTrue(result is ShareIntentResult.Unsupported)
  }

  // -----------------------------------------------------------------------
  // Edge cases
  // -----------------------------------------------------------------------

  @Test
  fun `MAIN action is Unsupported`() {
    val intent = Intent(Intent.ACTION_MAIN)
    val result = ShareIntentHandler.handle(intent)
    assertTrue(result is ShareIntentResult.Unsupported)
  }

  @Test
  fun `ACTION_SEND with unsupported mime type is Unsupported`() {
    val intent = Intent(Intent.ACTION_SEND).apply {
      type = "application/pdf"
    }
    val result = ShareIntentHandler.handle(intent)
    assertTrue(result is ShareIntentResult.Unsupported)
  }

  @Test
  fun `ACTION_SEND with null type is Unsupported`() {
    val intent = Intent(Intent.ACTION_SEND)
    val result = ShareIntentHandler.handle(intent)
    assertTrue(result is ShareIntentResult.Unsupported)
  }
}
