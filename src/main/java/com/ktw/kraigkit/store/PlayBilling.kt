package com.ktw.kraigkit.store

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * [A23] Play Billing, the KraigStoreKit stand-in. The logic ([PlayBillingStoreClient]) talks to
 * Play only through a [BillingGateway]: [PlayBillingGateway] wraps the real `BillingClient` in
 * apps; [FakeBillingGateway] plays Play in unit tests. Product ids and types (one-time,
 * consumable, or subscription) always come from the host's [StoreConfig]; prices are Play's
 * formatted strings.
 */

/** Play's `BillingResponseCode`, folded to what the store logic acts on. */
enum class BillingCode {
    ok,
    userCanceled,
    itemAlreadyOwned,
    itemUnavailable,
    /** Billing service missing, disconnected, or offline (try again later). */
    unavailable,
    /** Anything else (developer error, feature not supported, no activity to show the sheet on). */
    error,
}

data class BillingResult(val code: BillingCode, val message: String = "") {
    val isOk: Boolean get() = code == BillingCode.ok

    companion object {
        val ok: BillingResult = BillingResult(BillingCode.ok)
    }
}

/** A product Play knows, with its localized `formattedPrice`. */
data class BillingProductDetails(val productId: String, val title: String, val formattedPrice: String)

enum class BillingPurchaseState { purchased, pending, unspecified }

/** Play's `Purchase`: one token can carry several product ids (multi-quantity purchases do not apply here). */
data class BillingPurchase(
    val productIds: List<String>,
    val state: BillingPurchaseState,
    val purchaseToken: String,
    val isAcknowledged: Boolean,
)

data class BillingQuery<T>(val result: BillingResult, val items: List<T>)

/** What the gateway reports on its own: Play's `PurchasesUpdatedListener`, and the app coming back to the foreground. */
interface BillingGatewayListener {
    fun purchasesUpdated(result: BillingResult, purchases: List<BillingPurchase>)

    /** An activity of the app resumed (after Play's sheet, the redeem screen, or the app being away). */
    fun returnedToForeground()
}

/** The thin layer over Play's `BillingClient`. In-app (`INAPP`) and subscription (`SUBS`) queries are separate. */
interface BillingGateway {
    fun setListener(listener: BillingGatewayListener)

    /** Connects if needed; ok when connected. */
    suspend fun connect(): BillingResult

    /** Play `INAPP` products (one-time unlocks and consumables). */
    suspend fun queryProducts(productIds: List<String>): BillingQuery<BillingProductDetails>

    /** Play `SUBS` products. */
    suspend fun querySubscriptionProducts(productIds: List<String>): BillingQuery<BillingProductDetails>

    /** Owned and pending Play `INAPP` purchases. */
    suspend fun queryPurchases(): BillingQuery<BillingPurchase>

    /** Owned and pending Play `SUBS` purchases. */
    suspend fun querySubscriptionPurchases(): BillingQuery<BillingPurchase>

    /** Opens Play's purchase sheet for a product from the last [queryProducts]; the outcome arrives at the listener. */
    fun launchPurchase(productId: String): BillingResult

    suspend fun acknowledge(purchaseToken: String): BillingResult

    suspend fun consume(purchaseToken: String): BillingResult

    /** Opens Play's own "Redeem code" screen. False if it can't open. */
    fun openCodeRedemption(): Boolean
}

/** Where the last known entitlements are kept, so owned products show at launch before Play replies. */
interface EntitlementCache {
    fun load(): Set<String>
    fun save(productIds: Set<String>)
}

class MemoryEntitlementCache(initial: Set<String> = emptySet()) : EntitlementCache {
    private var ids: Set<String> = initial
    override fun load(): Set<String> = ids
    override fun save(productIds: Set<String>) {
        ids = productIds
    }
}

/**
 * The kit's [StoreClient] on Play Billing (iOS KraigStoreKit `StoreKitBackend`):
 *
 * - [loadProducts] asks Play for exactly the host's ids; ids Play doesn't have (not created in
 *   Play Console yet, or the build isn't from Play) are [unavailableProductIds] and are never
 *   offered to Play's purchase sheet.
 * - [purchase] opens Play's sheet and waits for its answer. One-time products are acknowledged
 *   (Play refunds unacknowledged purchases after three days) and owned; consumables are consumed
 *   so they can be bought again. A pending purchase (Play's pending / family approval, the Ask to
 *   Buy stand-in) is [PurchaseResult.Pending] and never acknowledged until it completes.
 * - Every sync ([restore], [currentEntitlements], the app coming back to the foreground) re-reads
 *   Play's purchases and reports changes as [StoreTransactionUpdate]s: a pending purchase that
 *   completed or a code redeemed elsewhere is active, a refund / revoke inactive. Purchases the host
 *   started are answered by [purchase], not reported again.
 * - [presentCodeRedemption] opens Play's redeem screen (promo codes) and returns after a sync once
 *   the app is back.
 *
 * Entitlements are kept in [cache]. Call it from one thread (the main thread in apps); [scope]
 * runs the work the gateway's callbacks start.
 */
