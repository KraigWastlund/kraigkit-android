package com.ktw.kraigkit.store

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The kit's store stand-ins: the in-memory fake (iOS `FakeStoreBackend`) and "no store". */
class FakeStoreClientTest {
    private val unlock = StoreProduct("example.unlock", "Unlock", "0,99 €")
    private val tip = StoreProduct("example.tip", "Tip", "1,99 €")

    private fun fake(entitled: Boolean = false) = FakeStoreClient().apply {
        setProduct(unlock, entitled = entitled)
        setProduct(tip, consumable = true)
    }

    @Test
    fun productsAndPricesAreTheCallersStrings() = runBlocking {
        assertEquals(listOf("0,99 €", "1,99 €"), fake().loadProducts().map { it.localizedPrice })
    }

    @Test
    fun aPurchaseGoesThroughAtOnceAndOwnsNonConsumablesOnly() = runBlocking {
        val store = fake()
        assertEquals(PurchaseResult.Purchased(unlock.productId), store.purchase(unlock.productId))
        assertEquals(PurchaseResult.Purchased(tip.productId), store.purchase(tip.productId))
        assertEquals(setOf(unlock.productId), store.currentEntitlements())
        assertTrue(store.purchase("nope") is PurchaseResult.Failed)
    }

    @Test
    fun scriptedResultAppliesToTheNextPurchaseOnly() = runBlocking {
        val store = fake()
        store.setNextPurchaseResult(unlock.productId, PurchaseResult.Cancelled)
        assertEquals(PurchaseResult.Cancelled, store.purchase(unlock.productId))
        assertEquals(PurchaseResult.Purchased(unlock.productId), store.purchase(unlock.productId))
    }

    @Test
    fun pendingPurchaseIsOwnedOnceApprovedAndReported() = runBlocking {
        val store = fake()
        val updates = mutableListOf<StoreTransactionUpdate>()
        store.observeTransactions { updates += it }
        store.sendsPurchasesToApproval = true
        assertEquals(PurchaseResult.Pending(unlock.productId), store.purchase(unlock.productId))
        assertEquals(setOf(unlock.productId), store.pendingProductIds)
        assertEquals(emptySet<String>(), store.currentEntitlements())
        store.approve(unlock.productId)
        assertEquals(emptySet<String>(), store.pendingProductIds)
        assertEquals(setOf(unlock.productId), store.currentEntitlements())
        assertEquals(listOf(StoreTransactionUpdate(unlock.productId, isActive = true)), updates)
    }

    @Test
    fun revokeRemovesOwnershipAndReports() = runBlocking {
        val store = fake(entitled = true)
        val updates = mutableListOf<StoreTransactionUpdate>()
        store.observeTransactions { updates += it }
        store.revoke(unlock.productId)
        assertEquals(emptySet<String>(), store.restore())
        assertEquals(listOf(StoreTransactionUpdate(unlock.productId, isActive = false)), updates)
    }

    @Test
    fun codeRedemptionUnlocksTheScriptedProductOnce() = runBlocking {
        val store = fake()
        store.redeemedProductId = unlock.productId
        store.presentCodeRedemption()
        assertEquals(setOf(unlock.productId), store.currentEntitlements())
        assertNull(store.redeemedProductId)
    }

    @Test
    fun failuresThrow() = runBlocking {
        val store = fake().apply { failsRestore = true; failsProductLoad = true; failsCodeRedemption = true }
        assertTrue(runCatching { store.restore() }.exceptionOrNull() is StoreUnavailableException)
        assertTrue(runCatching { store.loadProducts() }.exceptionOrNull() is StoreUnavailableException)
        assertTrue(runCatching { store.presentCodeRedemption() }.exceptionOrNull() is StoreUnavailableException)
    }

    @Test
    fun noStoreSellsNothingAndKnowsNoEntitlements() = runBlocking {
        val none = UnavailableStoreClient
        assertTrue(runCatching { none.loadProducts() }.isFailure)
        assertTrue(none.purchase("example.unlock") is PurchaseResult.Failed)
        assertTrue(runCatching { none.restore() }.isFailure)
        assertTrue(runCatching { none.presentCodeRedemption() }.isFailure)
        assertNull("unknown, so the host keeps its cache", none.currentEntitlements())
    }
}
