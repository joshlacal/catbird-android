package blue.catbird.mls

import android.content.Context
import android.net.Uri
import com.atproto.client.ATProtoClient
import com.atproto.generated.BlueCatbirdMlsChatGetGroupMetadataBlobParameters
import com.atproto.generated.getGroupMetadataBlob
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * Resolves v2 encrypted group metadata (title, description, avatar) for
 * an MLS group. Mirrors the iOS flow implemented in
 * `MLSConversationManager+Metadata.swift`.
 *
 * Flow (per group):
 *   1. Ask the Rust FFI for the current epoch metadata key plus, if
 *      present, the JSON-encoded `MetadataReference` stored in the
 *      group's `app_data_dictionary` (`MlsContext.getCurrentMetadata`).
 *   2. Fetch the encrypted metadata blob pointed to by the reference
 *      via `blue.catbird.mlsChat.getGroupMetadataBlob`, decrypt it
 *      with ChaCha20-Poly1305 through the `mlsDecryptMetadataBlob` FFI
 *      (AAD = groupId || epoch || metadata_version), and parse the
 *      plaintext [GroupMetadataV1Json].
 *   3. If the plaintext carries an `avatar_blob_locator`, fetch that
 *      blob as well, decrypt it with `mlsDecryptAvatarBlob` (same key,
 *      AAD with `"avatar"` appended), and cache the plaintext image
 *      bytes in the app's files dir so `ConversationEntity.avatarURL`
 *      can point at a stable `file://` URI.
 *
 * All paths are best-effort and never throw to the caller. Failures
 * are logged and returned as `null` so the existing v1 / DID-list
 * display paths continue to work.
 */
