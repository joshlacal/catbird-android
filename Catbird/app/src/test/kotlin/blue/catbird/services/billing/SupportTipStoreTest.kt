package blue.catbird.services.billing

import android.app.Activity
import blue.catbird.data.lifecycle.MutableAppForegroundState
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SupportTipStoreTest {
    @Test
    fun loadProducts_sortsAscendingByPriceAndAppliesFallbackTitles() =
        runTest {
            val fakeClient =
                FakeSupportTipClient(
                    productsResult =
                        BillingOpResult.Success(
                            listOf(
                                SupportTipProduct(
                                    productId = SupportTipCatalog.EXTRA_LARGE,
                                    displayName = "",
                                    formattedPrice = "$49.99",
                                    priceAmountMicros = 49_990_000L,
                                ),
                                SupportTipProduct(
                                    productId = SupportTipCatalog.SMALL,
                                    displayName = SupportTipCatalog.SMALL,
                                    formattedPrice = "$4.99",
                                    priceAmountMicros = 4_990_000L,
                                ),
                                SupportTipProduct(
                                    productId = SupportTipCatalog.LARGE,
                                    displayName = "Large Tip",
                                    formattedPrice = "$19.99",
                                    priceAmountMicros = 19_990_000L,
                                ),
                                SupportTipProduct(
                                    productId = SupportTipCatalog.MEDIUM,
                                    displayName = "   ",
                                    formattedPrice = "$9.99",
                                    priceAmountMicros = 9_990_000L,
                                ),
                            ),
                        ),
                )
            val store = createStore(fakeClient)

            store.loadProducts()
            advanceUntilIdle()

            val products = store.uiState.value.products
            assertEquals(
                listOf(
                    SupportTipCatalog.SMALL,
                    SupportTipCatalog.MEDIUM,
                    SupportTipCatalog.LARGE,
                    SupportTipCatalog.EXTRA_LARGE,
                ),
                products.map { it.productId },
            )
            assertEquals(
                listOf("Small Support", "Medium Support", "Large Tip", "Extra Large Support"),
                products.map { it.displayName },
            )
            assertFalse(store.uiState.value.isLoading)
            assertNull(store.uiState.value.errorMessage)
        }

    @Test
    fun purchase_disablesConcurrentTaps_consumesVerifiedPurchase_andShowsThankYouOnce() =
        runTest {
            val fakeClient = FakeSupportTipClient()
            val store = createStore(fakeClient)
            val activity = mockk<Activity>(relaxed = true)

            store.start()
            advanceUntilIdle()

            store.purchase(activity, SupportTipCatalog.SMALL)
            // Concurrent tap while in progress must be ignored
            store.purchase(activity, SupportTipCatalog.MEDIUM)
            advanceUntilIdle()

            assertEquals(listOf(SupportTipCatalog.SMALL), fakeClient.launchedProductIds)
            assertEquals(SupportTipCatalog.SMALL, store.uiState.value.purchasingProductId)

            val purchase =
                SupportTipPurchase(
                    purchaseToken = "token-123",
                    productIds = listOf(SupportTipCatalog.SMALL),
                    state = SupportTipPurchaseState.PURCHASED,
                )
            fakeClient.emitPurchaseUpdate(
                PurchaseUpdateEvent(
                    responseCode = PurchaseUpdateEvent.RESPONSE_OK,
                    debugMessage = "OK",
                    purchases = listOf(purchase),
                ),
            )
            advanceUntilIdle()

            assertEquals(listOf("token-123"), fakeClient.consumedTokens)
            assertNull(store.uiState.value.purchasingProductId)
            assertEquals(
                SupportTipNotice.ThankYou(SupportTipStore.THANK_YOU_MESSAGE),
                store.uiState.value.statusNotice,
            )

            // Duplicate delivery of the same purchase token must not re-consume
            fakeClient.ownedPurchasesResult = BillingOpResult.Success(listOf(purchase))
            store.reconcilePendingPurchases()
            advanceUntilIdle()

            assertEquals(listOf("token-123"), fakeClient.consumedTokens)
        }

    @Test
    fun purchase_userCanceledClearsInProgressSilentlyWithoutError() =
        runTest {
            val fakeClient = FakeSupportTipClient()
            val store = createStore(fakeClient)
            val activity = mockk<Activity>(relaxed = true)

            store.start()
            advanceUntilIdle()

            store.purchase(activity, SupportTipCatalog.MEDIUM)
            advanceUntilIdle()
            assertEquals(SupportTipCatalog.MEDIUM, store.uiState.value.purchasingProductId)

            fakeClient.emitPurchaseUpdate(
                PurchaseUpdateEvent(
                    responseCode = PurchaseUpdateEvent.RESPONSE_USER_CANCELED,
                    debugMessage = "Canceled",
                    purchases = emptyList(),
                ),
            )
            advanceUntilIdle()

            assertNull(store.uiState.value.purchasingProductId)
            assertNull(store.uiState.value.errorMessage)
            assertNull(store.uiState.value.statusNotice)
            assertTrue(fakeClient.consumedTokens.isEmpty())
        }

    @Test
    fun pendingPurchase_showsPendingNoticeAndReconcilesOnForegroundResume() =
        runTest {
            val fakeClient = FakeSupportTipClient()
            val foregroundState = MutableAppForegroundState(initial = true)
            val store = createStore(fakeClient, foregroundState)
            val activity = mockk<Activity>(relaxed = true)

            store.start()
            advanceUntilIdle()

            store.purchase(activity, SupportTipCatalog.LARGE)
            advanceUntilIdle()

            fakeClient.emitPurchaseUpdate(
                PurchaseUpdateEvent(
                    responseCode = PurchaseUpdateEvent.RESPONSE_OK,
                    debugMessage = "Pending",
                    purchases =
                        listOf(
                            SupportTipPurchase(
                                purchaseToken = "token-pending",
                                productIds = listOf(SupportTipCatalog.LARGE),
                                state = SupportTipPurchaseState.PENDING,
                            ),
                        ),
                ),
            )
            advanceUntilIdle()

            assertNull(store.uiState.value.purchasingProductId)
            assertEquals(
                SupportTipNotice.Pending(SupportTipStore.PENDING_PURCHASE_MESSAGE),
                store.uiState.value.statusNotice,
            )
            assertTrue(fakeClient.consumedTokens.isEmpty())

            // App goes to background, purchase settles, app returns to foreground
            foregroundState.set(false)
            advanceUntilIdle()
            fakeClient.ownedPurchasesResult =
                BillingOpResult.Success(
                    listOf(
                        SupportTipPurchase(
                            purchaseToken = "token-pending",
                            productIds = listOf(SupportTipCatalog.LARGE),
                            state = SupportTipPurchaseState.PURCHASED,
                        ),
                    ),
                )
            foregroundState.set(true)
            advanceUntilIdle()

            assertEquals(listOf("token-pending"), fakeClient.consumedTokens)
            assertEquals(
                SupportTipNotice.ThankYou(SupportTipStore.THANK_YOU_MESSAGE),
                store.uiState.value.statusNotice,
            )
        }

    @Test
    fun loadProducts_errorThenRetrySucceeds() =
        runTest {
            val fakeClient =
                FakeSupportTipClient(
                    productsResult = BillingOpResult.Error(responseCode = 6, debugMessage = "Network error"),
                )
            val store = createStore(fakeClient)

            store.loadProducts()
            advanceUntilIdle()

            val errorState = store.uiState.value
            assertTrue(errorState.products.isEmpty())
            assertEquals(SupportTipStore.LOAD_ERROR_MESSAGE, errorState.errorMessage)

            fakeClient.productsResult =
                BillingOpResult.Success(
                    listOf(
                        SupportTipProduct(
                            productId = SupportTipCatalog.SMALL,
                            displayName = "Small Support",
                            formattedPrice = "$4.99",
                            priceAmountMicros = 4_990_000L,
                        ),
                    ),
                )
            store.refreshProducts()
            advanceUntilIdle()

            assertEquals(1, store.uiState.value.products.size)
            assertNull(store.uiState.value.errorMessage)
            assertFalse(store.uiState.value.isRefreshing)
        }

    @Test
    fun purchase_withNullActivitySetsErrorWithoutLaunchingBillingFlow() =
        runTest {
            val fakeClient = FakeSupportTipClient()
            val store = createStore(fakeClient)

            store.purchase(activity = null, productId = SupportTipCatalog.SMALL)
            advanceUntilIdle()

            assertTrue(fakeClient.launchedProductIds.isEmpty())
            assertEquals(SupportTipStore.MISSING_ACTIVITY_MESSAGE, store.uiState.value.errorMessage)
        }

    @Test
    fun itemAlreadyOwned_clearsPurchasingWhenReconcileFailsOrFindsNoTips() =
        runTest {
            val activity = mockk<Activity>(relaxed = true)

            // 1. Owned query returns empty list
            val emptyClient =
                FakeSupportTipClient(
                    launchResult = BillingOpResult.Error(PurchaseUpdateEvent.RESPONSE_ITEM_ALREADY_OWNED, "Owned"),
                    ownedPurchasesResult = BillingOpResult.Success(emptyList()),
                )
            val emptyStore = createStore(emptyClient)
            emptyStore.purchase(activity, SupportTipCatalog.SMALL)
            advanceUntilIdle()
            assertNull(emptyStore.uiState.value.purchasingProductId)
            assertFalse(emptyStore.uiState.value.isPurchasing)

            // 2. Owned query returns BillingUnavailable
            val unavailableClient =
                FakeSupportTipClient(
                    launchResult = BillingOpResult.Error(PurchaseUpdateEvent.RESPONSE_ITEM_ALREADY_OWNED, "Owned"),
                    ownedPurchasesResult = BillingOpResult.BillingUnavailable,
                )
            val unavailableStore = createStore(unavailableClient)
            unavailableStore.purchase(activity, SupportTipCatalog.MEDIUM)
            advanceUntilIdle()
            assertNull(unavailableStore.uiState.value.purchasingProductId)
            assertTrue(unavailableStore.uiState.value.isBillingUnavailable)
            assertEquals(SupportTipStore.BILLING_UNAVAILABLE_MESSAGE, unavailableStore.uiState.value.errorMessage)

            // 3. Owned query returns Error (via purchaseUpdates event too)
            val errorClient =
                FakeSupportTipClient(
                    ownedPurchasesResult = BillingOpResult.Error(responseCode = 6, debugMessage = "Transient"),
                )
            val errorStore = createStore(errorClient)
            errorStore.start()
            advanceUntilIdle()
            errorStore.purchase(activity, SupportTipCatalog.LARGE)
            advanceUntilIdle()
            errorClient.emitPurchaseUpdate(
                PurchaseUpdateEvent(
                    responseCode = PurchaseUpdateEvent.RESPONSE_ITEM_ALREADY_OWNED,
                    debugMessage = "Owned",
                    purchases = emptyList(),
                ),
            )
            advanceUntilIdle()
            assertNull(errorStore.uiState.value.purchasingProductId)
            assertEquals(SupportTipStore.PURCHASE_ERROR_MESSAGE, errorStore.uiState.value.errorMessage)
        }

    private fun TestScope.createStore(
        client: SupportTipClient,
        foregroundState: MutableAppForegroundState = MutableAppForegroundState(initial = true),
    ): SupportTipStore =
        SupportTipStore(
            client = client,
            appForegroundState = foregroundState,
            applicationScope = TestScope(StandardTestDispatcher(testScheduler)),
        )
}

