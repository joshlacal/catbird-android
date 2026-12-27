package blue.catbird.services.billing

import android.app.Activity
import blue.catbird.data.lifecycle.AppForegroundState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean

sealed interface SupportTipNotice {
    data class ThankYou(
        val message: String,
    ) : SupportTipNotice

    data class Pending(
        val message: String,
    ) : SupportTipNotice
}

data class SupportTipUiState(
    val products: List<SupportTipProduct> = emptyList(),
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val purchasingProductId: String? = null,
    val isBillingUnavailable: Boolean = false,
    val errorMessage: String? = null,
    val statusNotice: SupportTipNotice? = null,
) {
    val isPurchasing: Boolean
        get() = purchasingProductId != null
}

class SupportTipStore(
    private val client: SupportTipClient,
    private val appForegroundState: AppForegroundState,
    private val applicationScope: CoroutineScope,
) {
    private val started = AtomicBoolean(false)
    private val tokenMutex = Mutex()
    private val inFlightPurchaseTokens = mutableSetOf<String>()
    private val consumedPurchaseTokens = mutableSetOf<String>()

    private val _uiState = MutableStateFlow(SupportTipUiState())
    val uiState: StateFlow<SupportTipUiState> = _uiState.asStateFlow()

    fun start() {
        if (!started.compareAndSet(false, true)) return

        applicationScope.launch {
            client.purchaseUpdates.collect { event ->
                handlePurchaseUpdate(event)
            }
        }

        applicationScope.launch {
            appForegroundState.isForegrounded
                .drop(1)
                .collect { isForegrounded ->
                    if (isForegrounded) {
                        reconcilePendingPurchases()
                    }
                }
        }

        applicationScope.launch {
            reconcilePendingPurchases()
        }
    }

    fun ensureProductsLoaded() {
        val current = _uiState.value
        if (current.products.isNotEmpty() || current.isLoading || current.isRefreshing) return
        loadProducts(isRefresh = false)
    }

    fun refreshProducts() {
        loadProducts(isRefresh = true)
    }

    fun loadProducts(isRefresh: Boolean = false) {
        val current = _uiState.value
        if (current.isLoading || current.isRefreshing) return

        _uiState.update {
            it.copy(
                isLoading = !isRefresh,
                isRefreshing = isRefresh,
                errorMessage = null,
            )
        }

        applicationScope.launch {
            applyProductsResult(client.queryProducts(SupportTipCatalog.ALL_PRODUCT_IDS))
        }
    }

    private fun applyProductsResult(result: BillingOpResult<List<SupportTipProduct>>) {
        when (result) {
            is BillingOpResult.Success -> {
                val normalized = normalizeTipProducts(result.value)
                _uiState.update {
                    it.copy(
                        products = normalized,
                        isLoading = false,
                        isRefreshing = false,
                        isBillingUnavailable = false,
                        errorMessage = if (normalized.isEmpty()) UNAVAILABLE_CATALOG_MESSAGE else null,
                    )
                }
            }

            is BillingOpResult.BillingUnavailable -> {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        isBillingUnavailable = true,
                        errorMessage = BILLING_UNAVAILABLE_MESSAGE,
                    )
                }
            }

            is BillingOpResult.UserCanceled -> {
                _uiState.update { it.copy(isLoading = false, isRefreshing = false) }
            }

            is BillingOpResult.Error -> {
                Timber.w("Failed to load tip products: code=%d msg=%s", result.responseCode, result.debugMessage)
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = LOAD_ERROR_MESSAGE,
                    )
                }
            }
        }
    }

    fun purchase(
        activity: Activity?,
        productId: String,
    ) {
        if (_uiState.value.purchasingProductId != null) return

        if (activity == null) {
            _uiState.update {
                it.copy(errorMessage = MISSING_ACTIVITY_MESSAGE)
            }
            return
        }

        _uiState.update {
            it.copy(
                purchasingProductId = productId,
                errorMessage = null,
                statusNotice = null,
            )
        }

        applicationScope.launch {
            when (val result = client.launchPurchaseFlow(activity, productId)) {
                is BillingOpResult.Success -> {
                    // Purchase completion arrives via client.purchaseUpdates
                }

                is BillingOpResult.UserCanceled -> {
                    _uiState.update { it.copy(purchasingProductId = null) }
                }

                is BillingOpResult.BillingUnavailable -> {
                    _uiState.update {
                        it.copy(
                            purchasingProductId = null,
                            isBillingUnavailable = true,
                            errorMessage = BILLING_UNAVAILABLE_MESSAGE,
                        )
                    }
                }

                is BillingOpResult.Error -> {
                    Timber.w(
                        "Failed to launch tip purchase flow: code=%d msg=%s",
                        result.responseCode,
                        result.debugMessage,
                    )
                    if (result.responseCode == PurchaseUpdateEvent.RESPONSE_ITEM_ALREADY_OWNED) {
                        reconcilePendingPurchases(fromPurchaseFlow = true)
                    } else {
                        _uiState.update {
                            it.copy(
                                purchasingProductId = null,
                                errorMessage = PURCHASE_ERROR_MESSAGE,
                            )
                        }
                    }
                }
            }
        }
    }

    suspend fun reconcilePendingPurchases(fromPurchaseFlow: Boolean = false) {
        when (val result = client.queryOwnedPurchases()) {
            is BillingOpResult.Success -> {
                val tipPurchases = result.value.filter { it.isSupportTipPurchase() }
                for (purchase in tipPurchases) {
                    processPurchase(purchase)
                }
                if (fromPurchaseFlow && tipPurchases.isEmpty()) {
                    _uiState.update { it.copy(purchasingProductId = null) }
                }
            }

            is BillingOpResult.BillingUnavailable -> {
                Timber.d("Skipping startup tip reconciliation: Google Play Billing unavailable")
                if (fromPurchaseFlow) {
                    _uiState.update {
                        it.copy(
                            purchasingProductId = null,
                            isBillingUnavailable = true,
                            errorMessage = BILLING_UNAVAILABLE_MESSAGE,
                        )
                    }
                }
            }

            is BillingOpResult.UserCanceled -> {
                if (fromPurchaseFlow) {
                    _uiState.update { it.copy(purchasingProductId = null) }
                }
            }

            is BillingOpResult.Error -> {
                Timber.w(
                    "Failed to query owned tip purchases: code=%d msg=%s",
                    result.responseCode,
                    result.debugMessage,
                )
                if (fromPurchaseFlow) {
                    _uiState.update {
                        it.copy(
                            purchasingProductId = null,
                            errorMessage = PURCHASE_ERROR_MESSAGE,
                        )
                    }
                }
            }
        }
    }

    private suspend fun handlePurchaseUpdate(event: PurchaseUpdateEvent) {
        when (event.responseCode) {
            PurchaseUpdateEvent.RESPONSE_OK -> {
                val tipPurchases = event.purchases.filter { it.isSupportTipPurchase() }
                if (tipPurchases.isEmpty()) {
                    _uiState.update { it.copy(purchasingProductId = null) }
                    return
                }
                for (purchase in tipPurchases) {
                    processPurchase(purchase)
                }
            }

            PurchaseUpdateEvent.RESPONSE_USER_CANCELED -> {
                _uiState.update { it.copy(purchasingProductId = null) }
            }

            PurchaseUpdateEvent.RESPONSE_BILLING_UNAVAILABLE -> {
                _uiState.update {
                    it.copy(
                        purchasingProductId = null,
                        isBillingUnavailable = true,
                        errorMessage = BILLING_UNAVAILABLE_MESSAGE,
                    )
                }
            }

            PurchaseUpdateEvent.RESPONSE_ITEM_ALREADY_OWNED -> {
                reconcilePendingPurchases(fromPurchaseFlow = true)
            }

            else -> {
                Timber.w(
                    "Tip purchase update error: code=%d msg=%s",
                    event.responseCode,
                    event.debugMessage,
                )
                _uiState.update {
                    it.copy(
                        purchasingProductId = null,
                        errorMessage = PURCHASE_ERROR_MESSAGE,
                    )
                }
            }
        }
    }

    private suspend fun processPurchase(purchase: SupportTipPurchase) {
        when (purchase.state) {
            SupportTipPurchaseState.PURCHASED -> consumeIfNotHandled(purchase)
            SupportTipPurchaseState.PENDING -> {
                _uiState.update {
                    it.copy(
                        purchasingProductId = null,
                        errorMessage = null,
                        statusNotice = SupportTipNotice.Pending(PENDING_PURCHASE_MESSAGE),
                    )
                }
            }

            SupportTipPurchaseState.UNSPECIFIED -> {
                _uiState.update { it.copy(purchasingProductId = null) }
            }
        }
    }

    private suspend fun consumeIfNotHandled(purchase: SupportTipPurchase) {
        val token = purchase.purchaseToken
        if (token.isBlank()) {
            _uiState.update { it.copy(purchasingProductId = null) }
            return
        }

        val shouldConsume =
            tokenMutex.withLock {
                if (token in consumedPurchaseTokens || token in inFlightPurchaseTokens) {
                    false
                } else {
                    inFlightPurchaseTokens.add(token)
                    true
                }
            }
        if (!shouldConsume) {
            _uiState.update { it.copy(purchasingProductId = null) }
            return
        }

        applyConsumeResult(token, client.consumePurchase(token))
    }

    private suspend fun applyConsumeResult(
        token: String,
        result: BillingOpResult<Unit>,
    ) {
        when (result) {
            is BillingOpResult.Success -> {
                tokenMutex.withLock {
                    inFlightPurchaseTokens.remove(token)
                    consumedPurchaseTokens.add(token)
                }
                _uiState.update {
                    it.copy(
                        purchasingProductId = null,
                        errorMessage = null,
                        statusNotice = SupportTipNotice.ThankYou(THANK_YOU_MESSAGE),
                    )
                }
            }

            is BillingOpResult.UserCanceled -> {
                tokenMutex.withLock { inFlightPurchaseTokens.remove(token) }
                _uiState.update { it.copy(purchasingProductId = null) }
            }

            is BillingOpResult.BillingUnavailable -> {
                tokenMutex.withLock { inFlightPurchaseTokens.remove(token) }
                _uiState.update {
                    it.copy(
                        purchasingProductId = null,
                        isBillingUnavailable = true,
                        errorMessage = BILLING_UNAVAILABLE_MESSAGE,
                    )
                }
            }

            is BillingOpResult.Error -> {
                tokenMutex.withLock { inFlightPurchaseTokens.remove(token) }
                Timber.w("Failed to consume tip purchase: code=%d msg=%s", result.responseCode, result.debugMessage)
                _uiState.update {
                    it.copy(
                        purchasingProductId = null,
                        errorMessage = CONSUME_ERROR_MESSAGE,
                    )
                }
            }
        }
    }

    companion object {
        const val THANK_YOU_MESSAGE = "Thank you for supporting Catbird!"
        const val PENDING_PURCHASE_MESSAGE =
            "Your tip is pending Google Play confirmation. It will finish automatically once approved."
        const val BILLING_UNAVAILABLE_MESSAGE =
            "Google Play Billing is unavailable on this device right now."
        const val UNAVAILABLE_CATALOG_MESSAGE =
            "Tip options are currently unavailable. Pull to refresh or try again later."
        const val LOAD_ERROR_MESSAGE =
            "Couldn't load tip options from Google Play. Please try again."
        const val PURCHASE_ERROR_MESSAGE =
            "We couldn't complete that tip right now. Please try again."
        const val CONSUME_ERROR_MESSAGE =
            "We couldn't finish processing your tip. It will retry automatically when you return."
        const val MISSING_ACTIVITY_MESSAGE =
            "Unable to open Google Play Billing from this screen."
    }
}

private fun normalizeTipProducts(products: List<SupportTipProduct>): List<SupportTipProduct> {
    val catalogIds = SupportTipCatalog.ALL_PRODUCT_IDS.toSet()
    return products
        .filter { it.productId in catalogIds }
        .map { product ->
            product.copy(
                displayName = SupportTipCatalog.resolveDisplayTitle(product.productId, product.displayName),
            )
        }.sortedWith(
            compareBy<SupportTipProduct> { it.priceAmountMicros }
                .thenBy { SupportTipCatalog.catalogOrder(it.productId) },
        )
}

private fun SupportTipPurchase.isSupportTipPurchase(): Boolean {
    val catalogIds = SupportTipCatalog.ALL_PRODUCT_IDS.toSet()
    return productIds.any { it in catalogIds }
}