@Singleton
class MLSGroupMetadataResolver @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val atProtoClient: ATProtoClient,
    private val mlsClientProvider: Provider<MLSClient>,
) {

    /**
     * Resolved v2 metadata for a group. Any field may be null when
     * the corresponding piece of data isn't present on the server or
     * failed to decrypt. The caller should treat this as an
     * enrichment layered on top of the v1 extension metadata.
     */
    data class Resolved(
        val title: String?,
        val description: String?,
        /** Local `file://` URI for the decrypted avatar image. */
        val avatarUri: String?,
    )

    /**
     * Attempt to resolve v2 metadata for [groupIdBytes].
     *
     * Returns null when the local MLS state isn't ready (group not
     * joined yet, context closed, etc) OR when the group has no v2
     * metadata reference at all. In either case callers should fall
     * back to the v1 extension / server-echo path.
     */
    suspend fun resolve(groupIdBytes: ByteArray): Resolved? {
        val client = mlsClientProvider.get()
        if (!client.isInitialized) return null

        val groupIdHex = groupIdBytes.toHex()

        // Step 1: derive the current epoch metadata key + reference.
        val currentInfo = try {
            client.getContext().getCurrentMetadata(groupIdBytes)
        } catch (e: MlsException) {
            Timber.d(
                "v2 metadata: getCurrentMetadata failed for ${groupIdHex.take(16)}…: ${e.message}"
            )
            return null
        } catch (e: Exception) {
            Timber.w(e, "v2 metadata: getCurrentMetadata unexpected error for ${groupIdHex.take(16)}…")
            return null
        }

        if (currentInfo == null) {
            Timber.d("v2 metadata: no local state for group ${groupIdHex.take(16)}… — skipping")
            return null
        }

        val metadataKey = currentInfo.metadataKey
        val epoch = currentInfo.epoch
        val refJson = currentInfo.metadataReferenceJson

        val reference: MetadataReferenceJson? = refJson?.let { bytes ->
            try {
                json.decodeFromString<MetadataReferenceJson>(String(bytes))
            } catch (e: SerializationException) {
                Timber.w(e, "v2 metadata: malformed MetadataReference for ${groupIdHex.take(16)}…")
                null
            }
        }

        if (reference == null) {
            Timber.d(
                "v2 metadata: no MetadataReference in AppDataDictionary for ${groupIdHex.take(16)}… epoch=$epoch"
            )
            // No reference means no v2 blob to fetch; caller will
            // fall back to the v1 extension.
            return null
        }

        val metadataVersion = reference.metadata_version
        val blobLocator = reference.blob_locator

        // Step 2: fetch + decrypt the metadata blob.
        val decryptedMetadata = fetchAndDecryptMetadataBlob(
            groupIdHex = groupIdHex,
            blobLocator = blobLocator,
            metadataKey = metadataKey,
            epoch = epoch,
            metadataVersion = metadataVersion,
        )

        // Step 3: if metadata carries an avatar locator, fetch and
        // decrypt the avatar blob to a cache file.
        val avatarUri = decryptedMetadata?.avatar_blob_locator
            ?.takeIf { it.isNotBlank() }
            ?.let { avatarLocator ->
                fetchAndDecryptAvatar(
                    groupIdHex = groupIdHex,
                    avatarLocator = avatarLocator,
                    contentType = decryptedMetadata.avatar_content_type,
                    metadataKey = metadataKey,
                    epoch = epoch,
                    metadataVersion = metadataVersion,
                )
            }

        return Resolved(
            title = decryptedMetadata?.title?.takeIf { it.isNotBlank() },
            description = decryptedMetadata?.description?.takeIf { it.isNotBlank() },
            avatarUri = avatarUri,
        )
    }

    private suspend fun fetchAndDecryptMetadataBlob(
        groupIdHex: String,
        blobLocator: String,
        metadataKey: ByteArray,
        epoch: ULong,
        metadataVersion: ULong,
    ): GroupMetadataV1Json? {
        val ciphertext = try {
            val response = atProtoClient.blue.catbird.mlschat.getGroupMetadataBlob(
                BlueCatbirdMlsChatGetGroupMetadataBlobParameters(
                    blobLocator = blobLocator,
                    groupId = groupIdHex,
                    metadataVersion = metadataVersion.toInt(),
                )
            )
            val data = response.data
            if (data == null) {
                Timber.w(
                    "v2 metadata: getGroupMetadataBlob failed for ${groupIdHex.take(16)}… " +
                        "locator=${blobLocator.take(8)}… HTTP=${response.responseCode}"
                )
                return null
            }
            data.data
        } catch (e: Exception) {
            Timber.w(e, "v2 metadata: metadata blob fetch threw for ${groupIdHex.take(16)}…")
            return null
        }

        val plaintextJson = try {
            mlsDecryptMetadataBlob(
                key = metadataKey,
                groupIdHex = groupIdHex,
                epoch = epoch,
                metadataVersion = metadataVersion,
                ciphertext = ciphertext,
            )
        } catch (e: MlsException) {
            Timber.w(
                "v2 metadata: decrypt failed for ${groupIdHex.take(16)}… epoch=$epoch: ${e.message}"
            )
            return null
        } catch (e: Exception) {
            Timber.w(e, "v2 metadata: decrypt unexpected error for ${groupIdHex.take(16)}…")
            return null
        }

        return try {
            json.decodeFromString<GroupMetadataV1Json>(String(plaintextJson))
        } catch (e: SerializationException) {
            Timber.w(e, "v2 metadata: malformed plaintext JSON for ${groupIdHex.take(16)}…")
            null
        }
    }

    private suspend fun fetchAndDecryptAvatar(
        groupIdHex: String,
        avatarLocator: String,
        contentType: String?,
        metadataKey: ByteArray,
        epoch: ULong,
        metadataVersion: ULong,
    ): String? {
        val ciphertext = try {
            val response = atProtoClient.blue.catbird.mlschat.getGroupMetadataBlob(
                BlueCatbirdMlsChatGetGroupMetadataBlobParameters(
                    blobLocator = avatarLocator,
                    groupId = groupIdHex,
                    metadataVersion = metadataVersion.toInt(),
                )
            )
            val data = response.data
            if (data == null) {
                Timber.w(
                    "v2 avatar: fetch failed for ${groupIdHex.take(16)}… " +
                        "locator=${avatarLocator.take(8)}… HTTP=${response.responseCode}"
                )
                return null
            }
            data.data
        } catch (e: Exception) {
            Timber.w(e, "v2 avatar: fetch threw for ${groupIdHex.take(16)}…")
            return null
        }

        val plaintext = try {
            mlsDecryptAvatarBlob(
                key = metadataKey,
                groupIdHex = groupIdHex,
                epoch = epoch,
                metadataVersion = metadataVersion,
                ciphertext = ciphertext,
            )
        } catch (e: MlsException) {
            Timber.w(
                "v2 avatar: decrypt failed for ${groupIdHex.take(16)}… epoch=$epoch: ${e.message}"
            )
            return null
        } catch (e: Exception) {
            Timber.w(e, "v2 avatar: decrypt unexpected error for ${groupIdHex.take(16)}…")
            return null
        }

        return try {
            val extension = sniffImageExtension(plaintext, contentType)
            val cacheDir = File(appContext.filesDir, GROUP_AVATAR_DIR).apply { mkdirs() }
            // Include the epoch + locator prefix in the filename so
            // re-wraps produce new files and don't serve stale bytes
            // via Coil's file-URI caching.
            val fileName = "group_${groupIdHex}_e${epoch}_${avatarLocator.take(8)}.$extension"
            val file = File(cacheDir, fileName)
            file.writeBytes(plaintext)
            Timber.i(
                "v2 avatar: cached ${plaintext.size} bytes for ${groupIdHex.take(16)}… at ${file.name}"
            )
            // Use Android's Uri.fromFile (triple-slash `file:///…`)
            // so Coil / AsyncImage resolves the local file
            // consistently across Android versions. java.io.File's
            // .toURI() returns a single-slash form that some
            // consumers mis-parse.
            Uri.fromFile(file).toString()
        } catch (e: Exception) {
            Timber.w(e, "v2 avatar: failed to persist decrypted bytes for ${groupIdHex.take(16)}…")
            null
        }
    }

    /**
     * Best-effort image type detection by magic bytes, falling back
     * to the content-type hint and finally to "jpg" (the most common
     * case).
     */
    private fun sniffImageExtension(bytes: ByteArray, contentType: String?): String {
        if (bytes.size >= 4) {
            val b0 = bytes[0].toInt() and 0xff
            val b1 = bytes[1].toInt() and 0xff
            val b2 = bytes[2].toInt() and 0xff
            val b3 = bytes[3].toInt() and 0xff
            when {
                b0 == 0xff && b1 == 0xd8 && b2 == 0xff -> return "jpg"
                b0 == 0x89 && b1 == 0x50 && b2 == 0x4e && b3 == 0x47 -> return "png"
                b0 == 0x47 && b1 == 0x49 && b2 == 0x46 -> return "gif"
                // RIFF....WEBP
                bytes.size >= 12 && b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46
                    && (bytes[8].toInt() and 0xff) == 0x57
                    && (bytes[9].toInt() and 0xff) == 0x45
                    && (bytes[10].toInt() and 0xff) == 0x42
                    && (bytes[11].toInt() and 0xff) == 0x50 -> return "webp"
            }
        }
        return when (contentType?.lowercase()) {
            "image/png" -> "png"
            "image/gif" -> "gif"
            "image/webp" -> "webp"
            "image/jpeg", "image/jpg" -> "jpg"
            else -> "jpg"
        }
    }

    private fun ByteArray.toHex(): String =
        joinToString("") { "%02x".format(it) }

    companion object {
        private const val GROUP_AVATAR_DIR = "mls_group_avatars"

        // Lenient parser — ignore unknown fields and schema additions
        // so forward-compatible server rollouts don't break clients.
        val json = Json { ignoreUnknownKeys = true; isLenient = true }
    }
}

/**
 * Kotlin mirror of the Rust `MetadataReference` that lives in an MLS
 * group's `app_data_dictionary` (serialized as JSON, exposed via
 * `MlsContext.getCurrentMetadata().metadataReferenceJson`).
 *
 * Matches iOS `MetadataReferenceJSON` in
 * `MLSConversationManager+Metadata.swift`. Field names are snake_case
 * to match the Rust-side serde output exactly — do NOT rename without
 * changing the Rust struct.
 */
@Serializable
internal data class MetadataReferenceJson(
    val schema: String,
    @SerialName("metadata_version")
    val metadata_version: ULong,
    @SerialName("blob_locator")
    val blob_locator: String,
    @SerialName("ciphertext_hash")
    val ciphertext_hash: List<Int> = emptyList(),
)

/**
 * Plaintext metadata payload (the v1 schema inside the v2 storage
 * layout). Matches iOS `GroupMetadataV1`.
 */
@Serializable
internal data class GroupMetadataV1Json(
    val version: Int = 1,
    val title: String = "",
    val description: String = "",
    @SerialName("avatar_blob_locator")
    val avatar_blob_locator: String? = null,
    @SerialName("avatar_content_type")
    val avatar_content_type: String? = null,
)
