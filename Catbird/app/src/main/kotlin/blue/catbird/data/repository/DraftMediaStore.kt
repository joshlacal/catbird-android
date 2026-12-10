package blue.catbird.data.repository

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DraftMediaStore
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) {
        private val mediaDir: File
            get() =
                File(context.filesDir, "bsky-draft-media").apply {
                    if (!exists()) mkdirs()
                }

        private fun fileForRef(localRefPath: String): File {
            val encoded = URLEncoder.encode(localRefPath, "UTF-8")
            return File(mediaDir, encoded)
        }

        fun save(
            localRefPath: String,
            source: Uri,
        ) {
            try {
                val dest = fileForRef(localRefPath)
                // A restored draft points at the stored copy itself; copying a file onto itself
                // would truncate it.
                val sourcePath = source.path
                if (source.scheme == "file" &&
                    sourcePath != null &&
                    File(sourcePath).canonicalFile == dest.canonicalFile
                ) {
                    return
                }
                context.contentResolver.openInputStream(source)?.use { input ->
                    FileOutputStream(dest).use { output ->
                        input.copyTo(output)
                    }
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to save draft media for $localRefPath")
            }
        }

        fun saveText(
            localRefPath: String,
            text: String,
        ) {
            try {
                fileForRef(localRefPath).writeText(text)
            } catch (e: Exception) {
                Timber.e(e, "Failed to save draft text media for $localRefPath")
            }
        }

        fun load(localRefPath: String): File? {
            val file = fileForRef(localRefPath)
            return if (file.exists()) file else null
        }

        fun exists(localRefPath: String): Boolean {
            return fileForRef(localRefPath).exists()
        }

        fun delete(localRefPath: String) {
            try {
                val file = fileForRef(localRefPath)
                if (file.exists()) {
                    file.delete()
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to delete draft media for $localRefPath")
            }
        }
    }
