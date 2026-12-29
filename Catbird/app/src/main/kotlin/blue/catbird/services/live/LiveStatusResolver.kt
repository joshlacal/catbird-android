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
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LiveStatusResolver(
    private val clock: Clock,
) {
    @Inject
    constructor() : this(Clock.systemUTC())

    /** Tick that emits every 60 seconds to recompute active expiry */
    val liveTick: Flow<Unit> =
        flow {
            while (true) {
                emit(Unit)
                delay(60_000)
            }
        }

    fun resolve(
        actorDid: String,
        status: LiveStatus?,
        filtered: Boolean,
    ): ResolvedLiveStatus {
        if (filtered) return ResolvedLiveStatus.NOT_LIVE
        return resolve(actorDid = actorDid, status = status, moderation = null)
    }

    fun resolve(
        actorDid: String,
        status: LiveStatus?,
        moderation: ModerationDecision?,
    ): ResolvedLiveStatus {
        if (status == null) return ResolvedLiveStatus.NOT_LIVE
        if (moderation?.ui(ModerationContext.CONTENT_LIST)?.filter == true) return ResolvedLiveStatus.NOT_LIVE
        if (status.uri == null) return ResolvedLiveStatus.NOT_LIVE
        val external = status.external ?: return ResolvedLiveStatus.NOT_LIVE
        if (streamHost(external.uri) == null) return ResolvedLiveStatus.NOT_LIVE
        if (status.isDisabled) return ResolvedLiveStatus(isActive = false, status = status)
        val isStillActive = status.expiresAt?.isAfter(clock.instant()) ?: true
        return ResolvedLiveStatus(isActive = isStillActive, status = status)
    }

    companion object {
        fun streamHost(raw: String): String? {
            val url = runCatching { URI(raw) }.getOrNull() ?: return null
            val https = url.scheme.equals("https", ignoreCase = true) && url.rawUserInfo == null
            return url.host?.let(::apexDomain)?.takeIf { https && it in DEFAULT_ALLOWED_DOMAINS }
        }

        val DEFAULT_ALLOWED_DOMAINS =
            setOf(
                "twitch.tv",
                "stream.place",
                "bluecast.app",
                "youtube.com",
                "substack.com",
                "beehiiv.com",
                "skylight.social",
                "nba.com",
                "nba.smart.link",
                "espn.com",
            )

        private val KNOWN_MULTI_PART_TLDS =
            setOf(
                "co.uk",
                "org.uk",
                "gov.uk",
                "ac.uk",
                "co.jp",
                "ne.jp",
                "ac.jp",
                "com.au",
                "net.au",
                "org.au",
                "co.nz",
                "net.nz",
                "org.nz",
            )

        fun apexDomain(host: String): String {
            val cleanHost = host.lowercase().removePrefix("www.")
            if (cleanHost == "nba.smart.link" || cleanHost.endsWith(".nba.smart.link")) return "nba.smart.link"
            val parts = cleanHost.split(".")
            if (parts.size <= 2) return cleanHost
            val lastTwo = "${parts[parts.size - 2]}.${parts[parts.size - 1]}"
            return if (lastTwo in KNOWN_MULTI_PART_TLDS && parts.size >= 3) {
                "${parts[parts.size - 3]}.$lastTwo"
            } else {
                "${parts[parts.size - 2]}.${parts[parts.size - 1]}"
            }
        }

        fun liveServiceName(domain: String): String =
            when (domain.lowercase()) {
                "twitch.tv" -> "Twitch"
                "youtube.com" -> "YouTube"
                "stream.place" -> "Streamplace"
                "bluecast.app" -> "Bluecast"
                "substack.com" -> "Substack"
                "beehiiv.com" -> "Beehiiv"
                "skylight.social" -> "Skylight"
                "nba.com", "nba.smart.link" -> "NBA"
                "espn.com" -> "ESPN"
                else -> domain
            }
    }
}
