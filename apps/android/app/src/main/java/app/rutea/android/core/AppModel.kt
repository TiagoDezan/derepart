package app.rutea.android.core

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.Instant
import java.time.LocalDate

/**
 * App state: session, the route of the day, the offline event queue and preferences (same as iOS AppModel).
 * One per process and not per screen: the arrival service and the notification buttons work without the activity.
 */
class AppModel private constructor(app: Context) {
    enum class Session { SIGNED_OUT, DEMO, SIGNED_IN }

    private val ctx: Context = app
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs = app.getSharedPreferences("rutea", Context.MODE_PRIVATE)
    val api = ApiClient(app)
    private val demo by lazy { DemoBackend(app) }
    private val remote by lazy { RemoteBackend(api) }
    val location = LocationService(app)
    val records = LocalRecords(app.filesDir)
    val guidance = Guidance(app, scope) { from, to -> backend.directions(from, to, route?.id) }
    lateinit var store: Store
        private set

    var session by mutableStateOf(Session.SIGNED_OUT); private set
    var me by mutableStateOf<MeDto?>(null); private set
    var route by mutableStateOf<RouteDto?>(null); private set
    var lastSavings by mutableStateOf<Savings?>(null)
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var paywall by mutableStateOf<PaywallReason?>(null)
    /** The driver's own vehicle, the ones the server can plan for, and the places they go to often. */
    var vehicle by mutableStateOf<VehicleDto?>(null); private set
    var vehicleTypes by mutableStateOf(VehicleType.entries - VehicleType.TRUCK); private set
    var places by mutableStateOf<List<SavedPlaceDto>>(emptyList()); private set
    /** Companies this person belongs to, whether new ones can be made, and the routes still to do. */
    var companies by mutableStateOf<List<CompanyDto>>(emptyList()); private set
    var fleetEnabled by mutableStateOf(false); private set
    var openRoutes by mutableStateOf<List<RouteSummaryDto>>(emptyList()); private set
    /** The company route a manager has open. While it is set, new stops go there and not to the driver's own route. */
    var companyDraft by mutableStateOf<RouteDto?>(null)
    /** Chosen by hand among several: a refresh doesn't change it for the server's choice. */
    private var pickedRoute: String? = null
    private var lastShared = Instant.EPOCH
    var splashing by mutableStateOf(false)
    val pendingEvents = mutableStateListOf<ClientEvent>()
    var appearance by mutableStateOf(prefs.getString("appearance", "system") ?: "system"); private set
    var navApp by mutableStateOf(runCatching { NavApp.valueOf(prefs.getString("navApp", "GOOGLE")!!) }.getOrDefault(NavApp.GOOGLE)); private set

    /** Notice on arrival, also with another app in front. */
    var arrivalAlerts by mutableStateOf(prefs.getBoolean("arrivalAlerts", true)); private set
    /** "Entregado" asks for a photo or signature first. */
    var askProof by mutableStateOf(prefs.getBoolean("askProof", false)); private set

    /** Asked for from outside the screen that answers: widget, notifications, "Navegar" with Rutea's GPS. */
    var link by mutableStateOf<AppLink?>(null)
    var openGps by mutableStateOf(false)
    var failingStop by mutableStateOf<String?>(null)

    // Review and Pro reminders.
    private var nudges = runCatching { json.decodeFromString<Nudges>(prefs.getString("nudges", null)!!) }.getOrDefault(Nudges())
        set(v) { field = v; prefs.edit().putString("nudges", json.encodeToString(v)).apply() }
    /** QA: both reminders are due, also in demo mode. */
    private var nudgesDue = false
    private fun today() = LocalDate.now().toEpochDay()

    fun makeNudgesDue() {
        nudgesDue = true
        var n = Nudges()
        for (day in 1 until Nudges.OFFER_USE_DAYS) n = n.opened(today() - day)
        for (route in 1 until Nudges.FIRST_REVIEW_ROUTES) n = n.finished("$route")
        nudges = n
    }
    fun paywallShown() { nudges = nudges.offered(today()) }

    /** Hoy is on screen with nothing else going on: true shows the plans. */
    fun offersPro(): Boolean {
        if (session != Session.SIGNED_IN && !nudgesDue) return false
        if (store.isPro || (!nudgesDue && (!store.checked || store.plans.isEmpty()))) return false
        return route?.status != RouteStatus.IN_PROGRESS && link == null && paywall == null && error == null && nudges.offersPro(today())
    }

