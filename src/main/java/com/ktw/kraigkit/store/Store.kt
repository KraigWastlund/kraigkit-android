package com.ktw.kraigkit.store

/**
 * KraigStoreKit stand-in (Play Billing): product load, purchase, entitlements, restore,
 * pending purchases. Product ids are always supplied by the host; prices always come from the store.
 */
data class StoreConfig(
    /** One-time unlocks (entitlements). */
    val nonConsumableProductIds: Set<String> = emptySet(),
    /** Repeatable purchases (e.g. tips). */
    val consumableProductIds: Set<String> = emptySet(),
    /**
     * Auto-renewing Play subscriptions (`SUBS`). Ids and types always come from the host;
     * this set is empty by default.
     */
    val subscriptionProductIds: Set<String> = emptySet(),
) {
    init {
        val overlap = nonConsumableProductIds intersect consumableProductIds
        require(overlap.isEmpty()) { "Product ids cannot be both consumable and non-consumable: $overlap" }
        val inAppAndSub = (nonConsumableProductIds + consumableProductIds) intersect subscriptionProductIds
        require(inAppAndSub.isEmpty()) { "Product ids cannot be both in-app and subscription: $inAppAndSub" }
        require(allProductIds.none { it.isBlank() }) { "Blank product id" }
    }

    val allProductIds: Set<String>
        get() = nonConsumableProductIds + consumableProductIds + subscriptionProductIds

    /** One-time unlocks and subscriptions: owned while Play says they are active. */
    val entitlementProductIds: Set<String>
        get() = nonConsumableProductIds + subscriptionProductIds
}

/** A loaded product. [localizedPrice] is the store's formatted price; never hardcode amounts. */
data class StoreProduct(
    val productId: String,
    val title: String,
    val localizedPrice: String,
)

sealed interface PurchaseResult {
    data class Purchased(val productId: String) : PurchaseResult
    /** Awaiting approval / payment; resolves when the store reports ownership. */
    data class Pending(val productId: String) : PurchaseResult
    data object Cancelled : PurchaseResult
    data class Failed(val reason: String) : PurchaseResult
}

/**
 * iOS KraigStoreKit `StoreTransactionUpdate`: something the store reported on its own, outside a
 * purchase the host started: a pending purchase approved, a refund / revoke ([isActive] false), a
 * purchase on another device, a redeemed code.
 */
data class StoreTransactionUpdate(val productId: String, val isActive: Boolean)

/** The store couldn't be reached or doesn't support the request (offline, no billing yet). */
class StoreUnavailableException(message: String) : Exception(message)

interface StoreClient {
    /** The products the store knows, with their localized prices. Throws when the store is unreachable. */
    suspend fun loadProducts(): List<StoreProduct>
    suspend fun purchase(productId: String): PurchaseResult
    /** Re-queries owned items (Android's Restore Purchases). Throws when the store is unreachable. */
    suspend fun restore(): Set<String>
    val ownedProductIds: Set<String>
    val pendingProductIds: Set<String>

    /**
     * iOS `currentEntitlements`: the non-consumables owned now, without a sync; null when the store
     * can't say (the host keeps its cached answer).
     */
    suspend fun currentEntitlements(): Set<String>? = ownedProductIds

    /** Starts delivering [StoreTransactionUpdate]s to [onUpdate] (one listener; a new call replaces it). */
    fun observeTransactions(onUpdate: suspend (StoreTransactionUpdate) -> Unit) {}

    /**
     * iOS `presentOfferCodeRedemption`: opens the store's own code-redemption flow and returns when
     * it closes. A redeemed product arrives as a [StoreTransactionUpdate] and in the entitlements.
     * Throws [StoreUnavailableException] if the flow can't open.
     */
    suspend fun presentCodeRedemption() {
        throw StoreUnavailableException("code redemption is not supported by this store")
    }
}

/**
 * The store when there is none: no products (the host shows its placeholder price), every
 * purchase fails, Restore and code redemption can't reach anything, and the entitlements are
 * unknown (so the host's cached ownership stands). [PlayBillingStoreClient] is the real one ([A23]).
 */
