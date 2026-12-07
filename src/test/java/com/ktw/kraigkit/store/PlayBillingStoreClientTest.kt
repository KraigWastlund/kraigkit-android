package com.ktw.kraigkit.store

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * [A23] the kit's Play Billing store client against the fake billing gateway (no Play, no
 * BillingClient): host-supplied ids and types, prices as Play formats them, purchase /
 * acknowledge / consume, pending → owned, refunds seen on the next sync, Restore, Play's redeem
 * screen. Dummy ids only, so the kit never depends on a host's products.
 */
class PlayBillingStoreClientTest {
    private val a = "com.example.skin.a"
    private val b = "com.example.skin.b"
    private val tip = "com.example.tip"
    private val config = StoreConfig(nonConsumableProductIds = linkedSetOf(a, b), consumableProductIds = setOf(tip))
    private val gateway = FakeBillingGateway().apply {
        setProduct(BillingProductDetails(a, "A", "0,99 €"))
        setProduct(BillingProductDetails(b, "B", "0,99 €"))
        setProduct(BillingProductDetails(tip, "Tip", "1,99 €"))
    }
    private val cache = MemoryEntitlementCache()
    private val updates = mutableListOf<StoreTransactionUpdate>()

    private fun client(): PlayBillingStoreClient =
        PlayBillingStoreClient(config, gateway, CoroutineScope(Dispatchers.Unconfined), cache).apply {
            observeTransactions { updates += it }
        }

    @Test
    fun queryAsksForExactlyTheHostsIdsAndReturnsPlaysFormattedPrices() = runBlocking {
        gateway.setProduct(BillingProductDetails("com.example.other", "Other", "$9.99"))
        val products = client().loadProducts()
        assertEquals(listOf(listOf(a, b, tip)), gateway.productQueries)
        assertEquals(listOf(a, b, tip), products.map { it.productId })
        assertEquals(listOf("0,99 €", "0,99 €", "1,99 €"), products.map { it.localizedPrice })
    }

    @Test
    fun productsPlayDoesNotHaveAreReportedUnavailableAndNeverLaunched() = runBlocking {
        gateway.removeProduct(b)
        val client = client()
        assertEquals(listOf(a, tip), client.loadProducts().map { it.productId })
        assertEquals(setOf(b), client.unavailableProductIds)
        assertTrue(client.purchase(b) is PurchaseResult.Failed)
        assertTrue("no Play sheet for a missing product", gateway.launchedPurchases.isEmpty())
    }

    @Test
    fun noBillingServiceMeansLoadAndRestoreThrowAndPurchasesFail() = runBlocking {
        gateway.connectResult = BillingResult(BillingCode.unavailable, "no Play")
        val client = client()
        assertTrue(runCatching { client.loadProducts() }.exceptionOrNull() is StoreUnavailableException)
        assertTrue(runCatching { client.restore() }.exceptionOrNull() is StoreUnavailableException)
        assertTrue(client.purchase(a) is PurchaseResult.Failed)
        assertNull("entitlements unknown, the host keeps its cache", client.currentEntitlements())
        assertTrue(gateway.launchedPurchases.isEmpty())
    }

    @Test
    fun aPurchaseOwnsOnlyThatProductAndIsAcknowledged() = runBlocking {
        val client = client()
        assertEquals(PurchaseResult.Purchased(a), client.purchase(a))
        assertEquals(setOf(a), client.ownedProductIds)
        assertEquals(setOf(a), client.currentEntitlements())
        assertEquals(setOf(a), cache.load())
        assertEquals(listOf(gateway.tokenFor(a)), gateway.acknowledgedTokens)
        assertTrue("the purchase the host started isn't also an update", updates.isEmpty())
    }

    @Test
    fun aConsumableIsConsumedAndNeverOwned() = runBlocking {
        val client = client()
        assertEquals(PurchaseResult.Purchased(tip), client.purchase(tip))
        assertEquals(1, gateway.consumedTokens.size)
        assertTrue(gateway.acknowledgedTokens.isEmpty())
        assertEquals(emptySet<String>(), client.currentEntitlements())
        assertEquals("consumable-ready: a second tip goes through", PurchaseResult.Purchased(tip), client.purchase(tip))
    }

    @Test
    fun cancelAndErrorsMapToTheKitsResults() = runBlocking {
        val client = client()
        gateway.nextOutcome = FakeBillingGateway.Outcome.canceled
        assertEquals(PurchaseResult.Cancelled, client.purchase(a))
        gateway.nextOutcome = FakeBillingGateway.Outcome.error
        assertTrue(client.purchase(a) is PurchaseResult.Failed)
        gateway.launchResult = BillingResult(BillingCode.error, "no activity")
        assertTrue(client.purchase(a) is PurchaseResult.Failed)
        assertEquals(emptySet<String>(), client.ownedProductIds)
        assertTrue(client.purchase("com.example.unknown") is PurchaseResult.Failed)
    }

