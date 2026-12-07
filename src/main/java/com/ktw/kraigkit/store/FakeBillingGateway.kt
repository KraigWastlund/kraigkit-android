package com.ktw.kraigkit.store

/**
 * [A23] Play in memory, for unit tests of [PlayBillingStoreClient] and of hosts on top of it: no
 * BillingClient, no Play, no money. Products and prices are whatever the caller sets (Play's
 * formatted strings). Play's sheet answers at once with [nextOutcome] (then back to purchased);
 * the redeem screen closes at once (unlocking [redeemsOnOpen] if set);
 * [approvePending], [refund], [ownOutsideTheApp] and [returnToForeground] play
 * Play and the player acting on their own.
 */
class FakeBillingGateway : BillingGateway {
    enum class Outcome { purchased, pending, canceled, error }

    private val products = LinkedHashMap<String, BillingProductDetails>()
    private val subscriptionProducts = LinkedHashMap<String, BillingProductDetails>()
    private val purchases = LinkedHashMap<String, BillingPurchase>()
    private val subscriptionTokens = mutableSetOf<String>()
    private var listener: BillingGatewayListener? = null
    private var tokens = 0

    var connectResult: BillingResult = BillingResult.ok
    var productQueryResult: BillingResult = BillingResult.ok
    var purchaseQueryResult: BillingResult = BillingResult.ok

    /** What [launchPurchase] returns; anything but ok means the sheet never opened. */
    var launchResult: BillingResult = BillingResult.ok

    /** What the player does in the next purchase sheet. */
    var nextOutcome: Outcome = Outcome.purchased

    /** [openCodeRedemption] can open Play's redeem screen. */
    var opensRedemption: Boolean = true

    /** A code redeemed in the next redeem screen unlocks this product, then the player comes back. */
    var redeemsOnOpen: String? = null

    val productQueries: MutableList<List<String>> = mutableListOf()
    val subscriptionProductQueries: MutableList<List<String>> = mutableListOf()
    val launchedPurchases: MutableList<String> = mutableListOf()
    val acknowledgedTokens: MutableList<String> = mutableListOf()
    val consumedTokens: MutableList<String> = mutableListOf()
    var redemptionsOpened: Int = 0
        private set

    fun setProduct(product: BillingProductDetails) {
        products[product.productId] = product
        subscriptionProducts -= product.productId
    }

    fun setSubscriptionProduct(product: BillingProductDetails) {
        subscriptionProducts[product.productId] = product
        products -= product.productId
    }

    fun removeProduct(productId: String) {
        products -= productId
        subscriptionProducts -= productId
    }

    /** The token of [productId]'s current purchase. */
    fun tokenFor(productId: String): String? = purchases.values.firstOrNull { productId in it.productIds }?.purchaseToken

    /** [productId] is owned already (another device, an earlier install). */
    fun ownOutsideTheApp(productId: String, acknowledged: Boolean = true) {
        add(productId, BillingPurchaseState.purchased, acknowledged, subscription = productId in subscriptionProducts)
    }

    /** The pending purchase of [productId] completes; Play tells a running app through the listener. */
    fun approvePending(productId: String, notify: Boolean = true) {
        val token = tokenFor(productId) ?: return
        val purchase = purchases.getValue(token).copy(state = BillingPurchaseState.purchased)
        purchases[token] = purchase
        if (notify) listener?.purchasesUpdated(BillingResult.ok, listOf(purchase))
    }

    /** [productId] is refunded or revoked. Play doesn't push this; the next purchase query shows it. */
    fun refund(productId: String) {
        tokenFor(productId)?.let { purchases -= it }
    }

    fun returnToForeground() {
        listener?.returnedToForeground()
    }

    override fun setListener(listener: BillingGatewayListener) {
        this.listener = listener
    }

    override suspend fun connect(): BillingResult = connectResult

    override suspend fun queryProducts(productIds: List<String>): BillingQuery<BillingProductDetails> {
        productQueries += productIds
        if (!productQueryResult.isOk) return BillingQuery(productQueryResult, emptyList())
        return BillingQuery(BillingResult.ok, productIds.mapNotNull { products[it] })
    }

    override suspend fun querySubscriptionProducts(productIds: List<String>): BillingQuery<BillingProductDetails> {
        subscriptionProductQueries += productIds
        if (!productQueryResult.isOk) return BillingQuery(productQueryResult, emptyList())
        return BillingQuery(BillingResult.ok, productIds.mapNotNull { subscriptionProducts[it] })
    }

    override suspend fun queryPurchases(): BillingQuery<BillingPurchase> {
        if (!purchaseQueryResult.isOk) return BillingQuery(purchaseQueryResult, emptyList())
        return BillingQuery(BillingResult.ok, purchases.values.filter { it.purchaseToken !in subscriptionTokens })
    }

    override suspend fun querySubscriptionPurchases(): BillingQuery<BillingPurchase> {
        if (!purchaseQueryResult.isOk) return BillingQuery(purchaseQueryResult, emptyList())
        return BillingQuery(BillingResult.ok, purchases.values.filter { it.purchaseToken in subscriptionTokens })
    }

    override fun launchPurchase(productId: String): BillingResult {
        launchedPurchases += productId
        if (!launchResult.isOk) return launchResult
        if (productId !in products && productId !in subscriptionProducts) return BillingResult(BillingCode.itemUnavailable, "not in Play")
        val outcome = nextOutcome
        nextOutcome = Outcome.purchased
        val subscription = productId in subscriptionProducts
        when (outcome) {
            Outcome.purchased -> listener?.purchasesUpdated(BillingResult.ok, listOf(add(productId, BillingPurchaseState.purchased, false, subscription)))
            Outcome.pending -> listener?.purchasesUpdated(BillingResult.ok, listOf(add(productId, BillingPurchaseState.pending, false, subscription)))
            Outcome.canceled -> listener?.purchasesUpdated(BillingResult(BillingCode.userCanceled), emptyList())
            Outcome.error -> listener?.purchasesUpdated(BillingResult(BillingCode.error, "fake error"), emptyList())
        }
        return BillingResult.ok
    }

    override suspend fun acknowledge(purchaseToken: String): BillingResult {
        val purchase = purchases[purchaseToken] ?: return BillingResult(BillingCode.error, "no purchase")
        acknowledgedTokens += purchaseToken
        purchases[purchaseToken] = purchase.copy(isAcknowledged = true)
        return BillingResult.ok
    }

    override suspend fun consume(purchaseToken: String): BillingResult {
        purchases.remove(purchaseToken) ?: return BillingResult(BillingCode.error, "no purchase")
        consumedTokens += purchaseToken
        return BillingResult.ok
    }

    override fun openCodeRedemption(): Boolean {
        if (!opensRedemption) return false
        redemptionsOpened += 1
        redeemsOnOpen?.let { add(it, BillingPurchaseState.purchased, false) }
        redeemsOnOpen = null
        returnToForeground() // the player closes Play's screen and is back in the app
        return true
    }

    private fun add(
        productId: String,
        state: BillingPurchaseState,
        acknowledged: Boolean,
        subscription: Boolean = productId in subscriptionProducts,
    ): BillingPurchase {
        tokenFor(productId)?.let { token ->
            purchases -= token
            subscriptionTokens -= token
        }
        tokens += 1
        val purchase = BillingPurchase(listOf(productId), state, "token-$tokens", acknowledged)
        purchases[purchase.purchaseToken] = purchase
        if (subscription) subscriptionTokens += purchase.purchaseToken
        return purchase
    }
}
