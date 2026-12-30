package app.rutea.android.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/**
 * What the app needs from the server. [RemoteBackend] talks to apps/api;
 * [DemoBackend] keeps everything on the device (demo mode, store review, previews).
 */
interface Backend : FleetBackend, CompanyToolsBackend {
    suspend fun me(): MeDto
    suspend fun activeRoute(): RouteDto?
    suspend fun routes(): List<RouteSummaryDto>
    suspend fun route(id: String): RouteDto
    suspend fun createRoute(name: String?, start: LatLng, label: String): RouteDto
    suspend fun deleteRoute(id: String)
    suspend fun updateStart(routeId: String, start: LatLng, label: String): RouteDto
    suspend fun addDelivery(routeId: String, d: NewDelivery): RouteDto
    /** Phone, notes and size. An empty field clears it. `load`: only for the stops of a company. */
    suspend fun updateDetails(routeId: String, d: DeliveryDto, phone: String?, notes: String?, size: PackageSize?, window: TimeWindow, load: StopLoad?): RouteDto
    suspend fun removeDelivery(routeId: String, deliveryId: String): RouteDto
    /** `first`: the stop the driver wants to begin with. `keepOrder`: only measure the order as it is. */
    suspend fun optimize(routeId: String, mode: OptimizationMode, position: LatLng?, first: String?, keepOrder: Boolean): OptimizeResultDto
    suspend fun start(routeId: String): RouteDto
    suspend fun sendEvents(routeId: String, events: List<ClientEvent>): RouteDto
    suspend fun complete(routeId: String): RouteDto
    suspend fun recognize(text: String, confidence: Double?, allowAi: Boolean): RecognitionResult
    /** Field by field: the server cross-checks number, postal code and town. */
    suspend fun geocode(address: AddressFields): GeocodeResponse
    /** Search as you type; `near` only orders the results. */
    suspend fun suggest(text: String, near: LatLng?): List<PlaceSuggestion>
    /** Turn-by-turn directions, for the vehicle of the route. */
    suspend fun directions(from: LatLng, to: LatLng, routeId: String?): DirectionsDto
    /** The vehicles this server can plan for, and whether it has companies. */
    suspend fun config(): PublicConfigDto
    /** The driver's own vehicle; null when there is none yet. */
    suspend fun vehicle(): VehicleDto?
    suspend fun saveVehicle(v: VehicleDto): VehicleDto
    /** Plans the route for the driver's current vehicle from now on. */
    suspend fun updateVehicle(routeId: String): RouteDto
    suspend fun places(): List<SavedPlaceDto>
    /** A new place when it has no id. */
    suspend fun savePlace(p: SavedPlaceDto): SavedPlaceDto
    suspend fun deletePlace(id: String)
    suspend fun stats(): StatsDto
    suspend fun deleteAccount()
    /** Sends a Google Play purchase so the server can verify Rutea Pro (AI label reading is checked there). */
    suspend fun syncPurchase(productId: String, purchaseToken: String)
}

class RemoteBackend(private val api: ApiClient) : Backend, FleetBackend by RemoteFleet(api), CompanyToolsBackend by RemoteCompanyTools(api) {
    @Serializable private class ActiveWrapper(val route: RouteDto? = null)
    @Serializable private class EventsResult(val route: RouteDto)
    @Serializable private class CreateRoute(val name: String?, val start: Start, val optimizationMode: String = "balanced") {
        @Serializable class Start(val lat: Double, val lng: Double, val label: String)
    }
    @Serializable private class UpdateStart(val start: CreateRoute.Start)
    @Serializable private class Optimize(val position: LatLng?, val optimizationMode: OptimizationMode, val firstDeliveryId: String?, val keepOrder: Boolean)
    @Serializable private class Events(val events: List<ClientEvent>)
    @Serializable private class Complete(val skipRemaining: Boolean = true)
    @Serializable private class Recognize(val text: String, val ocrConfidence: Double?, val allowAi: Boolean)
    @Serializable private class Suggest(val q: String, val lat: Double?, val lng: Double?)
    @Serializable private class Places(val places: List<PlaceSuggestion>)
    @Serializable private class Directions(val from: LatLng, val to: LatLng, val routeId: String?)
    @Serializable private class Empty
    @Serializable private class Purchase(val productId: String, val purchaseToken: String)
    @Serializable private class PurchaseResult(val pro: Boolean)