internal class FakeSupportTipClient(
    var productsResult: BillingOpResult<List<SupportTipProduct>> = BillingOpResult.Success(emptyList()),
    var ownedPurchasesResult: BillingOpResult<List<SupportTipPurchase>> = BillingOpResult.Success(emptyList()),
    var launchResult: BillingOpResult<Unit> = BillingOpResult.Success(Unit),
    var consumeResult: BillingOpResult<Unit> = BillingOpResult.Success(Unit),
) : SupportTipClient {
    private val updates = MutableSharedFlow<PurchaseUpdateEvent>(extraBufferCapacity = 16)
    override val purchaseUpdates: Flow<PurchaseUpdateEvent> = updates

    val launchedProductIds = mutableListOf<String>()
    val consumedTokens = mutableListOf<String>()
    var queryProductsCount = 0

    override suspend fun queryProducts(productIds: List<String>): BillingOpResult<List<SupportTipProduct>> {
        queryProductsCount += 1
        return productsResult
    }

    override suspend fun queryOwnedPurchases(): BillingOpResult<List<SupportTipPurchase>> = ownedPurchasesResult

    override suspend fun launchPurchaseFlow(
        activity: Activity,
        productId: String,
    ): BillingOpResult<Unit> {
        launchedProductIds.add(productId)
        return launchResult
    }

    override suspend fun consumePurchase(purchaseToken: String): BillingOpResult<Unit> {
        consumedTokens.add(purchaseToken)
        return consumeResult
    }

    fun emitPurchaseUpdate(event: PurchaseUpdateEvent) {
        updates.tryEmit(event)
    }
}
