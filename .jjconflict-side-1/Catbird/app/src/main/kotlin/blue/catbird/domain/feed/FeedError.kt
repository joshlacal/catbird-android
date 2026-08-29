package blue.catbird.domain.feed

sealed interface FeedError {
    val message: String

    data class FeedgenDown(
        val kind: Kind,
        val feedUri: String,
        val ownerDid: String,
        override val message: String,
    ) : FeedError {
        enum class Kind {
            DOES_NOT_EXIST,
            MISCONFIGURED,
            BAD_RESPONSE,
            OFFLINE,
            RATE_LIMITED,
            UNKNOWN,
        }
    }

    data class Blocked(override val message: String) : FeedError
    data class Network(override val message: String) : FeedError
    data class Unknown(override val message: String) : FeedError
}

fun classifyFeedError(
    descriptor: FeedDescriptor,
    code: Int?,
    errorName: String?,
    message: String?,
): FeedError {
    val msg = message ?: "Error loading feed"
    if (code == 429) {
        if (descriptor is FeedDescriptor.Feedgen) {
            val ownerDid = descriptor.uri.removePrefix("at://").substringBefore("/")
            return FeedError.FeedgenDown(
                kind = FeedError.FeedgenDown.Kind.RATE_LIMITED,
                feedUri = descriptor.uri,
                ownerDid = ownerDid,
                message = "Too many requests to this feed",
            )
        }
        return FeedError.Network("Rate limited")
    }

    if (errorName == "BlockedActor" || errorName == "BlockedByActor") {
        return FeedError.Blocked("Posts hidden due to moderation or blocking")
    }

    if (descriptor is FeedDescriptor.Feedgen) {
        val ownerDid = descriptor.uri.removePrefix("at://").substringBefore("/")
        val kind = when (errorName) {
            "UnknownFeed", "FeedNotFound" -> FeedError.FeedgenDown.Kind.DOES_NOT_EXIST
            "InvalidFeedConfig" -> FeedError.FeedgenDown.Kind.MISCONFIGURED
            "FeedBadResponse" -> FeedError.FeedgenDown.Kind.BAD_RESPONSE
            "FeedOffline" -> FeedError.FeedgenDown.Kind.OFFLINE
            else -> {
                if (code != null && code in 500..599 || msg.contains("could not resolve", ignoreCase = true)) {
                    FeedError.FeedgenDown.Kind.OFFLINE
                } else {
                    FeedError.FeedgenDown.Kind.UNKNOWN
                }
            }
        }
        val friendlyMsg = when (kind) {
            FeedError.FeedgenDown.Kind.DOES_NOT_EXIST -> "This feed generator does not exist"
            FeedError.FeedgenDown.Kind.MISCONFIGURED -> "This feed generator is misconfigured"
            FeedError.FeedgenDown.Kind.BAD_RESPONSE -> "This feed returned an invalid response"
            FeedError.FeedgenDown.Kind.OFFLINE -> "This feed is currently offline"
            FeedError.FeedgenDown.Kind.RATE_LIMITED -> "Too many requests to this feed"
            FeedError.FeedgenDown.Kind.UNKNOWN -> msg
        }
        return FeedError.FeedgenDown(kind, descriptor.uri, ownerDid, friendlyMsg)
    }

    if (code == null || code >= 500 || msg.contains("network", ignoreCase = true) || msg.contains("timeout", ignoreCase = true) || msg.contains("connect", ignoreCase = true)) {
        return FeedError.Network(msg)
    }

    return FeedError.Unknown(msg)
}
