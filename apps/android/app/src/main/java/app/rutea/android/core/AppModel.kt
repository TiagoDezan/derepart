package app.rutea.android.core

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.io.File
import java.time.Instant

/** App state: session, the route of the day, the offline event queue and preferences (same as iOS AppModel). */
class AppModel(app: Application) : AndroidViewModel(app) {
    enum class Session { SIGNED_OUT, DEMO, SIGNED_IN }

    private val ctx: Context get() = getApplication()
    private val prefs = app.getSharedPreferences("rutea", Context.MODE_PRIVATE)
    val api = ApiClient(app)
    private val demo by lazy { DemoBackend(app) }
    private val remote by lazy { RemoteBackend(api) }
    val location = LocationService(app)
    lateinit var store: Store
        private set

    var session by mutableStateOf(Session.SIGNED_OUT); private set
    var me by mutableStateOf<MeDto?>(null); private set
    var route by mutableStateOf<RouteDto?>(null); private set
    var lastSavings by mutableStateOf<Savings?>(null)
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var paywall by mutableStateOf<PaywallReason?>(null)
    val pendingEvents = mutableStateListOf<ClientEvent>()
    var appearance by mutableStateOf(prefs.getString("appearance", "system") ?: "system"); private set
    var navApp by mutableStateOf(runCatching { NavApp.valueOf(prefs.getString("navApp", "GOOGLE")!!) }.getOrDefault(NavApp.GOOGLE)); private set

    val backend: Backend get() = if (session == Session.DEMO) demo else remote

    private val outboxFile = File(app.filesDir, "outbox.json")
    private val routeCacheFile = File(app.filesDir, "route.json")

    private var started = false

    /** Called once by the activity with the launch flags (QA: --ez demo true, --ez forcePro true). */
    fun start(demoFlag: Boolean, forcePro: Boolean) {
        if (started) return
        started = true
        store = Store(ctx, viewModelScope, forcePro)
        store.onProPurchase = { id, token -> syncPro(id, token) }
        runCatching { pendingEvents.addAll(json.decodeFromString<List<ClientEvent>>(outboxFile.readText())) }
        when {
            demoFlag || prefs.getBoolean("demoMode", false) -> session = Session.DEMO
            api.auth.isSignedIn -> {
                session = Session.SIGNED_IN
                route = runCatching { json.decodeFromString<RouteDto>(routeCacheFile.readText()) }.getOrNull()
            }
        }
        viewModelScope.launch { store.load() }
        if (session != Session.SIGNED_OUT) viewModelScope.launch { refresh() }
    }

    fun chooseAppearance(v: String) { appearance = v; prefs.edit().putString("appearance", v).apply() }
    fun chooseNavApp(v: NavApp) { navApp = v; prefs.edit().putString("navApp", v.name).apply() }

    // region Session

    fun startDemo() {
        prefs.edit().putBoolean("demoMode", true).apply()
        session = Session.DEMO
        viewModelScope.launch { refresh() }
    }

    /** Called once Supabase has a session (sign-in, confirmed sign-up or password reset). */
    suspend fun didSignIn() {
        busy = true
        try {
            me = remote.me()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            api.auth.signOut()
            error = e.message
            return
        } finally {
            busy = false
        }
        session = Session.SIGNED_IN
        // The welcome screen (and its coroutine scope) goes away now: keep loading in the model's scope.
        viewModelScope.launch {
            store.refreshEntitlements()
            refresh()
        }
    }

    fun signOut() {
        viewModelScope.launch { api.auth.signOut() }
        prefs.edit().putBoolean("demoMode", false).apply()
        routeCacheFile.delete()
        route = null
        me = null
        session = Session.SIGNED_OUT
    }

    /** Server-side Pro (AI label reading is checked there). Only signed-in accounts have a server plan. */
    private suspend fun syncPro(productId: String, token: String) {
        if (session != Session.SIGNED_IN) return
        runCatching { backend.syncPurchase(productId, token) }
    }

    suspend fun deleteAccount() {
        try {
            backend.deleteAccount()
            signOut()
        } catch (e: Exception) {
            error = e.message
        }
    }

    // endregion
    // region Route

    suspend fun refresh() {
        flushOutbox()
        try {
            if (me == null) me = backend.me()
            val id = route?.id
            val fresh = id?.let { runCatching { backend.route(it) }.getOrNull() }
            if (fresh != null && fresh.status != RouteStatus.COMPLETED) updateRoute(fresh) else updateRoute(backend.activeRoute())
        } catch (e: ApiError) {
            when (e.code) {
                "UNAUTHENTICATED" -> signOut()
                "OFFLINE" -> {} // Keep the cached route.
                else -> error = e.message
            }
        } catch (e: Exception) {
            error = e.message
        }
    }

    fun updateRoute(r: RouteDto?) {
        route = r
        if (r != null) runCatching { routeCacheFile.writeText(json.encodeToString(r)) } else routeCacheFile.delete()
    }

    /** Creates today's route if there is none, starting where the driver is. */
    private suspend fun ensureRoute(): RouteDto {
        route?.takeIf { it.status != RouteStatus.COMPLETED }?.let { return it }
        val start = location.current() ?: LatLng(36.62226, -4.49986)
        val r = backend.createRoute("Ruta del ${Fmt.day(Instant.now().toString())}", start, "Mi ubicación")
        updateRoute(r)
        return r
    }