    @Test
    fun alreadyOwnedSyncsAndCountsAsPurchased() = runBlocking {
        gateway.ownOutsideTheApp(a)
        val client = client()
        gateway.launchResult = BillingResult(BillingCode.itemAlreadyOwned, "owned")
        assertEquals(PurchaseResult.Purchased(a), client.purchase(a))
        assertEquals(setOf(a), client.ownedProductIds)
    }

    @Test
    fun pendingThenApprovedIsReportedAsAnActiveUpdate() = runBlocking {
        val client = client()
        gateway.nextOutcome = FakeBillingGateway.Outcome.pending
        assertEquals(PurchaseResult.Pending(a), client.purchase(a))
        assertEquals(setOf(a), client.pendingProductIds)
        assertEquals(emptySet<String>(), client.ownedProductIds)
        assertTrue("a pending purchase is never acknowledged", gateway.acknowledgedTokens.isEmpty())

        gateway.approvePending(a)
        assertEquals(setOf(a), client.ownedProductIds)
        assertEquals(emptySet<String>(), client.pendingProductIds)
        assertEquals(listOf(StoreTransactionUpdate(a, isActive = true)), updates)
        assertEquals(listOf(gateway.tokenFor(a)), gateway.acknowledgedTokens)
    }

    @Test
    fun pendingApprovedWhileAwayIsPickedUpWhenTheAppComesBack() = runBlocking {
        val client = client()
        gateway.nextOutcome = FakeBillingGateway.Outcome.pending
        client.purchase(a)
        gateway.approvePending(a, notify = false)
        gateway.returnToForeground()
        assertEquals(setOf(a), client.ownedProductIds)
        assertEquals(listOf(StoreTransactionUpdate(a, isActive = true)), updates)
    }

    @Test
    fun aRefundIsSeenOnTheNextSyncAsAnInactiveUpdate() = runBlocking {
        val client = client()
        client.purchase(a)
        client.purchase(b)
        gateway.refund(a)
        assertEquals(setOf(b), client.currentEntitlements())
        assertEquals(listOf(StoreTransactionUpdate(a, isActive = false)), updates)
        assertEquals(setOf(b), cache.load())
    }

    @Test
    fun restoreReAppliesEveryOwnedProductAndAcknowledgesStragglers() = runBlocking {
        gateway.ownOutsideTheApp(a, acknowledged = false)
        gateway.ownOutsideTheApp(b)
        val client = client()
        assertEquals(setOf(a, b), client.restore())
        assertEquals(listOf(gateway.tokenFor(a)), gateway.acknowledgedTokens)
        assertEquals(setOf(a, b).map { StoreTransactionUpdate(it, isActive = true) }.toSet(), updates.toSet())
    }

    @Test
    fun cachedEntitlementsShowBeforePlayReplies() {
        cache.save(setOf(b))
        assertEquals(setOf(b), client().ownedProductIds)
    }

    @Test
    fun cachedButNoLongerOwnedIsRevokedOnTheFirstSync() = runBlocking {
        cache.save(setOf(b))
        val client = client()
        assertEquals(emptySet<String>(), client.restore())
        assertEquals(listOf(StoreTransactionUpdate(b, isActive = false)), updates)
    }

    @Test
    fun redeemOpensPlaysRedeemScreenAndReportsTheUnlockOnReturn() = runBlocking {
        val client = client()
        gateway.redeemsOnOpen = a
        client.presentCodeRedemption()
        assertEquals(1, gateway.redemptionsOpened)
        assertEquals(setOf(a), client.ownedProductIds)
        assertEquals(listOf(StoreTransactionUpdate(a, isActive = true)), updates)
    }

    @Test
    fun redeemThrowsWhenPlaysRedeemScreenCannotOpen() = runBlocking {
        gateway.opensRedemption = false
        assertTrue(runCatching { client().presentCodeRedemption() }.exceptionOrNull() is StoreUnavailableException)
    }