    /** The last stop is closed. True: a good moment to ask for a review. */
    fun routeFinished(r: RouteDto): Boolean {
        if ((session != Session.SIGNED_IN && !nudgesDue) || r.deliveries.none { it.status == DeliveryStatus.DELIVERED }) return false
        nudges = nudges.finished(r.id)
        return nudges.asksReview(today())
    }
    fun reviewAsked() { nudges = nudges.reviewed(today()) }

    /** The activity is on screen. */
    var inFront = false
        set(v) { field = v; if (v) { nudges = nudges.opened(today()); RoutePresence.update(ctx, this) } }

    val backend: Backend get() = if (session == Session.DEMO) demo else remote

    private val outboxFile = File(app.filesDir, "outbox.json")
    private val placesCacheFile = File(app.filesDir, "savedplaces.json")
    private val routeCacheFile = File(app.filesDir, "route.json")

    private var started = false

    /** Called once by the activity with the launch flags (QA: --ez demo true, --ez forcePro true). */
    fun start(demoFlag: Boolean, forcePro: Boolean) {
        if (started) return
        started = true
        store = Store(ctx, scope, forcePro)
        store.onProPurchase = { id, token -> syncPro(id, token) }
        runCatching { pendingEvents.addAll(json.decodeFromString<List<ClientEvent>>(outboxFile.readText())) }
        when {
            demoFlag || prefs.getBoolean("demoMode", false) -> session = Session.DEMO
            api.auth.isSignedIn -> {
                session = Session.SIGNED_IN
                route = runCatching { json.decodeFromString<RouteDto>(routeCacheFile.readText()) }.getOrNull()
            }
        }
        openRecords()
        scope.launch { store.load() }
        if (session != Session.SIGNED_OUT) scope.launch { refresh() }
    }

    fun chooseAppearance(v: String) { appearance = v; prefs.edit().putString("appearance", v).apply() }
    fun chooseNavApp(v: NavApp) { navApp = v; prefs.edit().putString("navApp", v.name).apply() }

    fun chooseArrivalAlerts(v: Boolean) { arrivalAlerts = v; prefs.edit().putBoolean("arrivalAlerts", v).apply(); RoutePresence.update(ctx, this) }
    /** A lapsed subscription must not ask for a proof that can't be saved. */
    val asksProof: Boolean get() = askProof && proves(route?.company)
    /** What the people of the company can do, to ask for it in a stop. */
    var teamSkills by mutableStateOf<List<String>>(emptyList())
    var sendingProofs = false
    /** Pro: runs `action`, or shows the plans. */
    fun pro(reason: PaywallReason, action: () -> Unit) { if (store.isPro) action() else paywall = reason }

    fun chooseAskProof(v: Boolean) { askProof = v; prefs.edit().putBoolean("askProof", v).apply() }

    // region Session

    /** The account is remembered so proofs and address notes are there without network too. */
    private fun openRecords() {
        if (session == Session.SIGNED_IN) me?.user?.id?.let { prefs.edit().putString("accountId", it).apply() }
        records.use(when (session) { Session.DEMO -> "demo"; Session.SIGNED_IN -> prefs.getString("accountId", null); Session.SIGNED_OUT -> null })
    }

    fun startDemo() {
        prefs.edit().putBoolean("demoMode", true).apply()
        session = Session.DEMO
        openRecords()
        scope.launch { refresh() }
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
        openRecords()
        // The welcome screen (and its coroutine scope) goes away now: keep loading in the model's scope.
        scope.launch {
            store.refreshEntitlements()
            refresh()
        }
    }

    fun signOut() {
        scope.launch { api.auth.signOut() }
        prefs.edit().putBoolean("demoMode", false).remove("accountId").apply()
        updateRoute(null)
        me = null
        vehicle = null
        keepPlaces(emptyList())
        companies = emptyList(); openRoutes = emptyList(); companyDraft = null; pickedRoute = null; fleetEnabled = false; teamSkills = emptyList()
        session = Session.SIGNED_OUT
        openRecords()
    }

    /** Server-side Pro (AI label reading is checked there). Only signed-in accounts have a server plan. */
    private suspend fun syncPro(productId: String, token: String) {
        if (session != Session.SIGNED_IN) return
        runCatching { backend.syncPurchase(productId, token) }
    }

    suspend fun deleteAccount() {
        try {
            backend.deleteAccount()
            records.eraseAll()
            signOut()
        } catch (e: Exception) {
            error = e.message
        }
    }

    // endregion
    // region Vehicle and places

