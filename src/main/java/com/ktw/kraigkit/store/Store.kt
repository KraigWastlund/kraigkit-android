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
) {
    init {
        val overlap = nonConsumableProductIds intersect consumableProductIds
        require(overlap.isEmpty()) { "Product ids cannot be both consumable and non-consumable: $overlap" }
        require((nonConsumableProductIds + consumableProductIds).none { it.isBlank() }) { "Blank product id" }
    }

    val allProductIds: Set<String> get() = nonConsumableProductIds + consumableProductIds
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

interface StoreClient {
    suspend fun loadProducts(): List<StoreProduct>
    suspend fun purchase(productId: String): PurchaseResult
    /** Re-queries owned items (Android's Restore Purchases). */
    suspend fun restore(): Set<String>
    val ownedProductIds: Set<String>
    val pendingProductIds: Set<String>
}
