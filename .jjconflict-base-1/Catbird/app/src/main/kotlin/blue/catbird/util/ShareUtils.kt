package blue.catbird.util

import android.content.Context
import android.content.Intent

object ShareUtils {
    fun profileShareUrl(handle: String, did: String): String =
        if (handle.isNotBlank() && handle != "handle.invalid") {
            "https://bsky.app/profile/$handle"
        } else {
            "https://bsky.app/profile/$did"
        }

    fun shareText(context: Context, text: String, title: String? = null) {
        val sendIntent = Intent().apply {
            action = Intent.ACTION_SEND
            putExtra(Intent.EXTRA_TEXT, text)
            type = "text/plain"
        }
        val shareIntent = Intent.createChooser(sendIntent, title)
        shareIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(shareIntent)
    }
}
