package app.rutea.android.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

/** What the driver goes in: it decides the roads, the times and the GPS (same as iOS Vehicle.swift). */
@Serializable
enum class VehicleType(val label: String) {
    @SerialName("car") CAR("Coche"),
    @SerialName("motorbike") MOTORBIKE("Moto"),
    @SerialName("van") VAN("Furgoneta"),
    @SerialName("bicycle") BICYCLE("Bicicleta"),
    @SerialName("truck") TRUCK("Camión"),
    @SerialName("other") OTHER("Otro"),
}

/** null: the usual size of a big truck. */
@Serializable
data class TruckSize(val heightM: Double? = null, val widthM: Double? = null, val lengthM: Double? = null, val weightT: Double? = null)

@Serializable
data class VehicleDto(
    val id: String = "",
    val name: String = "Mi vehículo",
    val type: VehicleType = VehicleType.CAR,
    val fuelConsumptionL100: Double? = null,
    val fuelPriceEurL: Double? = null,
    val truck: TruckSize? = null,
    val isDefault: Boolean = true,
    /** null when an older server doesn't know them; empty clears them. */
    val plate: String? = null,
    val brand: String? = null,
    val model: String? = null,
    /** Parcels that fit. */
    val capacity: Int? = null,
) {
    val identity: VehicleIdentity get() = VehicleIdentity(type, plate, brand, model, capacity)

    /** The capacity goes also when it is empty: the server keeps the one it has when it isn't mentioned. */
    fun body(): JsonObject = JsonObject(json.encodeToJsonElement(this).jsonObject + ("capacity" to JsonPrimitive(capacity)))
}

/** The vehicle a route was planned for. */
@Serializable data class RouteVehicle(val type: VehicleType = VehicleType.CAR, val truck: TruckSize? = null)

@Serializable data class PublicConfigDto(val vehicles: List<String>? = null, /** New companies can be made. */ val fleet: Boolean = false) {
    /** Types this version doesn't know are left out. Older servers don't say: everything but the truck. */
    val types: List<VehicleType>
        get() = vehicles?.mapNotNull { v -> runCatching { json.decodeFromString<VehicleType>("\"$v\"") }.getOrNull() } ?: (VehicleType.entries - VehicleType.TRUCK)
}

@Serializable
enum class PlaceKind(val label: String) {
    @SerialName("warehouse") WAREHOUSE("Almacén"),
    @SerialName("office") OFFICE("Oficina"),
    @SerialName("customer") CUSTOMER("Cliente habitual"),
    @SerialName("home") HOME("Casa"),
    @SerialName("other") OTHER("Otro lugar"),
}

/** A warehouse, an office or an address the driver goes to often. */
@Serializable
data class SavedPlaceDto(
    val id: String = "",
    val kind: PlaceKind = PlaceKind.OTHER,
    val label: String = "",
    val address: String = "",
    val street: String? = null,
    val number: String? = null,
    val postalCode: String? = null,
    val city: String? = null,
    val province: String? = null,
    val lat: Double = 0.0,
    val lng: Double = 0.0,
) {
    fun candidate() = GeocodeCandidate(address, street ?: address, number, postalCode, city, province, lat = lat, lng = lng, score = 1.0)

    /** Ready for the confirmation sheet. */
    fun recognition(): RecognitionResult {
        val c = candidate()
        return RecognitionResult(
            ParsedLabel(label.takeIf { kind == PlaceKind.CUSTOMER }, street = c.street, number = number, postalCode = postalCode, city = city, province = province),
            confidence = 1.0, usedAi = false, aiSuggested = false, geocode = GeocodeResponse("ok", c, listOf(c)),
        )
    }

    /** Takes the address of `p`; the id, the kind and a name already written stay. */
    fun at(p: PlaceSuggestion): SavedPlaceDto {
        val c = p.candidate()
        val name = label.ifBlank { if (p.isBusiness) p.name.take(60) else kind.label.takeIf { kind != PlaceKind.OTHER }.orEmpty() }
        return copy(
            label = name, address = c.formattedAddress, street = c.street, number = c.number, postalCode = c.postalCode, city = c.city, province = c.province,
            lat = c.lat, lng = c.lng,
        )
    }

    companion object {
        /** null when the stop has no place on the map. */
        fun of(d: DeliveryDto): SavedPlaceDto? = d.position?.let {
            SavedPlaceDto("", PlaceKind.CUSTOMER, d.recipientName.orEmpty().take(60), d.formattedAddress, d.street, d.number, d.postalCode, d.city, d.province, it.lat, it.lng)
        }
    }
}

/** When a stop accepts the delivery, "HH:mm". Either end can be open. */
data class TimeWindow(val start: String? = null, val end: String? = null) {
    val label: String?
        get() = when {
            start != null && end != null -> "$start–$end"
            end != null -> "hasta las $end"
            start != null -> "desde las $start"
            else -> null
        }
    /** The server refuses a slot that ends before it starts. */
    val valid: Boolean get() = start == null || end == null || start < end
}

val DeliveryDto.window: TimeWindow get() = TimeWindow(timeWindowStart, timeWindowEnd)
/** The plan gets there after the window closes. */
val DeliveryDto.isLate: Boolean get() = status.isOpen && windowViolated