class PlayBillingStoreClient(
    private val config: StoreConfig,
    private val gateway: BillingGateway,
    private val scope: CoroutineScope,
    private val cache: EntitlementCache = MemoryEntitlementCache(),
    private val log: (String) -> Unit = {},
) : StoreClient, BillingGatewayListener {
    private val ordered: List<String> = config.allProductIds.toList()
    private var owned: Set<String> = cache.load().filter { it in config.entitlementProductIds }.toSet()
    private var pending: Set<String> = emptySet()
    private var details: Map<String, BillingProductDetails> = emptyMap()
    private var listener: (suspend (StoreTransactionUpdate) -> Unit)? = null
    private var inFlight: Pair<String, CompletableDeferred<PurchaseResult>>? = null
    private var redemption: CompletableDeferred<Unit>? = null
    private val handledTokens = mutableSetOf<String>()

    /** Host ids the last [loadProducts] didn't find in Play (Play Console products still to create). */
    var unavailableProductIds: Set<String> = emptySet()
        private set

    init {
        gateway.setListener(this)
    }

    override val ownedProductIds: Set<String> get() = owned
    override val pendingProductIds: Set<String> get() = pending

    override fun observeTransactions(onUpdate: suspend (StoreTransactionUpdate) -> Unit) {
        listener = onUpdate
    }

    override suspend fun loadProducts(): List<StoreProduct> {
        connectOrThrow()
        val inAppIds = ordered.filter { it !in config.subscriptionProductIds }
        val subscriptionIds = ordered.filter { it in config.subscriptionProductIds }
        val inApp = if (inAppIds.isEmpty()) {
            BillingQuery(BillingResult.ok, emptyList())
        } else {
            gateway.queryProducts(inAppIds)
        }
        if (!inApp.result.isOk) throw StoreUnavailableException("product query failed: ${inApp.result.code} ${inApp.result.message}")
        val subscriptions = if (subscriptionIds.isEmpty()) {
            BillingQuery(BillingResult.ok, emptyList())
        } else {
            gateway.querySubscriptionProducts(subscriptionIds)
        }
        if (!subscriptions.result.isOk) throw StoreUnavailableException("subscription query failed: ${subscriptions.result.code} ${subscriptions.result.message}")
        val queryItems = inApp.items + subscriptions.items
        details = queryItems.filter { it.productId in config.allProductIds }.associateBy { it.productId }
        unavailableProductIds = config.allProductIds - details.keys
        if (unavailableProductIds.isNotEmpty()) log("billing: products unavailable in Play: ${unavailableProductIds.sorted().joinToString(",")}")
        return ordered.mapNotNull { details[it] }.map { StoreProduct(it.productId, it.title, it.formattedPrice) }
    }

    override suspend fun purchase(productId: String): PurchaseResult {
        if (productId !in config.allProductIds) return PurchaseResult.Failed("unknown product $productId")
        inFlight?.let { return PurchaseResult.Failed("purchase of ${it.first} in progress") }
        val connected = gateway.connect()
        if (!connected.isOk) return PurchaseResult.Failed("billing unavailable: ${connected.message}")
        if (productId !in details) {
            runCatching { loadProducts() }
            if (productId !in details) return PurchaseResult.Failed("product unavailable: $productId")
        }
        val answer = CompletableDeferred<PurchaseResult>()
        inFlight = productId to answer
        try {
            val launched = gateway.launchPurchase(productId)
            if (!launched.isOk && !answer.isCompleted) answer.complete(launchFailure(productId, launched))
            return answer.await()
        } finally {
            inFlight = null
        }
    }

    override suspend fun restore(): Set<String> {
        sync()
        return owned
    }

    override suspend fun currentEntitlements(): Set<String>? = try {
        sync()
        owned
    } catch (e: StoreUnavailableException) {
        log("billing: entitlements unknown (${e.message})")
        null
    }

    override suspend fun presentCodeRedemption() {
        val closed = CompletableDeferred<Unit>()
        redemption = closed
        if (!gateway.openCodeRedemption()) {
            redemption = null
            throw StoreUnavailableException("Play's redeem screen couldn't open")
        }
        closed.await()
    }

    // BillingGatewayListener

    override fun purchasesUpdated(result: BillingResult, purchases: List<BillingPurchase>) {
        scope.launch {
            val waiting = inFlight
            when (result.code) {
                BillingCode.ok -> for (purchase in purchases) handle(purchase, waiting)
                BillingCode.userCanceled -> waiting?.second?.complete(PurchaseResult.Cancelled)
                else -> waiting?.let { (id, answer) -> answer.complete(launchFailure(id, result)) }
            }
        }
    }

    override fun returnedToForeground() {
        scope.launch {
            try {
                sync()
            } catch (e: StoreUnavailableException) {
                log("billing: sync on return failed (${e.message})")
            }
            redemption?.let {
                redemption = null
                it.complete(Unit)
            }
        }
    }

    private suspend fun launchFailure(productId: String, result: BillingResult): PurchaseResult = when (result.code) {
        BillingCode.userCanceled -> PurchaseResult.Cancelled
        BillingCode.itemAlreadyOwned -> {
            runCatching { sync() }
            if (productId in owned) PurchaseResult.Purchased(productId) else PurchaseResult.Failed("already owned, not in the purchases")
        }
        else -> PurchaseResult.Failed("${result.code} ${result.message}".trim())
    }

    /** A purchase Play reported through the listener (the sheet's answer, or a pending one completing). */
    private suspend fun handle(purchase: BillingPurchase, waiting: Pair<String, CompletableDeferred<PurchaseResult>>?) {
        val ids = purchase.productIds.filter { it in config.allProductIds }
        val waitedFor = waiting?.takeIf { it.first in ids }
        when (purchase.state) {
            BillingPurchaseState.purchased -> {
                finish(purchase)
                val newlyOwned = ids.filter { it in config.entitlementProductIds && it !in owned }
                setOwned(owned + ids.filter { it in config.entitlementProductIds })
                pending = pending - ids.toSet()
                if (waitedFor != null) {
                    waitedFor.second.complete(PurchaseResult.Purchased(waitedFor.first))
                }
                val reported = if (waitedFor != null) ids - waitedFor.first else ids.filter { it in newlyOwned || it in config.consumableProductIds }
                for (id in reported) report(id, true)
            }
            BillingPurchaseState.pending -> {
                pending = pending + ids
                waitedFor?.second?.complete(PurchaseResult.Pending(waitedFor.first))
            }
            BillingPurchaseState.unspecified -> waitedFor?.second?.complete(PurchaseResult.Failed("purchase state unknown"))
        }
    }

    /** Re-reads Play's purchases: owned and pending follow, stragglers are finished, changes reported. */
    private suspend fun sync() {
        connectOrThrow()
        val inApp = gateway.queryPurchases()
        if (!inApp.result.isOk) throw StoreUnavailableException("purchase query failed: ${inApp.result.code} ${inApp.result.message}")
        val subscriptions = if (config.subscriptionProductIds.isEmpty()) {
            BillingQuery(BillingResult.ok, emptyList())
        } else {
            gateway.querySubscriptionPurchases()
        }
        if (!subscriptions.result.isOk) throw StoreUnavailableException("subscription query failed: ${subscriptions.result.code} ${subscriptions.result.message}")
        val query = BillingQuery(BillingResult.ok, inApp.items + subscriptions.items)
        val nowOwned = mutableSetOf<String>()
        val nowPending = mutableSetOf<String>()
        val completedConsumables = mutableListOf<String>()
        for (purchase in query.items) {
            val ids = purchase.productIds.filter { it in config.allProductIds }
            when (purchase.state) {
                BillingPurchaseState.purchased -> {
                    if (finish(purchase)) completedConsumables += ids.filter { it in config.consumableProductIds }
                    nowOwned += ids.filter { it in config.entitlementProductIds }
                }
                BillingPurchaseState.pending -> nowPending += ids
                BillingPurchaseState.unspecified -> Unit
            }
        }
        val busy = inFlight?.first
        val added = nowOwned - owned
        val removed = owned - nowOwned
        setOwned(nowOwned)
        pending = nowPending
        for (id in added) if (id != busy) report(id, true)
        for (id in removed) report(id, false)
        for (id in completedConsumables) if (id != busy) report(id, true)
    }

    /** Acknowledges a one-time purchase or consumes a consumable, once per token. True if this call consumed it. */
    private suspend fun finish(purchase: BillingPurchase): Boolean {
        if (purchase.purchaseToken in handledTokens) return false
        val consumable = purchase.productIds.any { it in config.consumableProductIds }
        val result = when {
            consumable -> gateway.consume(purchase.purchaseToken)
            purchase.isAcknowledged -> return false
            else -> gateway.acknowledge(purchase.purchaseToken)
        }
        if (result.isOk) {
            handledTokens += purchase.purchaseToken
        } else {
            // Still owned; the next sync tries again (Play refunds what stays unacknowledged for 3 days).
            log("billing: finishing ${purchase.productIds.joinToString(",")} failed (${result.code} ${result.message})")
        }
        return consumable && result.isOk
    }

    private fun setOwned(ids: Set<String>) {
        if (ids == owned) return
        owned = ids
        cache.save(ids)
    }

    private suspend fun report(productId: String, isActive: Boolean) {
        log("billing: transaction update $productId active $isActive")
        listener?.invoke(StoreTransactionUpdate(productId, isActive))
    }

    private suspend fun connectOrThrow() {
        val connected = gateway.connect()
        if (!connected.isOk) throw StoreUnavailableException("billing unavailable: ${connected.code} ${connected.message}")
    }
}
