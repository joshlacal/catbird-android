package blue.catbird.mls

internal fun mlsShouldPersistMessagesCursor(
    messageType: String?,
    fromEpoch: UInt?,
    toEpoch: UInt?,
): Boolean =
    (messageType == null || messageType == "app") && toEpoch == null

internal fun mlsEffectiveMessagesCursor(
    requestedCursor: String?,
    storedLastSyncedSeq: Long,
    messageType: String?,
    fromEpoch: UInt?,
    toEpoch: UInt?,
): String? {
    val explicitCursor = requestedCursor?.takeIf { it.isNotBlank() }
    if (explicitCursor != null) return explicitCursor
    if (!mlsShouldPersistMessagesCursor(messageType, fromEpoch, toEpoch)) return null

    return storedLastSyncedSeq
        .takeIf { it > 0L }
        ?.toString()
}

internal fun mlsLastSyncedSeqFromCursor(cursor: String?): Long? =
    cursor
        ?.toLongOrNull()
        ?.takeIf { it > 0L }