    override suspend fun me(): MeDto = api.get("/api/me")
    override suspend fun activeRoute(): RouteDto? = api.get<ActiveWrapper>("/api/routes/active").route
    override suspend fun routes(): List<RouteSummaryDto> = api.get("/api/routes")
    override suspend fun route(id: String): RouteDto = api.get("/api/routes/$id")
    override suspend fun createRoute(name: String?, start: LatLng, label: String): RouteDto =
        api.post("/api/routes", CreateRoute(name, CreateRoute.Start(start.lat, start.lng, label)))
    override suspend fun deleteRoute(id: String) = api.delete("/api/routes/$id")
    override suspend fun updateStart(routeId: String, start: LatLng, label: String): RouteDto =
        api.decode(api.send("PATCH", "/api/routes/$routeId", json.encodeToString(UpdateStart(CreateRoute.Start(start.lat, start.lng, label)))))
    override suspend fun addDelivery(routeId: String, d: NewDelivery): RouteDto = api.post("/api/routes/$routeId/deliveries", d)
    override suspend fun updateDetails(routeId: String, d: DeliveryDto, phone: String?, notes: String?, size: PackageSize?, window: TimeWindow, load: StopLoad?): RouteDto {
        // Nulls must travel, or a field could never be cleared. Priority and country too: older servers reset what is missing.
        val body = buildJsonObject {
            put("phone", phone)
            put("notes", notes)
            put("packageSize", size?.let { json.encodeToJsonElement(it) } ?: JsonNull)
            put("priority", json.encodeToJsonElement(d.priority))
            put("country", d.country)
            put("timeWindowStart", window.start)
            put("timeWindowEnd", window.end)
            if (load != null) { put("parcels", load.parcels); put("skills", json.encodeToJsonElement(load.skills)) }
        }
        return api.decode(api.send("PATCH", "/api/routes/$routeId/deliveries/${d.id}", body.toString()))
    }
    override suspend fun removeDelivery(routeId: String, deliveryId: String): RouteDto =
        api.deleteReturning("/api/routes/$routeId/deliveries/$deliveryId")
    override suspend fun optimize(routeId: String, mode: OptimizationMode, position: LatLng?, first: String?, keepOrder: Boolean): OptimizeResultDto =
        api.post("/api/routes/$routeId/optimize", Optimize(position, mode, first, keepOrder))
    override suspend fun start(routeId: String): RouteDto = api.post("/api/routes/$routeId/start", Empty())
    override suspend fun sendEvents(routeId: String, events: List<ClientEvent>): RouteDto =
        api.post<EventsResult, Events>("/api/routes/$routeId/events", Events(events)).route
    override suspend fun complete(routeId: String): RouteDto = api.post("/api/routes/$routeId/complete", Complete())
    override suspend fun recognize(text: String, confidence: Double?, allowAi: Boolean): RecognitionResult =
        api.post("/api/recognition/text", Recognize(text, confidence, allowAi))
    override suspend fun geocode(address: AddressFields): GeocodeResponse = api.post("/api/geocode", address)
    override suspend fun suggest(text: String, near: LatLng?): List<PlaceSuggestion> =
        api.post<Places, Suggest>("/api/geocode/suggest", Suggest(text, near?.lat, near?.lng)).places
    override suspend fun directions(from: LatLng, to: LatLng, routeId: String?): DirectionsDto = api.post("/api/directions", Directions(from, to, routeId))
    override suspend fun config(): PublicConfigDto = api.get("/api/config")
    override suspend fun vehicle(): VehicleDto? = api.get<List<VehicleDto>>("/api/vehicles").let { all -> all.firstOrNull { it.isDefault } ?: all.firstOrNull() }
    override suspend fun saveVehicle(v: VehicleDto): VehicleDto = if (v.id.isEmpty()) api.post("/api/vehicles", v.body()) else api.put("/api/vehicles/${v.id}", v.body())
    // null means "my own vehicle", so it has to travel.
    override suspend fun updateVehicle(routeId: String): RouteDto = api.decode(api.send("PATCH", "/api/routes/$routeId", """{"vehicleId":null}"""))
    override suspend fun places(): List<SavedPlaceDto> = api.get("/api/places")
    override suspend fun savePlace(p: SavedPlaceDto): SavedPlaceDto = if (p.id.isEmpty()) api.post("/api/places", p) else api.put("/api/places/${p.id}", p)
    override suspend fun deletePlace(id: String) = api.delete("/api/places/$id")
    override suspend fun stats(): StatsDto = api.get("/api/stats")
    override suspend fun deleteAccount() = api.delete("/api/me")
    override suspend fun syncPurchase(productId: String, purchaseToken: String) {
        api.post<PurchaseResult, Purchase>("/api/billing/play", Purchase(productId, purchaseToken))
    }
}
