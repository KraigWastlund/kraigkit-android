package com.ktw.kraigkit.store

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.ConsumeParams
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import com.android.billingclient.api.BillingResult as PlayBillingResult

/**
 * [A23] The production [BillingGateway]: Google Play Billing Library's `BillingClient` (in-app
 * products; pending purchases on for one-time products, Play's automatic reconnection on). The
 * client is created on the first [connect], so building a gateway costs nothing until the store is
 * used. It follows the app's resumed activity (Play's purchase sheet needs one) and reports each
 * resume as [BillingGatewayListener.returnedToForeground] (Play: re-query purchases in onResume to
 * catch pending purchases that completed and codes redeemed while the app was away).
 *
 * Never constructed by unit tests (it needs an [Application]); they use [FakeBillingGateway].
 * If the host's products aren't in Play Console yet, product queries come back empty and nothing
 * can be bought: no crash, no charge.
 */
class PlayBillingGateway(
    private val application: Application,
    private val log: (String) -> Unit = {},
) : BillingGateway {
    private var listener: BillingGatewayListener? = null
    private var client: BillingClient? = null
    private val connecting = Mutex()
    private val details = mutableMapOf<String, ProductDetails>()
    private var resumed: Activity? = null

    init {
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                resumed = activity
                listener?.returnedToForeground()
            }

            override fun onActivityPaused(activity: Activity) {
                if (resumed === activity) resumed = null
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    override fun setListener(listener: BillingGatewayListener) {
        this.listener = listener
    }

    private fun billingClient(): BillingClient = client ?: BillingClient.newBuilder(application)
        .setListener { result, purchases -> listener?.purchasesUpdated(result.kit(), purchases.orEmpty().map { it.kit() }) }
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()
        .also { client = it }

    override suspend fun connect(): BillingResult = connecting.withLock {
        val billing = billingClient()
        if (billing.isReady) return@withLock BillingResult.ok
        suspendCancellableCoroutine { continuation ->
            billing.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(result: PlayBillingResult) {
                    if (continuation.isActive) continuation.resume(result.kit())
                }

                override fun onBillingServiceDisconnected() {
                    log("billing: service disconnected")
                    if (continuation.isActive) continuation.resume(BillingResult(BillingCode.unavailable, "disconnected"))
                }
            })
        }
    }

    override suspend fun queryProducts(productIds: List<String>): BillingQuery<BillingProductDetails> =
        queryProductDetails(productIds, BillingClient.ProductType.INAPP)

    override suspend fun querySubscriptionProducts(productIds: List<String>): BillingQuery<BillingProductDetails> =
        queryProductDetails(productIds, BillingClient.ProductType.SUBS)

    private suspend fun queryProductDetails(
        productIds: List<String>,
        productType: String,
    ): BillingQuery<BillingProductDetails> {
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(
                productIds.map {
                    QueryProductDetailsParams.Product.newBuilder().setProductId(it).setProductType(productType).build()
                },
            )
            .build()
        return suspendCancellableCoroutine { continuation ->
            billingClient().queryProductDetailsAsync(params) { result, query ->
                val found = query.productDetailsList
                for (product in found) details[product.productId] = product
                val unfetched = query.unfetchedProductList.map { it.productId }
                if (unfetched.isNotEmpty()) log("billing: Play has no product for ${unfetched.joinToString(",")}")
                val items = found.mapNotNull { product ->
                    val price = product.displayedPrice() ?: return@mapNotNull null
                    BillingProductDetails(product.productId, product.name, price)
                }
                if (continuation.isActive) continuation.resume(BillingQuery(result.kit(), items))
            }
        }
    }

    override suspend fun queryPurchases(): BillingQuery<BillingPurchase> =
        queryPurchases(BillingClient.ProductType.INAPP)

    override suspend fun querySubscriptionPurchases(): BillingQuery<BillingPurchase> =
        queryPurchases(BillingClient.ProductType.SUBS)

    private suspend fun queryPurchases(productType: String): BillingQuery<BillingPurchase> {
        val params = QueryPurchasesParams.newBuilder().setProductType(productType).build()
        return suspendCancellableCoroutine { continuation ->
            billingClient().queryPurchasesAsync(params) { result, purchases ->
                if (continuation.isActive) continuation.resume(BillingQuery(result.kit(), purchases.map { it.kit() }))
            }
        }
    }

    override fun launchPurchase(productId: String): BillingResult {
        val activity = resumed ?: return BillingResult(BillingCode.error, "no activity to show Play's sheet on")
        val product = details[productId] ?: return BillingResult(BillingCode.itemUnavailable, "no product details for $productId")
        val productParams = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(product)
        // Billing 8+: a one-time product can have several purchase options; buy the default one (the price shown).
        // Subscriptions require the offer token of the offer whose price was shown.
        val offerToken = product.oneTimePurchaseOfferDetails?.offerToken
            ?: product.defaultSubscriptionOfferToken()
        offerToken?.let { productParams.setOfferToken(it) }
        val params = BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(productParams.build())).build()
        return billingClient().launchBillingFlow(activity, params).kit()
    }

    override suspend fun acknowledge(purchaseToken: String): BillingResult {
        val params = AcknowledgePurchaseParams.newBuilder().setPurchaseToken(purchaseToken).build()
        return suspendCancellableCoroutine { continuation ->
            billingClient().acknowledgePurchase(params) { result -> if (continuation.isActive) continuation.resume(result.kit()) }
        }
    }

    override suspend fun consume(purchaseToken: String): BillingResult {
        val params = ConsumeParams.newBuilder().setPurchaseToken(purchaseToken).build()
        return suspendCancellableCoroutine { continuation ->
            billingClient().consumeAsync(params) { result, _ -> if (continuation.isActive) continuation.resume(result.kit()) }
        }
    }

    /** Play Store's own "Redeem code" screen (promo codes for one-time products). */
    override fun openCodeRedemption(): Boolean {
        val from = resumed
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(REDEEM_URL)).setPackage(PLAY_STORE_PACKAGE)
        if (from == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            (from ?: application).startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            log("billing: Play Store can't open the redeem screen (${e.message})")
            false
        }
    }

    private companion object {
        const val REDEEM_URL = "https://play.google.com/redeem"
        const val PLAY_STORE_PACKAGE = "com.android.vending"
    }
}


