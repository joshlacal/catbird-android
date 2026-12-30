package blue.catbird.services.interactions

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import blue.catbird.domain.model.ShareSubject
import blue.catbird.petrel.bsky.RichText
import blue.catbird.petrel.generated.AppBskyFeedPost
import blue.catbird.util.ShareUtils
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PostShareService
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) {
        fun shareUrl(subject: ShareSubject): String =
            when (subject) {
                is ShareSubject.Post -> postShareUrl(subject.authorHandleOrDid, subject.uri)
                is ShareSubject.Profile -> ShareUtils.profileShareUrl(subject.handle, subject.did)
                is ShareSubject.Feed -> subject.shareUrl
                is ShareSubject.List -> subject.shareUrl
            }

        fun postShareUrl(
            authorHandleOrDid: String,
            postUri: String,
        ): String {
            val handleOrDid = authorHandleOrDid.ifBlank { "handle.invalid" }
            val rkey = postUri.substringAfterLast('/')
            return "https://bsky.app/profile/$handleOrDid/post/$rkey"
        }

        fun profileShareUrl(handleOrDid: String): String {
            val valid = handleOrDid.ifBlank { "handle.invalid" }
            return "https://bsky.app/profile/$valid"
        }

        fun shareViaSheet(url: String) {
            val sendIntent =
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, url)
                }
            val shareIntent =
                Intent.createChooser(sendIntent, null).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            context.startActivity(shareIntent)
        }

        fun copyToClipboard(
            label: String,
            text: String,
        ) {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clip = ClipData.newPlainText(label, text)
            clipboard?.setPrimaryClip(clip)
        }

        fun copyPostText(record: AppBskyFeedPost): String {
            val text = record.text
            val facets = record.facets.orEmpty()
            if (facets.isEmpty()) return text

            return buildString {
                for (segment in RichText(text, facets).segments()) {
                    append(segment.text)
                    val uri = segment.link?.uri?.value ?: continue
                    if (!segment.text.equals(uri, ignoreCase = true)) {
                        append(" ($uri)")
                    }
                }
            }
        }
    }
