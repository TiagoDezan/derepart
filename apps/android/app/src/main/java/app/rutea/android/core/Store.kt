package app.rutea.android.core

import android.app.Activity
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import kotlinx.serialization.Serializable
import kotlin.coroutines.resume

/**
 * When the app asks for a review or offers Rutea Pro by itself (same as iOS). Kept on the phone; days are epoch days.
 * Google Play has its own limit for the review dialog, whatever is asked here.
 */
@Serializable
data class Nudges(
    val routes: Int = 0,
    val lastRoute: String? = null,
    val reviewRoute: Int? = null,
    val reviewDay: Long? = null,
    val lastDay: Long? = null,
    /** Days the app was used since the plans were last on screen. */
    val useDays: Int = 0,
    val offerDay: Long? = null,
) {
    fun opened(today: Long) = if (today == lastDay) this else copy(lastDay = today, useDays = useDays + 1)
    fun finished(route: String) = if (route == lastRoute) this else copy(lastRoute = route, routes = routes + 1)

    /** After the 3rd finished route, then every 10 routes and never within 60 days. */
    fun asksReview(today: Long) =
        if (reviewRoute == null || reviewDay == null) routes >= FIRST_REVIEW_ROUTES
        else routes - reviewRoute >= REVIEW_ROUTES && today - reviewDay >= REVIEW_DAYS
    fun reviewed(today: Long) = copy(reviewRoute = routes, reviewDay = today)

    /** The 3rd day of use, then every 7 days if the app was used on 3 of them. Not on the day of a review. */
    fun offersPro(today: Long) = useDays >= OFFER_USE_DAYS && today != reviewDay && (offerDay == null || today - offerDay >= OFFER_DAYS)
    /** The plans were shown, for whatever reason. */
    fun offered(today: Long) = copy(offerDay = today, useDays = 0)

    companion object {
        const val FIRST_REVIEW_ROUTES = 3
        const val REVIEW_ROUTES = 10
        const val REVIEW_DAYS = 60
        const val OFFER_USE_DAYS = 3
        const val OFFER_DAYS = 7
    }
}

/**
 * Google Play Billing: one subscription "rutea_pro" with two base plans, "monthly" (2,99 €) and
 * "yearly" (19,99 €), each with a 3-day free trial offer (same plan as the App Store).
 * The purchase is sent to the API, which verifies it with Google before enabling AI reading.
 * Rutea Empresas is one more subscription for each size, "rutea_company5" and "rutea_company15", with the same
 * two base plans and a 14-day trial (same ids in apps/api/src/modules/fleet/plans.ts).
 */
class Store(context: Context, private val scope: CoroutineScope, forcePro: Boolean) {
    companion object {
        const val PRODUCT_ID = "rutea_pro"
        const val MONTHLY = "monthly"
        const val YEARLY = "yearly"
        val COMPANY_SIZES = listOf(5, 15)
        fun companyId(drivers: Int) = "rutea_company$drivers"
    }

    data class Plan(val productId: String, val basePlanId: String, val price: String, val priceMicros: Long, val offerToken: String, val trialDays: Int?)

    var plans by mutableStateOf<Map<String, Plan>>(emptyMap()); private set
    /** Rutea Empresas: by drivers and base plan. */
    private var companyPlans by mutableStateOf<Map<Pair<Int, String>, Plan>>(emptyMap())
    /** The company subscription this Google account has now; a change of size replaces it. */
    private var companyPurchase: Purchase? = null
    private val prefs = context.getSharedPreferences("rutea", Context.MODE_PRIVATE)
    /** Starts with what the last check said, so that a subscriber keeps Pro while Google Play doesn't answer. */
    var isPro by mutableStateOf(forcePro || prefs.getBoolean("wasPro", false)); private set
    /** Google Play has said whether there is a subscription. */
    var checked by mutableStateOf(false); private set
    var purchasing by mutableStateOf(false)
    /** Goes up each time the purchases have been read and sent to the server. */
    var answers by mutableIntStateOf(0); private set
    var lastError by mutableStateOf<String?>(null)
    /** Called with each active Rutea Pro or Rutea Empresas purchase, so the server can verify the plan. */
    var onProPurchase: (suspend (productId: String, token: String) -> Unit)? = null

