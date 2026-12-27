package blue.catbird.services.billing

import android.app.Activity
import kotlinx.coroutines.flow.Flow

object SupportTipCatalog {
    const val SMALL = "blue.catbird.support.onetime.small"
    const val MEDIUM = "blue.catbird.support.onetime.medium"
    const val LARGE = "blue.catbird.support.onetime.large"
    const val EXTRA_LARGE = "blue.catbird.support.onetime.extralarge"

    val ALL_PRODUCT_IDS: List<String> =
        listOf(
            SMALL,
            MEDIUM,
            LARGE,
            EXTRA_LARGE,
        )

    private val fallbackTitles: Map<String, String> =
        mapOf(
            SMALL to "Small Support",
            MEDIUM to "Medium Support",
            LARGE to "Large Support",
            EXTRA_LARGE to "Extra Large Support",
        )

    private val sortRank: Map<String, Int> =
        ALL_PRODUCT_IDS.withIndex().associate { (index, id) -> id to index }

    fun fallbackTitle(productId: String): String = fallbackTitles[productId] ?: "Support Catbird"

    fun resolveDisplayTitle(
        productId: String,
        rawTitle: String?,
    ): String {
        val candidate = rawTitle?.trim().orEmpty()
        if (candidate.isBlank() || candidate.equals(productId, ignoreCase = true)) {
            return fallbackTitle(productId)
        }
        return candidate
    }

    fun catalogOrder(productId: String): Int = sortRank[productId] ?: Int.MAX_VALUE
}

data class SupportTipProduct(
    val productId: String,
    val displayName: String,
    val formattedPrice: String,
    val priceAmountMicros: Long,
)

enum class SupportTipPurchaseState {
    PURCHASED,
    PENDING,
    UNSPECIFIED,
}

data class SupportTipPurchase(
    val purchaseToken: String,
    val productIds: List<String>,
    val state: SupportTipPurchaseState,
    val isAcknowledged: Boolean = false,
)

sealed interface BillingOpResult<out T> {
    data class Success<T>(
        val value: T,
    ) : BillingOpResult<T>

    data object UserCanceled : BillingOpResult<Nothing>

    data object BillingUnavailable : BillingOpResult<Nothing>

    data class Error(
        val responseCode: Int,
        val debugMessage: String,
    ) : BillingOpResult<Nothing>
}

data class PurchaseUpdateEvent(
    val responseCode: Int,
    val debugMessage: String,
    val purchases: List<SupportTipPurchase>,
) {
    companion object {
        const val RESPONSE_OK = 0
        const val RESPONSE_USER_CANCELED = 1
        const val RESPONSE_BILLING_UNAVAILABLE = 3
        const val RESPONSE_ITEM_ALREADY_OWNED = 7
    }
}

interface SupportTipClient {
    val purchaseUpdates: Flow<PurchaseUpdateEvent>

    suspend fun queryProducts(productIds: List<String>): BillingOpResult<List<SupportTipProduct>>

    suspend fun queryOwnedPurchases(): BillingOpResult<List<SupportTipPurchase>>

    suspend fun launchPurchaseFlow(
        activity: Activity,
        productId: String,
    ): BillingOpResult<Unit>

    suspend fun consumePurchase(purchaseToken: String): BillingOpResult<Unit>
}