private fun ProductDetails.displayedPrice(): String? {
    oneTimePurchaseOfferDetails?.formattedPrice?.let { return it }
    return defaultSubscriptionOffer()?.pricingPhases?.pricingPhaseList?.firstOrNull()?.formattedPrice
}

/** The default (first) subscription offer; its token and price are what the sheet and the store show. */
private fun ProductDetails.defaultSubscriptionOffer(): ProductDetails.SubscriptionOfferDetails? =
    subscriptionOfferDetails?.firstOrNull()

private fun ProductDetails.defaultSubscriptionOfferToken(): String? = defaultSubscriptionOffer()?.offerToken

private fun PlayBillingResult.kit(): BillingResult = BillingResult(
    when (responseCode) {
        BillingResponseCode.OK -> BillingCode.ok
        BillingResponseCode.USER_CANCELED -> BillingCode.userCanceled
        BillingResponseCode.ITEM_ALREADY_OWNED -> BillingCode.itemAlreadyOwned
        BillingResponseCode.ITEM_UNAVAILABLE -> BillingCode.itemUnavailable
        BillingResponseCode.SERVICE_UNAVAILABLE, BillingResponseCode.BILLING_UNAVAILABLE,
        BillingResponseCode.SERVICE_DISCONNECTED, BillingResponseCode.NETWORK_ERROR -> BillingCode.unavailable
        else -> BillingCode.error
    },
    debugMessage,
)

private fun Purchase.kit(): BillingPurchase = BillingPurchase(
    productIds = products,
    state = when (purchaseState) {
        Purchase.PurchaseState.PURCHASED -> BillingPurchaseState.purchased
        Purchase.PurchaseState.PENDING -> BillingPurchaseState.pending
        else -> BillingPurchaseState.unspecified
    },
    purchaseToken = purchaseToken,
    isAcknowledged = isAcknowledged,
)