    private val forced = forcePro
    private var details = mapOf<String, ProductDetails>()

    private val client: BillingClient = BillingClient.newBuilder(context)
        .setListener { result, purchases -> scope.launch { onPurchases(result, purchases) } }
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    val monthly get() = plans[MONTHLY]
    val yearly get() = plans[YEARLY]
    fun company(drivers: Int, yearly: Boolean) = companyPlans[drivers to if (yearly) YEARLY else MONTHLY]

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
            (listOf(PRODUCT_ID) + COMPANY_SIZES.map(::companyId)).map { QueryProductDetailsParams.Product.newBuilder().setProductId(it).setProductType(BillingClient.ProductType.SUBS).build() },
        ).build()
        val list = suspendCancellableCoroutine { c ->
            client.queryProductDetailsAsync(params) { _, res -> if (c.isActive) c.resume(res.productDetailsList) }
        }
        details = list.associateBy { it.productId }
        plans = plansOf(PRODUCT_ID)
        companyPlans = COMPANY_SIZES.flatMap { n -> plansOf(companyId(n)).map { (base, plan) -> (n to base) to plan } }.toMap()
        refreshEntitlements()
    }

    private fun plansOf(productId: String): Map<String, Plan> =
        details[productId]?.subscriptionOfferDetails.orEmpty()
            .groupBy { it.basePlanId }
            .mapValues { (_, offers) ->
                // Prefer the offer with the free trial (Play only returns offers the user is eligible for).
                val offer = offers.firstOrNull { o -> o.pricingPhases.pricingPhaseList.any { it.priceAmountMicros == 0L } } ?: offers.first()
                val phases = offer.pricingPhases.pricingPhaseList
                val paid = phases.last()
                val trial = phases.firstOrNull { it.priceAmountMicros == 0L }?.billingPeriod?.let(::periodDays)
                Plan(productId, offer.basePlanId, paid.formattedPrice, paid.priceAmountMicros, offer.offerToken, trial)
            }

    suspend fun refreshEntitlements() {
        if (!connect()) return
        val purchases = suspendCancellableCoroutine<List<Purchase>?> { c ->
            client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build()) { result, list ->
                if (c.isActive) c.resume(list.takeIf { result.responseCode == BillingClient.BillingResponseCode.OK })
            }
        } ?: return
        val active = purchases.filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }
        isPro = forced || active.any { PRODUCT_ID in it.products }
        companyPurchase = active.firstOrNull { p -> COMPANY_SIZES.any { companyId(it) in p.products } }
        checked = true
        if (!forced) prefs.edit().putBoolean("wasPro", isPro).apply()
        for (p in active) {
            acknowledge(p)
            p.products.firstOrNull()?.let { onProPurchase?.invoke(it, p.purchaseToken) }
        }
        answers++
    }

    /** `accountId` (the user id) becomes obfuscatedAccountId, so the API can match the purchase to the account. */
    fun purchase(activity: Activity, plan: Plan, accountId: String?) {
        val d = details[plan.productId] ?: return
        purchasing = true
        val product = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(d).setOfferToken(plan.offerToken).build()
        val params = BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(product))
            .apply {
                accountId?.let { setObfuscatedAccountId(it) }
                // One company subscription at a time: the time already paid goes to the new size.
                val old = companyPurchase
                if (plan.productId != PRODUCT_ID && old != null) setSubscriptionUpdateParams(
                    BillingFlowParams.SubscriptionUpdateParams.newBuilder().setOldPurchaseToken(old.purchaseToken)
                        .setSubscriptionReplacementMode(BillingFlowParams.SubscriptionUpdateParams.ReplacementMode.WITH_TIME_PRORATION).build(),
                )
            }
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

    suspend fun restore(company: Boolean = false) {
        refreshEntitlements()
        if (!isPro && !company) lastError = "No hay compras que restaurar en esta cuenta."
    }

    /** ISO-8601 period ("P3D", "P1W") to days. */
    private fun periodDays(p: String): Int? {
        val m = Regex("""P(\d+)([DW])""").matchEntire(p) ?: return null
        val n = m.groupValues[1].toInt()
        return if (m.groupValues[2] == "W") n * 7 else n
    }
}
