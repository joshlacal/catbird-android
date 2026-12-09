package blue.catbird.services.deeplink

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import blue.catbird.MainActivity
import blue.catbird.R

object ShortcutManagerHelper {

    const val CATEGORY_SHARE_TARGET = "blue.catbird.category.SHARE_TARGET"
    const val CATEGORY_DIRECT_SHARE = "androidx.core.content.pm.SHORTCUT_DIRECT_SHARE"

    data class ShareContact(
        val id: String,
        val displayName: String,
        val handle: String,
        val isBsky: Boolean = false,
    )

    fun updateDirectShareShortcuts(context: Context, contacts: List<ShareContact>) {
        val shortcuts = contacts.take(4).map { contact ->
            val shortcutUri = Uri.Builder()
                .scheme("blue.catbird")
                .authority(if (contact.isBsky) "bsky_conversation" else "conversation")
                .appendPath(contact.id)
                .build()
            val intent = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_SEND
                data = shortcutUri
            }

            ShortcutInfoCompat.Builder(context, "share_${contact.id}")
                .setShortLabel(contact.displayName.ifBlank { contact.handle })
                .setLongLabel("${contact.displayName} (@${contact.handle})")
                .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
                .setIntent(intent)
                .setCategories(setOf(CATEGORY_SHARE_TARGET, CATEGORY_DIRECT_SHARE))
                .build()
        }

        ShortcutManagerCompat.addDynamicShortcuts(context, shortcuts)
    }

    fun removeAllDynamicShortcuts(context: Context) {
        ShortcutManagerCompat.removeAllDynamicShortcuts(context)
    }
}