object UnavailableStoreClient : StoreClient {
    override suspend fun loadProducts(): List<StoreProduct> = throw StoreUnavailableException("no store")
    override suspend fun purchase(productId: String): PurchaseResult = PurchaseResult.Failed("no store")
    override suspend fun restore(): Set<String> = throw StoreUnavailableException("no store")
    override val ownedProductIds: Set<String> get() = emptySet()
    override val pendingProductIds: Set<String> get() = emptySet()
    override suspend fun currentEntitlements(): Set<String>? = null
}

/**
 * iOS KraigStoreKit `FakeStoreBackend`: an in-memory store for tests and the host's debug
 * builds. Products and prices are whatever the caller sets (localized strings, never computed
 * here); purchases go through at once unless the next one is scripted ([setNextPurchaseResult]) or
 * [sendsPurchasesToApproval] is on; [approve] / [revoke] / [redeemedProductId] play the store
 * reporting on its own.
 */
class FakeStoreClient : StoreClient {
    private val products = LinkedHashMap<String, StoreProduct>()
    private val consumables = mutableSetOf<String>()
    private val entitled = linkedSetOf<String>()
    private val pending = linkedSetOf<String>()
    private val scripted = mutableMapOf<String, PurchaseResult>()
    private var listener: (suspend (StoreTransactionUpdate) -> Unit)? = null

    /** [loadProducts] throws (offline). */
    var failsProductLoad: Boolean = false

    /** [restore] throws (offline). */
    var failsRestore: Boolean = false

    /** [presentCodeRedemption] throws (the flow couldn't open). */
    var failsCodeRedemption: Boolean = false

    /** Every purchase from now on waits for approval (iOS Ask to Buy; Play's pending purchases). */
    var sendsPurchasesToApproval: Boolean = false

    /** The product a code entered in the fake redemption flow unlocks (consumed by one redemption). */
    var redeemedProductId: String? = null

    /** Product ids in the order purchases were asked for. */
    val purchaseRequests: MutableList<String> = mutableListOf()

    fun setProduct(product: StoreProduct, entitled: Boolean = false, consumable: Boolean = false) {
        products[product.productId] = product
        if (consumable) consumables += product.productId else consumables -= product.productId
        if (entitled && !consumable) this.entitled += product.productId else this.entitled -= product.productId
    }

    /** Scripts only the next purchase of [productId] (iOS KraigKit 0.2.1+). */
    fun setNextPurchaseResult(productId: String, result: PurchaseResult) {
        scripted[productId] = result
    }

    override suspend fun loadProducts(): List<StoreProduct> {
        if (failsProductLoad) throw StoreUnavailableException("fake store offline")
        return products.values.toList()
    }

    override suspend fun purchase(productId: String): PurchaseResult {
        purchaseRequests += productId
        if (productId !in products) return PurchaseResult.Failed("unknown product $productId")
        val result = scripted.remove(productId)
            ?: if (sendsPurchasesToApproval) PurchaseResult.Pending(productId) else PurchaseResult.Purchased(productId)
        when (result) {
            is PurchaseResult.Purchased -> {
                pending -= productId
                if (productId !in consumables) entitled += productId
            }
            is PurchaseResult.Pending -> pending += productId
            else -> Unit
        }
        return result
    }

    override suspend fun restore(): Set<String> {
        if (failsRestore) throw StoreUnavailableException("fake store offline")
        return entitled.toSet()
    }

    override val ownedProductIds: Set<String> get() = entitled.toSet()
    override val pendingProductIds: Set<String> get() = pending.toSet()

    override suspend fun currentEntitlements(): Set<String> = entitled.toSet()

    override fun observeTransactions(onUpdate: suspend (StoreTransactionUpdate) -> Unit) {
        listener = onUpdate
    }

    /** The purchase waiting for [productId] is approved (or it was bought elsewhere): owned, and reported. */
    suspend fun approve(productId: String) {
        pending -= productId
        if (productId !in consumables) entitled += productId
        listener?.invoke(StoreTransactionUpdate(productId, isActive = true))
    }

    /** [productId] is refunded or revoked: no longer owned, and reported. */
    suspend fun revoke(productId: String) {
        entitled -= productId
        listener?.invoke(StoreTransactionUpdate(productId, isActive = false))
    }

    override suspend fun presentCodeRedemption() {
        if (failsCodeRedemption) throw StoreUnavailableException("fake redemption flow failed")
        val id = redeemedProductId ?: return
        redeemedProductId = null
        approve(id)
    }
}
