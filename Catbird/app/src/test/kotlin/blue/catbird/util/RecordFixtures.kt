package blue.catbird.util

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A distinct, valid record CID for each test label. */
fun recordFixtureCid(label: String): String = Cid.compute(buildJsonObject { put("text", label) })

fun postFixtureUri(rkey: String): String = "at://did:plc:alice/app.bsky.feed.post/$rkey"
