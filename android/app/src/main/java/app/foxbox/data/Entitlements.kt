package app.foxbox.data

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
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

/**
 * What the person owns: the free app, **Full** (everything, one purchase; the price is set in Play Console) and the **Library** (the sample packs).
 * The one-time products are sold through Google Play. What is owned is checked with Play on every start and resume,
 * and kept on the phone so the app works offline. A refunded or revoked purchase stops counting at the next check.
 *
 * Free is a real instrument: every block plays, with all its presets. The limits are on keeping and finishing
 * (see [FREE_BLOCKS] and friends). They stop new things being added and never take away what already exists.
 */
object Entitlements {
    const val FULL = "full"
    const val LIBRARY = "library"
    const val BUNDLE = "full_library"

    /**
     * The paywall is on (early release): the free version plays [FREE_BLOCKS] instruments in a song, and Full
     * unlocks the rest. Needs the `full` one-time product in Play Console. Set false to unlock everything again
     * (no purchase screen or menu item, and Play Billing isn't connected).
     */
    const val PAYWALL = true

    const val FREE_BLOCKS = 3
    const val FREE_SONGS = 3
    const val FREE_FLOWERS = 1
    const val FREE_MACROS = 1
    const val FREE_TRIES = 3

    private val main = Handler(Looper.getMainLooper())
    private var prefs: android.content.SharedPreferences? = null
    private var client: BillingClient? = null
    private var betaUnlock = false
    private val details = HashMap<String, ProductDetails>()
    /** Called (on the main thread) when what's owned or the prices change. */
    val listeners = ArrayList<() -> Unit>()

    /** A tester build (the closed test, or the beta check): everything is unlocked and nothing is for sale. */
    val beta: Boolean get() = betaUnlock
    /**
     * A thank-you to the closed-test testers: any phone that ran a tester build remembers it ("tester" in the
     * owned prefs, which survive app updates), and keeps everything unlocked for life, Full and every add-on to
     * come, after the store release too. (Lost if the app is uninstalled or moved to a new phone: Play promo codes
     * for `full` cover that.) Play's answers about purchases never touch it.
     */
    val tester: Boolean get() = prefs?.getBoolean(TESTER, false) == true
    val full: Boolean get() = !PAYWALL || betaUnlock || tester || prefs?.getBoolean("full", false) == true
    val library: Boolean get() = !PAYWALL || betaUnlock || tester || prefs?.getBoolean("library", false) == true
    private const val TESTER = "tester"

    fun init(c: Context) {
        prefs = c.getSharedPreferences("owned", Context.MODE_PRIVATE)
        betaUnlock = runCatching { c.resources.getBoolean(app.foxbox.R.bool.beta_unlock) }.getOrDefault(false)
        if (betaUnlock && prefs?.getBoolean(TESTER, false) != true) prefs?.edit()?.putBoolean(TESTER, true)?.apply()
        if (client != null || !PAYWALL) return
        client = BillingClient.newBuilder(c.applicationContext)
            .setListener { r, purchases -> if (r.responseCode == BillingClient.BillingResponseCode.OK && purchases != null) take(purchases, fromQuery = false) }
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            .build()
        connect()
    }

    private fun connect() {
        val bc = client ?: return
        runCatching {
            bc.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(r: BillingResult) {
                    if (r.responseCode == BillingClient.BillingResponseCode.OK) { refresh(); loadPrices() }
                }
                override fun onBillingServiceDisconnected() { /* the next refresh or purchase reconnects */ }
            })
        }
    }

    /** Ask Play what's owned (start, resume, Restore). */
    fun refresh() {
        val bc = client ?: return
        if (!bc.isReady) return connect()
        bc.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()) { r, list ->
            if (r.responseCode == BillingClient.BillingResponseCode.OK) take(list, fromQuery = true)
        }
    }

    private fun loadPrices() {
        val bc = client ?: return
        val products = listOf(FULL, LIBRARY, BUNDLE).map {
            QueryProductDetailsParams.Product.newBuilder().setProductId(it).setProductType(BillingClient.ProductType.INAPP).build()
        }
        bc.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder().setProductList(products).build()) { r, res ->
            if (r.responseCode != BillingClient.BillingResponseCode.OK) return@queryProductDetailsAsync
            synchronized(details) { res.productDetailsList.forEach { details[it.productId] = it } }
            changed()
        }
    }

    /** The price Play shows for [id] in the person's currency, or null before it's known. */
    fun price(id: String): String? = synchronized(details) { details[id] }?.oneTimePurchaseOfferDetails?.formattedPrice

    /** What's owned, from Play's answer. A query lists everything owned, so anything missing from it is not owned (refunds). */
    private fun take(list: List<Purchase>, fromQuery: Boolean) {
        val sp = prefs ?: return
        var f = if (fromQuery) false else sp.getBoolean("full", false)
        var l = if (fromQuery) false else sp.getBoolean("library", false)
        for (p in list) {
            if (p.purchaseState != Purchase.PurchaseState.PURCHASED) continue
            if (FULL in p.products || BUNDLE in p.products) f = true
            if (LIBRARY in p.products || BUNDLE in p.products) l = true
            if (!p.isAcknowledged) client?.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(p.purchaseToken).build()) { }
        }
        // the Library pack is an add-on for Full: it doesn't unlock Full by itself
        val was = sp.getBoolean("full", false)
        sp.edit().putBoolean("full", f).putBoolean("library", l).apply()
        if (f && !was) main.post { app.foxbox.Studio.message("Thank you! The full version is unlocked: everything is yours.") }
        changed()
    }

    private fun changed() = main.post { listeners.toList().forEach { it() } }

    /** Start buying [id]. Returns why it couldn't start, or null. */
    fun buy(a: Activity, id: String): String? {
        val bc = client ?: return "Google Play isn't available on this phone."
        if (!bc.isReady) { connect(); return "Connecting to Google Play… try again in a moment." }
        val pd = synchronized(details) { details[id] } ?: run { loadPrices(); return "Google Play hasn't told us the price yet. Check your connection and try again." }
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(pd).build()))
            .build()
        val r = bc.launchBillingFlow(a, params)
        return if (r.responseCode == BillingClient.BillingResponseCode.OK) null else "Google Play said: ${r.debugMessage.ifBlank { "code ${r.responseCode}" }}"
    }

    // ------------------------------------------------------------------ free tries

    /** Free tries left of a Full feature ([key]: "chords", "words"). */
    fun triesLeft(key: String) = if (full) Int.MAX_VALUE else (FREE_TRIES - (prefs?.getInt("try_$key", 0) ?: 0)).coerceAtLeast(0)
    /** Use one free try of [key]; false if none are left (Full: always true). */
    fun useTry(key: String): Boolean {
        if (full) return true
        val sp = prefs ?: return false
        val n = sp.getInt("try_$key", 0)
        if (n >= FREE_TRIES) return false
        sp.edit().putInt("try_$key", n + 1).apply()
        return true
    }
}
