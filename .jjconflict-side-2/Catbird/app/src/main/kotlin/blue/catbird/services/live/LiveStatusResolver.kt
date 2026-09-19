package blue.catbird.services.live

import blue.catbird.domain.model.LiveStatus
import blue.catbird.domain.model.ResolvedLiveStatus
import blue.catbird.services.moderation.ModerationContext
import blue.catbird.services.moderation.ModerationDecision
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.net.URI
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LiveStatusResolver(
    private val clock: Clock,
) {
    @Inject
    constructor() : this(Clock.systemUTC())

    /** Tick that emits every 60 seconds to recompute active expiry */
    val liveTick: Flow<Unit> = flow {
        while (true) {
            emit(Unit)
            delay(60_000)
        }
    }

    fun resolve(
        actorDid: String,
        status: LiveStatus?,
        moderation: ModerationDecision?,
    ): ResolvedLiveStatus {
        if (status == null) return ResolvedLiveStatus.NOT_LIVE
        if (moderation?.ui(ModerationContext.CONTENT_LIST)?.filter == true) return ResolvedLiveStatus.NOT_LIVE
        val uri = status.uri ?: return ResolvedLiveStatus.NOT_LIVE
        val external = status.external ?: return ResolvedLiveStatus.NOT_LIVE
        val host = runCatching { apexDomain(URI(external.uri).host.orEmpty()) }.getOrNull()
            ?: return ResolvedLiveStatus.NOT_LIVE

        if (host !in DEFAULT_ALLOWED_DOMAINS) return ResolvedLiveStatus.NOT_LIVE
        if (status.isDisabled) return ResolvedLiveStatus(isActive = false, status = status)
        val expiresAt = status.expiresAt ?: return ResolvedLiveStatus(isActive = false, status = status)
        val isStillActive = expiresAt.isAfter(clock.instant())
        return ResolvedLiveStatus(isActive = isStillActive, status = status)
    }

    companion object {
        val DEFAULT_ALLOWED_DOMAINS = setOf(
            "twitch.tv",
            "stream.place",
            "bluecast.app",
            "youtube.com",
            "substack.com",
            "beehiiv.com",
            "skylight.social",
        )

        private val KNOWN_MULTI_PART_TLDS = setOf(
            "co.uk", "org.uk", "gov.uk", "ac.uk",
            "co.jp", "ne.jp", "ac.jp",
            "com.au", "net.au", "org.au",
            "co.nz", "net.nz", "org.nz",
        )

        fun apexDomain(host: String): String {
            val cleanHost = host.lowercase().removePrefix("www.")
            if (cleanHost == "nba.smart.link") return cleanHost
            val parts = cleanHost.split(".")
            if (parts.size <= 2) return cleanHost
            val lastTwo = "${parts[parts.size - 2]}.${parts[parts.size - 1]}"
            return if (lastTwo in KNOWN_MULTI_PART_TLDS && parts.size >= 3) {
                "${parts[parts.size - 3]}.$lastTwo"
            } else {
                "${parts[parts.size - 2]}.${parts[parts.size - 1]}"
            }
        }

        fun liveServiceName(domain: String): String = when (domain.lowercase()) {
            "twitch.tv" -> "Twitch"
            "youtube.com" -> "YouTube"
            "stream.place" -> "Streamplace"
            "bluecast.app" -> "Bluecast"
            "substack.com" -> "Substack"
            "beehiiv.com" -> "Beehiiv"
            "skylight.social" -> "Skylight"
            else -> domain
        }
    }
}
