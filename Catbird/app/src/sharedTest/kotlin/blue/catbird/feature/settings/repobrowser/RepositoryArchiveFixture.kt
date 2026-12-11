package blue.catbird.feature.settings.repobrowser

import blue.catbird.petrel.core.cbor.DagCbor
import blue.catbird.petrel.core.crypto.ATProtoCrypto
import blue.catbird.petrel.core.crypto.ATProtoCurve
import blue.catbird.petrel.core.repo.RepositoryWriter
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.NSID
import blue.catbird.petrel.core.types.RecordKey
import blue.catbird.petrel.core.types.TID

internal fun testArchiveBytes(): ByteArray {
    val did = DID.parse("did:plc:ewvi7nxzyoun6zhxrhs64oiz")
    val writer = RepositoryWriter(did)
    writer.put(
        NSID.parse("app.bsky.feed.post"),
        RecordKey.parse("first"),
        DagCbor.fromJsonRecord(
            """{"${'$'}type":"app.bsky.feed.post","text":"A river in winter","createdAt":"2026-12-01T12:00:00Z"}""",
        ),
    )
    writer.put(
        NSID.parse("app.bsky.graph.follow"),
        RecordKey.parse("friend"),
        DagCbor.fromJsonRecord(
            """{"${'$'}type":"app.bsky.graph.follow","subject":"did:plc:friend","createdAt":"2026-12-02T12:00:00Z"}""",
        ),
    )
    return writer.commit(TID.parse("3mzywjbhlki2y"), ATProtoCrypto.generateKeyPair(ATProtoCurve.P256))
}