    @Test
    fun onlyTheGatewayTouchesTheRealBillingLibrary() {
        // The production Billing path (BillingClient) lives in one file, which unit tests never
        // construct (it needs an Application); everything above runs on the fake gateway.
        val users = File("src/main").walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.readText().contains("com.android.billingclient") }
            .map { it.name }
            .toList()
        assertEquals(listOf("PlayBillingGateway.kt"), users)
        assertFalse(
            "unit tests never reference the production gateway",
            File("src/test").walkTopDown().any { it.isFile && it.name != "PlayBillingStoreClientTest.kt" && it.readText().contains("PlayBillingGateway(") },
        )
    }
    // MARK: - Subscriptions (`SUBS`), alongside unchanged `INAPP` behavior

    private val premium = "com.example.premium"

    private fun subscriptionConfig() = StoreConfig(
        nonConsumableProductIds = linkedSetOf(a, b),
        consumableProductIds = setOf(tip),
        subscriptionProductIds = setOf(premium),
    )

    private fun subscriptionClient(): PlayBillingStoreClient {
        gateway.setSubscriptionProduct(BillingProductDetails(premium, "Premium", "$0.99"))
        return PlayBillingStoreClient(subscriptionConfig(), gateway, CoroutineScope(Dispatchers.Unconfined), cache).apply {
            observeTransactions { updates += it }
        }
    }

    @Test
    fun subscriptionIdsAreQueriedAsSubscriptionsAndInAppQueriesStayInApp() = runBlocking {
        val products = subscriptionClient().loadProducts()
        assertEquals(listOf(listOf(a, b, tip)), gateway.productQueries)
        assertEquals(listOf(listOf(premium)), gateway.subscriptionProductQueries)
        assertEquals(listOf(a, b, tip, premium), products.map { it.productId })
        assertEquals(listOf("0,99 €", "0,99 €", "1,99 €", "$0.99"), products.map { it.localizedPrice })
    }

    @Test
    fun aSubscriptionPurchaseIsAcknowledgedAndOwned() = runBlocking {
        val client = subscriptionClient()
        assertEquals(PurchaseResult.Purchased(premium), client.purchase(premium))
        assertEquals(setOf(premium), client.ownedProductIds)
        assertEquals(setOf(premium), client.currentEntitlements())
        assertEquals(listOf(gateway.tokenFor(premium)), gateway.acknowledgedTokens)
        assertTrue(gateway.consumedTokens.isEmpty())
        assertTrue(updates.isEmpty())
    }

    @Test
    fun aSubscriptionRefundIsSeenOnTheNextSync() = runBlocking {
        val client = subscriptionClient()
        client.purchase(premium)
        gateway.refund(premium)
        assertEquals(emptySet<String>(), client.currentEntitlements())
        assertEquals(listOf(StoreTransactionUpdate(premium, isActive = false)), updates)
    }

    @Test
    fun pendingSubscriptionThenApprovedIsReportedAsAnActiveUpdate() = runBlocking {
        val client = subscriptionClient()
        gateway.nextOutcome = FakeBillingGateway.Outcome.pending
        assertEquals(PurchaseResult.Pending(premium), client.purchase(premium))
        assertEquals(setOf(premium), client.pendingProductIds)
        assertTrue(gateway.acknowledgedTokens.isEmpty())
        gateway.approvePending(premium)
        assertEquals(setOf(premium), client.ownedProductIds)
        assertEquals(listOf(StoreTransactionUpdate(premium, isActive = true)), updates)
        assertEquals(listOf(gateway.tokenFor(premium)), gateway.acknowledgedTokens)
    }

    @Test
    fun cachedSubscriptionEntitlementsShowBeforePlayReplies() {
        cache.save(setOf(premium))
        gateway.setSubscriptionProduct(BillingProductDetails(premium, "Premium", "$0.99"))
        val client = PlayBillingStoreClient(subscriptionConfig(), gateway, CoroutineScope(Dispatchers.Unconfined), cache)
        assertEquals(setOf(premium), client.ownedProductIds)
    }

    @Test
    fun inAppPurchasesStillWorkWhenTheHostAlsoHasSubscriptions() = runBlocking {
        val client = subscriptionClient()
        assertEquals(PurchaseResult.Purchased(a), client.purchase(a))
        assertEquals(setOf(a), client.ownedProductIds)
        assertEquals(listOf(gateway.tokenFor(a)), gateway.acknowledgedTokens)
    }

    @Test
    fun aMissingSubscriptionIsUnavailableAndNeverLaunched() = runBlocking {
        val client = subscriptionClient()
        gateway.removeProduct(premium)
        assertEquals(listOf(a, b, tip), client.loadProducts().map { it.productId })
        assertEquals(setOf(premium), client.unavailableProductIds)
        assertTrue(client.purchase(premium) is PurchaseResult.Failed)
        assertTrue(gateway.launchedPurchases.isEmpty())
    }
}

class StoreConfigSubscriptionTest {
    @Test
    fun subscriptionIdsJoinAllProductsAndEntitlements() {
        val config = StoreConfig(
            nonConsumableProductIds = setOf("com.example.skin"),
            consumableProductIds = setOf("com.example.tip"),
            subscriptionProductIds = setOf("com.example.premium"),
        )
        assertEquals(setOf("com.example.skin", "com.example.tip", "com.example.premium"), config.allProductIds)
        assertEquals(setOf("com.example.skin", "com.example.premium"), config.entitlementProductIds)
    }

    @Test
    fun inAppOnlyConfigIsUnchanged() {
        val config = StoreConfig(
            nonConsumableProductIds = setOf("com.example.skin"),
            consumableProductIds = setOf("com.example.tip"),
        )
        assertEquals(setOf("com.example.skin", "com.example.tip"), config.allProductIds)
        assertTrue(config.subscriptionProductIds.isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun anIdCannotBeBothInAppAndSubscription() {
        StoreConfig(
            nonConsumableProductIds = setOf("com.example.dup"),
            subscriptionProductIds = setOf("com.example.dup"),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun aSubscriptionIdCannotBeBlank() {
        StoreConfig(subscriptionProductIds = setOf(" "))
    }
}