    /** The vehicle of the route, or the one the next route will have. */
    val currentVehicle: VehicleType? get() = route?.takeIf { it.status != RouteStatus.COMPLETED }?.vehicle?.type ?: vehicle?.type

    private suspend fun loadProfile() {
        runCatching { backend.vehicle() }.getOrNull()?.let { vehicle = it }
        runCatching { backend.config() }.getOrNull()?.let { vehicleTypes = it.types; fleetEnabled = it.fleet }
        val saved = runCatching { backend.places() }.getOrNull()
        if (saved != null) keepPlaces(saved)
        else if (places.isEmpty() && session == Session.SIGNED_IN) places = runCatching { json.decodeFromString<List<SavedPlaceDto>>(placesCacheFile.readText()) }.getOrDefault(emptyList())
        loadCompanies()
    }

    /** Saves the vehicle and plans the route of the day for it. */
    suspend fun saveVehicle(v: VehicleDto): Boolean = try {
        vehicle = backend.saveVehicle(v)
        route?.takeIf { it.status != RouteStatus.COMPLETED }?.let { r ->
            updateRoute(backend.updateVehicle(r.id))
            if (route?.status == RouteStatus.IN_PROGRESS && route?.plan?.stale == true) measureAgain()
        }
        true
    } catch (e: Exception) { error = e.message; false }

    suspend fun savePlace(p: SavedPlaceDto): Boolean = try {
        val saved = backend.savePlace(p)
        keepPlaces(places.filter { it.id != saved.id } + saved)
        true
    } catch (e: Exception) { error = e.message; false }

    suspend fun deletePlace(p: SavedPlaceDto) {
        try { backend.deletePlace(p.id); keepPlaces(places.filter { it.id != p.id }) } catch (e: Exception) { error = e.message }
    }

    private fun keepPlaces(list: List<SavedPlaceDto>) {
        places = list.sortedWith(compareBy({ it.kind }, { it.label.lowercase() }))
        if (session == Session.SIGNED_IN && list.isNotEmpty()) runCatching { placesCacheFile.writeText(json.encodeToString(places)) } else placesCacheFile.delete()
    }

    // endregion
    // region Route

