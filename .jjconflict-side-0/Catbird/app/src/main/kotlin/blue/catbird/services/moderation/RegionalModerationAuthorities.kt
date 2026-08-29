package blue.catbird.services.moderation

import android.content.Context
import android.telephony.TelephonyManager
import java.util.Locale

object RegionalModerationAuthorities {
    const val BR_LABELER = "did:plc:ekitcvx7uwnauoqy5oest3hm" // Brazil
    const val DE_LABELER = "did:plc:r55ow3tocux5kafs5dq445fy" // Germany
    const val RU_LABELER = "did:plc:crm2agcxvvlj6hilnjdc4hox" // Russia
    const val GB_LABELER = "did:plc:gvkp7euswjjrctjmqwhhfzif" // United Kingdom
    const val AU_LABELER = "did:plc:dsynw7isrf2eqlhcjx3ffnmt" // Australia
    const val TR_LABELER = "did:plc:cquoj7aozvmkud2gifeinkda" // Turkey
    const val JP_LABELER = "did:plc:vhgppeyjwgrr37vm4v6ggd5a" // Japan
    const val ES_LABELER = "did:plc:zlbbuj5nov4ixhvgl3bj47em" // Spain
    const val PK_LABELER = "did:plc:zrp6a3tvprrsgawsbswbxu7m" // Pakistan
    const val IN_LABELER = "did:plc:srr4rdvgzkbx6t7fxqtt6j5t" // India
    const val EU_LABELER = "did:plc:z57lz5dhgz2dkjogoysm3vut" // EU members

    private val AUTHORITIES_BY_COUNTRY: Map<String, List<String>> = mapOf(
        "BR" to listOf(BR_LABELER),
        "RU" to listOf(RU_LABELER),
        "GB" to listOf(GB_LABELER),
        "AU" to listOf(AU_LABELER),
        "TR" to listOf(TR_LABELER),
        "JP" to listOf(JP_LABELER),
        "PK" to listOf(PK_LABELER),
        "IN" to listOf(IN_LABELER),

        // EU countries
        "AT" to listOf(EU_LABELER),
        "BE" to listOf(EU_LABELER),
        "BG" to listOf(EU_LABELER),
        "HR" to listOf(EU_LABELER),
        "CY" to listOf(EU_LABELER),
        "CZ" to listOf(EU_LABELER),
        "DK" to listOf(EU_LABELER),
        "EE" to listOf(EU_LABELER),
        "FI" to listOf(EU_LABELER),
        "FR" to listOf(EU_LABELER),
        "DE" to listOf(EU_LABELER, DE_LABELER),
        "GR" to listOf(EU_LABELER),
        "HU" to listOf(EU_LABELER),
        "IE" to listOf(EU_LABELER),
        "IT" to listOf(EU_LABELER),
        "LV" to listOf(EU_LABELER),
        "LT" to listOf(EU_LABELER),
        "LU" to listOf(EU_LABELER),
        "MT" to listOf(EU_LABELER),
        "NL" to listOf(EU_LABELER),
        "PL" to listOf(EU_LABELER),
        "PT" to listOf(EU_LABELER),
        "RO" to listOf(EU_LABELER),
        "SK" to listOf(EU_LABELER),
        "SI" to listOf(EU_LABELER),
        "ES" to listOf(EU_LABELER, ES_LABELER),
        "SE" to listOf(EU_LABELER),
    )

    private val ALL_REGIONAL_DIDS: Set<String> = AUTHORITIES_BY_COUNTRY.values.flatten().toSet()

    fun forCountry(iso2: String): List<String> {
        return AUTHORITIES_BY_COUNTRY[iso2.uppercase(Locale.ROOT)] ?: emptyList()
    }

    fun current(context: Context): List<String> {
        val telephonyManager = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val simCountry = telephonyManager?.simCountryIso?.takeIf { it.isNotBlank() }
        val networkCountry = telephonyManager?.networkCountryIso?.takeIf { it.isNotBlank() }
        val localeCountry = Locale.getDefault().country.takeIf { it.isNotBlank() }
        val country = simCountry ?: networkCountry ?: localeCountry ?: return emptyList()
        return forCountry(country)
    }

    fun isNonConfigurable(did: String): Boolean {
        return did == BSKY_MODERATION_DID || did in ALL_REGIONAL_DIDS
    }
}