    /** Where to look for places first: the driver, or the start of the route. */
    val searchCenter: LatLng?
        get() = location.last.value?.let { LatLng(it.latitude, it.longitude) }
            ?: route?.start?.let { s -> if (s.lat != null && s.lng != null) LatLng(s.lat, s.lng) else null }

    /** Adds a stop. Returns false when the free plan is full (the paywall is shown instead). */
    suspend fun addDelivery(d: NewDelivery, isPro: Boolean): Boolean = try {
        val r = ensureRoute()
        if (!isPro && r.deliveries.size >= PlanLimits.FREE_STOPS) {
            paywall = PaywallReason.STOPS
            false
        } else {
            updateRoute(backend.addDelivery(r.id, d))
            true
        }
    } catch (e: Exception) {
        error = e.message
        false
    }

    suspend fun removeDelivery(d: DeliveryDto) {
        val r = route ?: return
        try { updateRoute(backend.removeDelivery(r.id, d.id)) } catch (e: Exception) { error = e.message }
    }

    suspend fun optimize(mode: OptimizationMode, isPro: Boolean, fromHere: Boolean = false) {
        val r = route ?: return
        if (!isPro) {
            if (r.openCount > PlanLimits.FREE_STOPS) { paywall = PaywallReason.STOPS; return }
            if (mode !in PlanLimits.freeModes) { paywall = PaywallReason.MODE; return }
            if (fromHere) { paywall = PaywallReason.RECALC; return }
        }
        busy = true
        try {
            val pos = if (fromHere) location.current() else null
            val res = backend.optimize(r.id, mode, pos)
            lastSavings = res.savings
            updateRoute(res.route)
        } catch (e: Exception) {
            error = e.message
        } finally {
            busy = false
        }
    }

    suspend fun startRoute() {
        val r = route ?: return
        if (r.status == RouteStatus.IN_PROGRESS) return
        try { updateRoute(backend.start(r.id)) } catch (e: Exception) { error = e.message }
    }

    suspend fun complete() {
        val r = route ?: return
        flushOutbox()
        try { updateRoute(backend.complete(r.id)) } catch (e: Exception) { error = e.message }
    }

    /** Marks a stop. Applied locally at once, queued, and sent when there is network. */
    fun mark(d: DeliveryDto, kind: ClientEvent.Kind, reason: FailureReason? = null) {
        val r = route ?: return
        val list = r.deliveries.map {
            if (it.id != d.id) it else when (kind) {
                ClientEvent.Kind.DELIVERY_COMPLETED -> it.copy(status = DeliveryStatus.DELIVERED)
                ClientEvent.Kind.DELIVERY_FAILED -> it.copy(status = DeliveryStatus.FAILED, failureReason = reason)
                ClientEvent.Kind.DELIVERY_SKIPPED -> it.copy(status = DeliveryStatus.SKIPPED)
                ClientEvent.Kind.DELIVERY_RESET -> it.copy(status = DeliveryStatus.PENDING)
                ClientEvent.Kind.OFF_ROUTE_DETECTED -> it
            }
        }
        updateRoute(r.copy(deliveries = list, deliveriesDone = list.count { it.status == DeliveryStatus.DELIVERED }))
        vibrate(30)
        pendingEvents += ClientEvent(type = kind, deliveryId = d.id, reason = reason)
        saveOutbox()
        viewModelScope.launch { flushOutbox() }
    }

    suspend fun flushOutbox() {
        val r = route ?: return
        if (pendingEvents.isEmpty()) return
        val batch = pendingEvents.toList()
        try {
            val fresh = backend.sendEvents(r.id, batch)
            pendingEvents.removeAll { e -> batch.any { it.id == e.id } }
            saveOutbox()
            updateRoute(fresh)
        } catch (_: Exception) {
            // Offline or server error: keep the queue for the next attempt.
        }
    }

    private fun saveOutbox() = runCatching { outboxFile.writeText(json.encodeToString(pendingEvents.toList())) }

    // endregion

    fun vibrate(ms: Long) {
        val v = ctx.getSystemService(Vibrator::class.java) ?: return
        v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    /** Opens the stop in the driver's navigation app (Google Maps, Waze or the phone's default map app). */
    fun navigate(context: Context, d: DeliveryDto) {
        val lat = d.lat ?: return
        val lng = d.lng ?: return
        val intents = when (navApp) {
            NavApp.GOOGLE -> listOf(
                Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$lat,$lng&mode=d")).setPackage("com.google.android.apps.maps"),
                Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$lat,$lng&travelmode=driving")),
            )
            NavApp.WAZE -> listOf(
                Intent(Intent.ACTION_VIEW, Uri.parse("waze://?ll=$lat,$lng&navigate=yes")),
                Intent(Intent.ACTION_VIEW, Uri.parse("https://waze.com/ul?ll=$lat,$lng&navigate=yes")),
            )
            else -> listOf(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lng?q=$lat,$lng")))
        }
        for (i in intents) {
            if (runCatching { context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
        }
        error = "No hay ninguna app de mapas para abrir el destino."
    }

    fun call(context: Context, phone: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