    suspend fun refresh() {
        flushOutbox()
        scope.launch { loadProfile() }
        scope.launch { sendProofs() }
        try {
            if (me == null) { me = backend.me(); openRecords() }
            // With a company, the route of today may have been assigned after another one was opened.
            val keeps = companies.isEmpty() || route?.status == RouteStatus.IN_PROGRESS || route?.id == pickedRoute
            val id = route?.id?.takeIf { keeps }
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

    /** The route on which stops are being added or changed: the driver's, or the one a manager is preparing. */
    val work: RouteDto? get() = companyDraft ?: route
    private fun setWork(r: RouteDto) { if (companyDraft != null) companyDraft = r else updateRoute(r) }

    fun updateRoute(r: RouteDto?) {
        route = r
        if (r != null) runCatching { routeCacheFile.writeText(json.encodeToString(r)) } else routeCacheFile.delete()
        RoutePresence.update(ctx, this)
    }

    /** Creates today's route if there is none, starting where the driver is (or at the start they chose). */
    private suspend fun ensureRoute(place: GeocodeCandidate? = null): RouteDto {
        companyDraft?.let { return it }
        route?.takeIf { it.status != RouteStatus.COMPLETED }?.let { return it }
        val start = place?.let { LatLng(it.lat, it.lng) } ?: location.current() ?: LatLng(36.62226, -4.49986)
        val r = backend.createRoute("Ruta del ${Fmt.day(Instant.now().toString())}", start, place?.formattedAddress ?: "Mi ubicación")
        updateRoute(r)
        return r
    }

    /** Changes where the route starts: an address, or null for the current location. */
    suspend fun setStart(place: GeocodeCandidate?) {
        try {
            val r = work?.takeIf { it.status != RouteStatus.COMPLETED } ?: run { ensureRoute(place); return }
            val start = place?.let { LatLng(it.lat, it.lng) } ?: location.current()
            if (start == null) { error = "No encontramos tu ubicación. Revisa el permiso de ubicación."; return }
            setWork(backend.updateStart(r.id, start, place?.formattedAddress ?: "Mi ubicación"))
        } catch (e: Exception) {
            error = e.message
        }
    }

    private var firstStopId by mutableStateOf(prefs.getString("firstStop", null))

    /** The stop the driver wants to begin with, chosen before leaving. null: the plan decides. */
    val firstStop: DeliveryDto?
        get() = route?.takeIf { it.status != RouteStatus.IN_PROGRESS }?.deliveries?.firstOrNull { it.id == firstStopId && it.status.isOpen }

    fun chooseFirstStop(d: DeliveryDto?) { firstStopId = d?.id; prefs.edit().putString("firstStop", d?.id).apply() }

    /** Where to look for places first: the driver, or the start of the route. */
    val searchCenter: LatLng?
        get() = companyDraft?.start?.position ?: location.last.value?.let { LatLng(it.latitude, it.longitude) }
            ?: route?.start?.let { s -> if (s.lat != null && s.lng != null) LatLng(s.lat, s.lng) else null }

    /** Adds a stop. Returns false when the free plan is full (the paywall is shown instead). */
    suspend fun addDelivery(d: NewDelivery, isPro: Boolean): Boolean = try {
        val r = ensureRoute()
        if (!isPro && r.company == null && r.deliveries.size >= PlanLimits.FREE_STOPS) {
            paywall = PaywallReason.STOPS
            false
        } else {
            val door = if (r.company == null) records.place(d.placeKey)?.point else null  // the door the driver saved
            setWork(backend.addDelivery(r.id, if (door == null) d else d.copy(lat = door.lat, lng = door.lng)))
            true
        }
    } catch (e: Exception) {
        error = e.message
        false
    }

    suspend fun updateDetails(d: DeliveryDto, phone: String?, notes: String?, size: PackageSize?, window: TimeWindow, load: StopLoad? = null): Boolean {
        val r = work ?: return false
        return try {
            setWork(backend.updateDetails(r.id, d, phone, notes, size, window, load))
            if (r.id == route?.id && r.status == RouteStatus.IN_PROGRESS && d.window != window) scope.launch { measureAgain() }
            true
        } catch (e: Exception) { error = e.message; false }
    }

    suspend fun removeDelivery(d: DeliveryDto) {
        val r = work ?: return
        try { setWork(backend.removeDelivery(r.id, d.id)) } catch (e: Exception) { error = e.message }
    }

    private var freeRouteId by mutableStateOf(prefs.getString("freeRoute", null))
    private var keptRouteId by mutableStateOf(prefs.getString("keptRoute", null))

    /**
     * "Libre": the driver decides the order of this route and nothing is optimised. Kept on the phone, because
     * for the server it isn't one more way of optimising.
     */
    val isFree: Boolean get() = route != null && freeRouteId == route?.id
    /** The plan only measures the driver's own order: another mode still has to optimise it. */
    val planKeepsOrder: Boolean get() = route != null && keptRouteId == route?.id

    fun chooseFree(on: Boolean) { freeRouteId = if (on) route?.id else null; prefs.edit().putString("freeRoute", freeRouteId).apply() }

    /** `keepOrder` only measures the stops in the order they are in. Returns false when there is no new plan. */
    suspend fun optimize(mode: OptimizationMode, isPro: Boolean, fromHere: Boolean = false, keepOrder: Boolean = false): Boolean {
        val r = work ?: return false
        val own = companyDraft == null
        if (!isPro && r.company == null) {
            if (r.openCount > PlanLimits.FREE_STOPS) { paywall = PaywallReason.STOPS; return false }
            if (mode !in PlanLimits.freeModes) { paywall = PaywallReason.MODE; return false }
            if (fromHere) { paywall = PaywallReason.RECALC; return false }
        }
        busy = true
        return try {
            val pos = if (fromHere) location.current() else null
            val res = backend.optimize(r.id, mode, pos, if (own) firstStop?.id else null, keepOrder)
            if (own) {
                lastSavings = res.savings
                keptRouteId = if (keepOrder) r.id else null
                prefs.edit().putString("keptRoute", keptRouteId).apply()
            }
            setWork(res.route)
            true
        } catch (e: Exception) {
            error = e.message
            false
        } finally {
            busy = false
        }
    }

    suspend fun startRoute() {
        val r = route ?: return
        if (r.status == RouteStatus.IN_PROGRESS) return
        try { updateRoute(backend.start(r.id)); chooseFirstStop(null) } catch (e: Exception) { error = e.message }
    }

    /**
     * The driver goes to another stop now. It changes at once, also without network; then the distances and
     * times are measured again from here (and with Pro, unless the route is "Libre", the rest of the stops are reordered too).
     */
    fun goNext(d: DeliveryDto) {
        if (d.id == route?.current?.id) return
        mark(d, ClientEvent.Kind.DELIVERY_NEXT, flush = false)
        scope.launch {
            flushOutbox()
            val r = route ?: return@launch
            if (pendingEvents.isNotEmpty() || r.current?.id != d.id) return@launch
            val res = runCatching { backend.optimize(r.id, r.optimizationMode, location.current(), d.id, keepOrder = !store.isPro || isFree) }.getOrNull() ?: return@launch
            // A stop closed in the meantime: what the server has now, not what it had then.
            val fresh = if (route?.current?.id == d.id) res.route else runCatching { backend.route(r.id) }.getOrNull()
            if (fresh != null && pendingEvents.isEmpty() && route?.id == fresh.id) updateRoute(fresh)
        }
    }

    /**
     * The plan no longer holds in the middle of the route: new times from here, with the same next stop.
     * With Pro, unless the route is "Libre", the stops after it are reordered too.
     */
    private suspend fun measureAgain() {
        flushOutbox()
        val r = route ?: return
        val next = r.current ?: return
        if (pendingEvents.isNotEmpty()) return
        val res = runCatching { backend.optimize(r.id, r.optimizationMode, location.current(), next.id, keepOrder = !store.isPro || isFree) }.getOrNull() ?: return
        if (pendingEvents.isEmpty() && route?.id == r.id && route?.current?.id == next.id) updateRoute(res.route)
    }

    suspend fun complete() {
        val r = route ?: return
        flushOutbox()
        try { updateRoute(backend.complete(r.id)) } catch (e: Exception) { error = e.message }
    }

    /** Marks a stop. Applied locally at once, queued, and sent when there is network. */
    fun mark(d: DeliveryDto, kind: ClientEvent.Kind, reason: FailureReason? = null, flush: Boolean = true) {
        val r = (route ?: return).let { if (kind == ClientEvent.Kind.DELIVERY_NEXT) it.movedToFront(d.id) else it }
        val list = r.deliveries.map {
            if (it.id != d.id) it else when (kind) {
                ClientEvent.Kind.DELIVERY_COMPLETED -> it.copy(status = DeliveryStatus.DELIVERED, deliveredAt = Instant.now().toString())
                ClientEvent.Kind.DELIVERY_FAILED -> it.copy(status = DeliveryStatus.FAILED, failureReason = reason)
                ClientEvent.Kind.DELIVERY_SKIPPED -> it.copy(status = DeliveryStatus.SKIPPED)
                ClientEvent.Kind.DELIVERY_RESET -> it.copy(status = DeliveryStatus.PENDING)
                ClientEvent.Kind.DELIVERY_NEXT, ClientEvent.Kind.OFF_ROUTE_DETECTED -> it
            }
        }
        updateRoute(r.copy(deliveries = list, deliveriesDone = list.count { it.status == DeliveryStatus.DELIVERED }))
        if (kind == ClientEvent.Kind.DELIVERY_COMPLETED) records.update(d.placeKey) { it.copy(visits = it.visits + 1) }
        vibrate(30)
        pendingEvents += ClientEvent(type = kind, deliveryId = d.id, reason = reason)
        saveOutbox()
        if (flush) scope.launch { flushOutbox() }
    }

    /** "Entregado" from a notification. Another stop, or one already closed, changes nothing. */
    suspend fun deliverFromOutside(stop: String) {
        start(demoFlag = false, forcePro = false)  // the button may have woken the process up
        if (route == null) refresh()
        route?.deliveries?.firstOrNull { it.id == stop && it.status.isOpen }?.let { mark(it, ClientEvent.Kind.DELIVERY_COMPLETED) }
        withTimeoutOrNull(7_000) { flushOutbox() }
    }

    /** When the driver gets to the stop, as well as it can be known now. */
    suspend fun customerMoment(d: DeliveryDto): CustomerMessage.Moment {
        val to = d.position ?: return CustomerMessage.Moment.OnTheWay
        val here = location.current()
        if (here != null) {
            if (here.meters(to) < 80) return CustomerMessage.Moment.Here
            if (guidance.state == Guidance.State.GUIDING && guidance.stopId == d.id) return CustomerMessage.Moment.Arriving(guidance.eta)
            val time = withTimeoutOrNull(5_000) { runCatching { backend.directions(here, to, route?.id) }.getOrNull()?.durationS }
            if (time != null) return CustomerMessage.Moment.Arriving(Instant.now().plusSeconds(time.toLong()))
        }
        val planned = Fmt.parse(d.etaAt)
        return if (planned != null && planned > Instant.now()) CustomerMessage.Moment.Arriving(planned) else CustomerMessage.Moment.OnTheWay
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
            scope.launch { sendProofs() }
        } catch (_: Exception) {
            // Offline or server error: keep the queue for the next attempt.
        }
    }

    /** Back in the app: what was marked or signed without network goes out now. */
    fun sendPending() { scope.launch { flushOutbox(); sendProofs() } }

    private fun saveOutbox() = runCatching { outboxFile.writeText(json.encodeToString(pendingEvents.toList())) }

    // endregion
    // region Companies

    /** Routes of a company this driver still has to do, apart from the one on screen. */
    val assignedRoutes: List<RouteSummaryDto>
        get() = openRoutes.filter { it.company != null && it.id != route?.id }.sortedWith(compareBy({ it.scheduledOn.orEmpty() }, { it.departTime.orEmpty() }))
    val ownOpenRoute: RouteSummaryDto? get() = openRoutes.firstOrNull { it.company == null && it.id != route?.id }

    suspend fun loadCompanies() {
        companies = runCatching { backend.companies() }.getOrNull() ?: return
        RoutePresence.update(ctx, this)
        if (companies.isEmpty() && route?.company == null) { openRoutes = emptyList(); return }
        val all = runCatching { backend.routes() }.getOrNull() ?: return
        openRoutes = all.filter { it.status != RouteStatus.COMPLETED && it.status != RouteStatus.CANCELLED }
    }

    private fun mayLeaveRoute(): Boolean {
        if (route?.status != RouteStatus.IN_PROGRESS) return true
        error = "Termina antes la ruta que tienes en curso."
        return false
    }

    /** The driver goes to another of their routes; the one on screen waits. */
    suspend fun switchRoute(id: String) {
        if (!mayLeaveRoute()) return
        try {
            flushOutbox()
            updateRoute(backend.route(id))
            pickedRoute = id
            loadCompanies()
        } catch (e: Exception) { error = e.message }
    }

    /** A route only the driver sees, next to the ones of the company. */
    suspend fun newOwnRoute() {
        if (!mayLeaveRoute()) return
        val before = route
        flushOutbox()
        updateRoute(null)
        try { pickedRoute = ensureRoute().id; loadCompanies() } catch (e: Exception) { updateRoute(before); error = e.message }
    }

    /** After leaving or deleting a company. */
    suspend fun left(company: String) {
        if (route?.company?.id == company) updateRoute(null)
        companies = companies.filter { it.id != company }
        refresh()
    }

    /** The route in progress is of a company and the driver agreed to be seen. */
    val isSharing: Boolean
        get() = route?.takeIf { it.status == RouteStatus.IN_PROGRESS }?.company?.let { c -> companies.any { it.id == c.id && it.shareLocation } } == true

    suspend fun setShareLocation(company: String, share: Boolean): Boolean = try {
        val fresh = backend.setShareLocation(company, share)
        companies = companies.map { if (it.id == fresh.id) fresh else it }
        RoutePresence.update(ctx, this)
        true
    } catch (e: Exception) { error = e.message; false }

    /** Called with every position while a route is being driven. Only the last one matters: a lost one isn't sent again. */
    fun moved(here: android.location.Location) {
        val id = route?.id ?: return
        if (!isSharing || here.accuracy > 200 || Instant.now() < lastShared.plusSeconds(15)) return
        lastShared = Instant.now()
        scope.launch { runCatching { backend.sendPosition(id, LatLng(here.latitude, here.longitude)) } }
    }

    // endregion

    fun vibrate(ms: Long) {
        val v = ctx.getSystemService(Vibrator::class.java) ?: return
        v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    /** Opens the stop in the driver's navigation app (Google Maps, Waze or the phone's default map app). */
    fun navigate(context: Context, d: DeliveryDto) {
        val lat = d.lat ?: return
        val lng = d.lng ?: return
        if (navApp == NavApp.RUTEA) { openGps = true; return }
        guidance.end()  // two voices at once would be worse than none
        val bike = currentVehicle == VehicleType.BICYCLE
        val intents = when (navApp) {
            NavApp.GOOGLE -> listOf(
                Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$lat,$lng&mode=${if (bike) "b" else "d"}")).setPackage("com.google.android.apps.maps"),
                Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$lat,$lng&travelmode=${RouteExport.travelMode(currentVehicle)}")),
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

    companion object {
        @SuppressLint("StaticFieldLeak")  // it only holds the application context
        private var shared: AppModel? = null

        fun get(context: Context): AppModel = shared ?: AppModel(context.applicationContext).also { shared = it }
    }
}
