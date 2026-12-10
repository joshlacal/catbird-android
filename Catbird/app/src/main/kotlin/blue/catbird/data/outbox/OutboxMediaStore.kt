package blue.catbird.data.outbox

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Durable copies of media referenced by queued outbox posts.
 *
 * The composer hands the outbox `cacheDir` files (evictable) or `content://` URIs (permission
 * grant dies with the process). Copies live under `filesDir/outbox-media/<actionId>/` until the
 * action succeeds or the user removes it.
 */
@Singleton
class OutboxMediaStore
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) {
        private fun dirFor(actionId: String): File = File(File(context.filesDir, ROOT_DIR), actionId.replace(UNSAFE_CHARS, "_"))

        /**
         * Copies each source into durable storage and returns `file://` URIs in the same order.
         * A source that cannot be copied keeps its original URI (best effort, never drops an image).
         */
        fun persist(
            actionId: String,
            sources: List<Uri>,
        ): List<Uri> {
            if (sources.isEmpty()) return sources
            val dir = dirFor(actionId).apply { mkdirs() }
            return sources.mapIndexed { index, source ->
                try {
                    val dest = File(dir, "image_$index")
                    val input =
                        context.contentResolver.openInputStream(source)
                            ?: return@mapIndexed source
                    input.use { inp -> dest.outputStream().use { inp.copyTo(it) } }
                    Uri.fromFile(dest)
                } catch (e: Exception) {
                    Timber.w(e, "Outbox media copy failed for action $actionId; keeping original URI")
                    source
                }
            }
        }

        fun delete(actionId: String) {
            val dir = dirFor(actionId)
            if (dir.exists() && !dir.deleteRecursively()) {
                Timber.w("Failed to delete outbox media for action $actionId")
            }
        }

        internal fun directoryFor(actionId: String): File = dirFor(actionId)

        companion object {
            const val ROOT_DIR = "outbox-media"
            private val UNSAFE_CHARS = Regex("[^A-Za-z0-9_-]")
        }
    }
