package app.rutea.android.core

import android.app.Activity
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Google Play Billing: one subscription "rutea_pro" with two base plans, "monthly" (2,99 €) and
 * "yearly" (19,99 €), each with a 3-day free trial offer (same plan as the App Store).
 * The purchase is sent to the API, which verifies it with Google before enabling AI reading.
 */
class Store(context: Context, private val scope: CoroutineScope, forcePro: Boolean) {
    companion object {
        const val PRODUCT_ID = "rutea_pro"
        const val MONTHLY = "monthly"
        const val YEARLY = "yearly"
    }

    data class Plan(val basePlanId: String, val price: String, val priceMicros: Long, val offerToken: String, val trialDays: Int?)

    var plans by mutableStateOf<Map<String, Plan>>(emptyMap()); private set
    private val prefs = context.getSharedPreferences("rutea", Context.MODE_PRIVATE)
    /** Starts with what the last check said, so that a subscriber keeps Pro while Google Play doesn't answer. */
    var isPro by mutableStateOf(forcePro || prefs.getBoolean("wasPro", false)); private set
    var purchasing by mutableStateOf(false)
    var lastError by mutableStateOf<String?>(null)
    /** Called with each active Rutea Pro purchase, so the server can verify the plan. */
    var onProPurchase: (suspend (productId: String, token: String) -> Unit)? = null

    private val forced = forcePro
    private var details: ProductDetails? = null

    private val client: BillingClient = BillingClient.newBuilder(context)
        .setListener { result, purchases -> scope.launch { onPurchases(result, purchases) } }
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    val monthly get() = plans[MONTHLY]
    val yearly get() = plans[YEARLY]

    private suspend fun connect(): Boolean {
        if (client.isReady) return true
        return suspendCancellableCoroutine { c ->
            client.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(result: BillingResult) {
                    if (c.isActive) c.resume(result.responseCode == BillingClient.BillingResponseCode.OK)
                }
                override fun onBillingServiceDisconnected() {}
            })
        }
    }

    suspend fun load() {
        if (!connect()) { lastError = null; return }
        val params = QueryProductDetailsParams.newBuilder().setProductList(
            listOf(QueryProductDetailsParams.Product.newBuilder().setProductId(PRODUCT_ID).setProductType(BillingClient.ProductType.SUBS).build()),
        ).build()
        val list = suspendCancellableCoroutine { c ->
            client.queryProductDetailsAsync(params) { _, res -> if (c.isActive) c.resume(res.productDetailsList) }
        }
        details = list.firstOrNull()
        plans = details?.subscriptionOfferDetails.orEmpty()
            .groupBy { it.basePlanId }
            .mapValues { (_, offers) ->
                // Prefer the offer with the free trial (Play only returns offers the user is eligible for).
                val offer = offers.firstOrNull { o -> o.pricingPhases.pricingPhaseList.any { it.priceAmountMicros == 0L } } ?: offers.first()
                val phases = offer.pricingPhases.pricingPhaseList
                val paid = phases.last()
                val trial = phases.firstOrNull { it.priceAmountMicros == 0L }?.billingPeriod?.let(::periodDays)
                Plan(offer.basePlanId, paid.formattedPrice, paid.priceAmountMicros, offer.offerToken, trial)
            }
        refreshEntitlements()
    }

    suspend fun refreshEntitlements() {
        if (!connect()) return
        val purchases = suspendCancellableCoroutine<List<Purchase>?> { c ->
            client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build()) { result, list ->
                if (c.isActive) c.resume(list.takeIf { result.responseCode == BillingClient.BillingResponseCode.OK })
            }
        } ?: return
        val active = purchases.filter { it.purchaseState == Purchase.PurchaseState.PURCHASED && PRODUCT_ID in it.products }
        isPro = forced || active.isNotEmpty()
        if (!forced) prefs.edit().putBoolean("wasPro", isPro).apply()
        for (p in active) {
            acknowledge(p)
            onProPurchase?.invoke(PRODUCT_ID, p.purchaseToken)
        }
    }

    /** `accountId` (the user id) becomes obfuscatedAccountId, so the API can match the purchase to the account. */
    fun purchase(activity: Activity, plan: Plan, accountId: String?) {
        val d = details ?: return
        purchasing = true
        val product = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(d).setOfferToken(plan.offerToken).build()
        val params = BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(product))
            .apply { accountId?.let { setObfuscatedAccountId(it) } }
            .build()
        val res = client.launchBillingFlow(activity, params)
        if (res.responseCode != BillingClient.BillingResponseCode.OK) {
            purchasing = false
            lastError = "La compra no se ha completado."
        }
    }

    private suspend fun onPurchases(result: BillingResult, purchases: List<Purchase>?) {
        purchasing = false
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> refreshEntitlements()
            BillingClient.BillingResponseCode.USER_CANCELED -> {}
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> refreshEntitlements()
            else -> lastError = "La compra no se ha completado."
        }
    }

    private suspend fun acknowledge(p: Purchase) {
        if (p.isAcknowledged) return
        suspendCancellableCoroutine { c ->
            client.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(p.purchaseToken).build()) { if (c.isActive) c.resume(Unit) }
        }
    }

    suspend fun restore() {
        refreshEntitlements()
        if (!isPro) lastError = "No hay compras que restaurar en esta cuenta."
    }

    /** ISO-8601 period ("P3D", "P1W") to days. */
    private fun periodDays(p: String): Int? {
        val m = Regex("""P(\d+)([DW])""").matchEntire(p) ?: return null
        val n = m.groupValues[1].toInt()
        return if (m.groupValues[2] == "W") n * 7 else n
    }
}
