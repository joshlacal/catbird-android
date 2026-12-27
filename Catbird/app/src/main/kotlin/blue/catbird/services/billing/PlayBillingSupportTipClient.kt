package blue.catbird.services.billing

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ConsumeParams
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

class PlayBillingSupportTipClient(
    private val context: Context,
    private val mainDispatcher: CoroutineDispatcher,
) : SupportTipClient {
    private val connectionMutex = Mutex()
    private val cachedProductDetails = ConcurrentHashMap<String, ProductDetails>()
    private val purchaseUpdatesFlow = MutableSharedFlow<PurchaseUpdateEvent>(extraBufferCapacity = 16)

    override val purchaseUpdates: Flow<PurchaseUpdateEvent> = purchaseUpdatesFlow.asSharedFlow()

    private val purchasesUpdatedListener =
        PurchasesUpdatedListener { billingResult, purchases ->
            val mappedPurchases =
                purchases
                    .orEmpty()
                    .map { it.toSupportTipPurchase() }
            purchaseUpdatesFlow.tryEmit(
                PurchaseUpdateEvent(
                    responseCode = billingResult.responseCode,
                    debugMessage = billingResult.debugMessage,
                    purchases = mappedPurchases,
                ),
            )
        }

    private val billingClient: BillingClient by lazy {
        BillingClient
            .newBuilder(context)
            .setListener(purchasesUpdatedListener)
            .enablePendingPurchases(
                PendingPurchasesParams
                    .newBuilder()
                    .enableOneTimeProducts()
                    .build(),
            ).enableAutoServiceReconnection()
            .build()
    }

    override suspend fun queryProducts(productIds: List<String>): BillingOpResult<List<SupportTipProduct>> {
        if (productIds.isEmpty()) return BillingOpResult.Success(emptyList())
        return ensureConnected() ?: queryProductDetailsInternal(productIds)
    }

    private suspend fun queryProductDetailsInternal(productIds: List<String>): BillingOpResult<List<SupportTipProduct>> {
        val productList =
            productIds.map { id ->
                QueryProductDetailsParams.Product
                    .newBuilder()
                    .setProductId(id)
                    .setProductType(BillingClient.ProductType.INAPP)
                    .build()
            }
        val params =
            QueryProductDetailsParams
                .newBuilder()
                .setProductList(productList)
                .build()

        return suspendCancellableCoroutine { continuation ->
            billingClient.queryProductDetailsAsync(params) { billingResult, queryProductDetailsResult ->
                if (!continuation.isActive) return@queryProductDetailsAsync
                val code = billingResult.responseCode
                if (code != BillingClient.BillingResponseCode.OK) {
                    continuation.resume(billingResult.toFailureResult())
                    return@queryProductDetailsAsync
                }

                val products =
                    queryProductDetailsResult.productDetailsList
                        .mapNotNull { details ->
                            val offer = details.oneTimePurchaseOfferDetails ?: return@mapNotNull null
                            cachedProductDetails[details.productId] = details
                            val rawName = details.name.ifBlank { details.title }
                            SupportTipProduct(
                                productId = details.productId,
                                displayName = SupportTipCatalog.resolveDisplayTitle(details.productId, rawName),
                                formattedPrice = offer.formattedPrice,
                                priceAmountMicros = offer.priceAmountMicros,
                            )
                        }
                continuation.resume(BillingOpResult.Success(products))
            }
        }
    }

    override suspend fun queryOwnedPurchases(): BillingOpResult<List<SupportTipPurchase>> {
        val connectError = ensureConnected()
        if (connectError != null) return connectError

        val params =
            QueryPurchasesParams
                .newBuilder()
                .setProductType(BillingClient.ProductType.INAPP)
                .build()

        return suspendCancellableCoroutine { continuation ->
            billingClient.queryPurchasesAsync(params) { billingResult, purchases ->
                if (!continuation.isActive) return@queryPurchasesAsync
                if (billingResult.responseCode != BillingClient.BillingResponseCode.OK) {
                    continuation.resume(billingResult.toFailureResult())
                    return@queryPurchasesAsync
                }
                continuation.resume(
                    BillingOpResult.Success(purchases.map { it.toSupportTipPurchase() }),
                )
            }
        }
    }

    override suspend fun launchPurchaseFlow(
        activity: Activity,
        productId: String,
    ): BillingOpResult<Unit> {
        val connectError = ensureConnected()
        if (connectError != null) return connectError

        return when (val detailsResult = resolveProductDetails(productId)) {
            is BillingOpResult.Success -> launchBillingFlowForDetails(activity, detailsResult.value)
            else -> detailsResult.asUnitFailure()
        }
    }

    private suspend fun resolveProductDetails(productId: String): BillingOpResult<ProductDetails> {
        val cached = cachedProductDetails[productId]
        if (cached != null) return BillingOpResult.Success(cached)

        val reload = queryProducts(listOf(productId))
        return if (reload !is BillingOpResult.Success) {
            when (reload) {
                is BillingOpResult.UserCanceled -> BillingOpResult.UserCanceled
                is BillingOpResult.BillingUnavailable -> BillingOpResult.BillingUnavailable
                is BillingOpResult.Error -> reload
            }
        } else {
            val refreshed = cachedProductDetails[productId]
            if (refreshed != null) {
                BillingOpResult.Success(refreshed)
            } else {
                BillingOpResult.Error(
                    responseCode = BillingClient.BillingResponseCode.ITEM_UNAVAILABLE,
                    debugMessage = "Product details unavailable for $productId",
                )
            }
        }
    }

    private suspend fun launchBillingFlowForDetails(
        activity: Activity,
        details: ProductDetails,
    ): BillingOpResult<Unit> {
        val productDetailsParams =
            BillingFlowParams.ProductDetailsParams
                .newBuilder()
                .setProductDetails(details)
                .build()
        val flowParams =
            BillingFlowParams
                .newBuilder()
                .setProductDetailsParamsList(listOf(productDetailsParams))
                .build()

        val result =
            withContext(mainDispatcher) {
                billingClient.launchBillingFlow(activity, flowParams)
            }
        return if (result.responseCode == BillingClient.BillingResponseCode.OK) {
            BillingOpResult.Success(Unit)
        } else {
            result.toFailureResult()
        }
    }

    override suspend fun consumePurchase(purchaseToken: String): BillingOpResult<Unit> {
        val connectError = ensureConnected()
        if (connectError != null) return connectError

        val params =
            ConsumeParams
                .newBuilder()
                .setPurchaseToken(purchaseToken)
                .build()

        return suspendCancellableCoroutine { continuation ->
            billingClient.consumeAsync(params) { billingResult, _ ->
                if (!continuation.isActive) return@consumeAsync
                when (billingResult.responseCode) {
                    BillingClient.BillingResponseCode.OK,
                    BillingClient.BillingResponseCode.ITEM_NOT_OWNED,
                    -> continuation.resume(BillingOpResult.Success(Unit))
                    else -> continuation.resume(billingResult.toFailureResult())
                }
            }
        }
    }

    private suspend fun ensureConnected(): BillingOpResult<Nothing>? =
        connectionMutex.withLock {
            if (billingClient.isReady) return@withLock null
            suspendCancellableCoroutine { continuation ->
                try {
                    billingClient.startConnection(
                        object : BillingClientStateListener {
                            override fun onBillingSetupFinished(billingResult: BillingResult) {
                                if (!continuation.isActive) return
                                if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                                    continuation.resume(null)
                                } else {
                                    Timber.w(
                                        "Play Billing setup failed: code=%d msg=%s",
                                        billingResult.responseCode,
                                        billingResult.debugMessage,
                                    )
                                    continuation.resume(billingResult.toFailureResult())
                                }
                            }

                            override fun onBillingServiceDisconnected() {
                                Timber.d("Play Billing service disconnected")
                                if (continuation.isActive) {
                                    continuation.resume(
                                        BillingOpResult.Error(
                                            responseCode = BillingClient.BillingResponseCode.SERVICE_DISCONNECTED,
                                            debugMessage = "Billing service disconnected",
                                        ),
                                    )
                                }
                            }
                        },
                    )
                } catch (e: IllegalStateException) {
                    Timber.w(e, "Unable to start Google Play Billing connection")
                    if (continuation.isActive) {
                        continuation.resume(BillingOpResult.BillingUnavailable)
                    }
                } catch (e: SecurityException) {
                    Timber.w(e, "Google Play Billing permission or service unavailable")
                    if (continuation.isActive) {
                        continuation.resume(BillingOpResult.BillingUnavailable)
                    }
                }
            }
        }

    private fun Purchase.toSupportTipPurchase(): SupportTipPurchase =
        SupportTipPurchase(
            purchaseToken = purchaseToken,
            productIds = products.toList(),
            state =
                when (purchaseState) {
                    Purchase.PurchaseState.PURCHASED -> SupportTipPurchaseState.PURCHASED
                    Purchase.PurchaseState.PENDING -> SupportTipPurchaseState.PENDING
                    else -> SupportTipPurchaseState.UNSPECIFIED
                },
            isAcknowledged = isAcknowledged,
        )

    private fun BillingResult.toFailureResult(): BillingOpResult<Nothing> =
        when (responseCode) {
            BillingClient.BillingResponseCode.USER_CANCELED -> BillingOpResult.UserCanceled
            BillingClient.BillingResponseCode.BILLING_UNAVAILABLE,
            BillingClient.BillingResponseCode.FEATURE_NOT_SUPPORTED,
            -> BillingOpResult.BillingUnavailable
            else ->
                BillingOpResult.Error(
                    responseCode = responseCode,
                    debugMessage = debugMessage,
                )
        }

    private fun <T> BillingOpResult<T>.asUnitFailure(): BillingOpResult<Unit> =
        when (this) {
            is BillingOpResult.Success -> BillingOpResult.Success(Unit)
            is BillingOpResult.UserCanceled -> BillingOpResult.UserCanceled
            is BillingOpResult.BillingUnavailable -> BillingOpResult.BillingUnavailable
            is BillingOpResult.Error -> this
        }
}
