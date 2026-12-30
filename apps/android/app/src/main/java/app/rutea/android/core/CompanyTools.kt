package app.rutea.android.core

import android.graphics.Bitmap
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.ByteArrayOutputStream
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate

// What a company has besides its routes. Mirrors packages/shared/src/dto.ts and iOS CompanyTools.swift.

/** What the company knows about a door, written by any of its people. */
@Serializable
data class DoorDto(val note: String? = null, val lat: Double? = null, val lng: Double? = null, val by: String? = null, val updatedAt: String = "") {
    val point: LatLng? get() = if (lat != null && lng != null) LatLng(lat, lng) else null
}

/** The proof the company received of a stop. */
@Serializable
data class SharedProofDto(val at: String, val addedAt: String? = null, val receivedBy: String? = null, val hasPhoto: Boolean = false, val hasSignature: Boolean = false)

enum class ProofImage { PHOTO, SIGNATURE }

/** Parcels of a stop and what its driver has to be able to do. */
data class StopLoad(val parcels: Int = 1, val skills: List<String> = emptyList()) {
    val label: String? get() = if (parcels > 1) parcelsText(parcels) else null
}

val DeliveryDto.load: StopLoad get() = StopLoad(parcels ?: 1, skills.orEmpty())

fun parcelsText(n: Int): String = if (n == 1) "1 bulto" else "$n bultos"

/** "Frío" and "FRIO" are the same one. */
object Skill {
    fun key(s: String): String = Normalizer.normalize(s.trim(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()
    fun has(list: List<String>, s: String): Boolean = list.any { key(it) == key(s) }
    fun union(lists: List<List<String>>): List<String> = lists.flatten().distinctBy(::key).sortedBy(::key)
}

/** Why a route is not for this driver; empty when it is. `capacity`: only when the parcels don't fit. */
fun loadProblems(name: String, parcels: Int, capacity: Int?, missing: List<String>): List<String> = listOfNotNull(
    capacity?.let { "Son ${parcelsText(parcels)} y en el vehículo de $name caben $it." },
    missing.takeIf { it.isNotEmpty() }?.let { "$name no tiene: ${it.joinToString(", ")}." },
)

fun loadProblems(who: CompanyMemberDto, stops: List<DeliveryDto>): List<String> {
    val parcels = stops.sumOf { it.load.parcels }
    return loadProblems(who.name, parcels, who.vehicle.capacity?.takeIf { parcels > it }, Skill.union(stops.map { it.load.skills }).filterNot { Skill.has(who.skills, it) })
}

@Serializable
data class DriverReportDto(
    /** null: people who are no longer there, or routes nobody took. */
    val driver: NamedRef? = null,
    val routes: Int = 0,
    val delivered: Int = 0,
    val failed: Int = 0,
    val skipped: Int = 0,
    val distanceM: Double = 0.0,
    val timeS: Double = 0.0,
) {
    /** "93 %"; null when nothing was tried. */
    val rate: String? get() = (delivered + failed).takeIf { it > 0 }?.let { "${Math.round(delivered * 100.0 / it)} %" }

    operator fun plus(o: DriverReportDto) = DriverReportDto(null, routes + o.routes, delivered + o.delivered, failed + o.failed, skipped + o.skipped, distanceM + o.distanceM, timeS + o.timeS)
}

/** One line of a spreadsheet, still to be found on the map. */
@Serializable
data class ImportRowDto(
    val line: Int,
    val recipientName: String? = null,
    val phone: String? = null,
    val street: String? = null,
    val number: String? = null,
    val complement: String? = null,
    val postalCode: String? = null,
    val city: String? = null,
    val notes: String? = null,
    val timeWindowStart: String? = null,
    val timeWindowEnd: String? = null,
    val parcels: Int = 1,
    val skills: List<String> = emptyList(),
) {
    val address: AddressFields get() = AddressFields(street.orEmpty(), number, postalCode, city)
    val window: TimeWindow get() = TimeWindow(timeWindowStart, timeWindowEnd)
    val load: StopLoad get() = StopLoad(parcels, skills)
    val text: String get() = listOfNotNull(recipientName, listOfNotNull(street, number).joinToString(" ").nilIfEmpty(), city).joinToString(" · ")

    fun recognition(found: GeocodeResponse?) = RecognitionResult(
        ParsedLabel(recipientName, phone, street, number, complement, postalCode, city, notes = notes), confidence = 1.0, usedAi = false, aiSuggested = false, geocode = found,
    )

    /** The stop, when the address is so clear that nobody has to check it; null otherwise. */
    fun delivery(found: GeocodeResponse?): NewDelivery? {
        val c = found?.best ?: return null
        if (c.isApproximate || !recognition(found).isConfident) return null
        return NewDelivery(
            recipientName, phone, c.street ?: street ?: c.formattedAddress, c.number ?: number, complement, c.postalCode ?: postalCode, c.city ?: city, c.province, c.country,
            c.formattedAddress, c.lat, c.lng, notes, if (notes?.lowercase()?.contains("urgente") == true) Priority.URGENT else Priority.NORMAL,
            timeWindowStart = timeWindowStart, timeWindowEnd = timeWindowEnd, confidence = 1.0, parcels = parcels, skills = skills,
        )
    }
}

private val streetTypes = setOf("calle", "c", "cl", "avenida", "av", "avda", "paseo", "plaza", "pl", "pza", "camino", "carretera", "ctra", "urbanizacion", "urb", "de", "del", "la", "las", "los", "el")
private fun streetWords(s: String): Set<String> = Skill.key(s).split(Regex("[^\\p{Alnum}]+")).filter { it.isNotEmpty() && it !in streetTypes }.toSet()

/** True when the result can be added without anybody checking it (same rules as iOS). */
val RecognitionResult.isConfident: Boolean
    get() {
        val best = geocode?.takeIf { it.status == "ok" }?.best?.takeIf { it.score >= 0.75 } ?: return false
        fun corrected(field: String) = best.corrections.any { it.field == field }
        fun strangers(a: String?, b: String?): Boolean {
            if (a == null || b == null) return false
            val x = streetWords(a); val y = streetWords(b)
            return x.isNotEmpty() && y.isNotEmpty() && x.none { it in y }
        }
        // Same postal code, or the same town, when the label has them.
        if (fields.postalCode != null && best.postalCode != null && fields.postalCode != best.postalCode && !corrected("postalCode")) return false
        if (fields.postalCode == null && strangers(fields.city, best.city)) return false
        // The map must have found the street that was read (or say it corrected it).
        return corrected("street") || !strangers(fields.street, best.street)
    }

/** What the phone sends of a proof. Images in base64: the photo as JPEG, the signature as PNG. */
@Serializable
data class ProofUpload(val at: String, val addedAt: String? = null, val receivedBy: String? = null, val photo: String? = null, val signature: String? = null)

interface CompanyToolsBackend {
    suspend fun setSkills(id: String, member: String, skills: List<String>)
    suspend fun readSheet(id: String, file: ByteArray): List<ImportRowDto>
    suspend fun report(id: String, from: LocalDate, to: LocalDate): List<DriverReportDto>
    /** Without note or point, the door is forgotten. */
    suspend fun setDoor(routeId: String, deliveryId: String, note: String?, point: LatLng?): RouteDto
    suspend fun sendProof(routeId: String, deliveryId: String, p: ProofUpload)
    suspend fun proofImage(routeId: String, deliveryId: String, kind: ProofImage): ByteArray
    /** Page where the recipient follows the delivery. */
    suspend fun trackingLink(routeId: String, deliveryId: String): String
}

class RemoteCompanyTools(private val api: ApiClient) : CompanyToolsBackend {
    @Serializable private class Skills(val skills: List<String>)
    @Serializable private class SheetFile(val file: String)
    @Serializable private class SheetRows(val rows: List<ImportRowDto>)
    @Serializable private class Door(val note: String?, val point: LatLng?)
    @Serializable private class Link(val url: String)
    @Serializable private class Nothing

    private fun stop(route: String, delivery: String, rest: String) = "/api/routes/$route/deliveries/$delivery/$rest"

    override suspend fun setSkills(id: String, member: String, skills: List<String>) { api.send("PUT", "/api/companies/$id/members/$member/skills", json.encodeToString(Skills(skills))) }
    override suspend fun readSheet(id: String, file: ByteArray): List<ImportRowDto> =
        api.post<SheetRows, SheetFile>("/api/companies/$id/import", SheetFile(Base64.encodeToString(file, Base64.NO_WRAP))).rows
    override suspend fun report(id: String, from: LocalDate, to: LocalDate): List<DriverReportDto> = api.get("/api/companies/$id/report?from=$from&to=$to")
    override suspend fun setDoor(routeId: String, deliveryId: String, note: String?, point: LatLng?): RouteDto = api.put(stop(routeId, deliveryId, "door"), Door(note, point))
    override suspend fun sendProof(routeId: String, deliveryId: String, p: ProofUpload) { api.send("PUT", stop(routeId, deliveryId, "proof"), json.encodeToString(p)) }
    override suspend fun proofImage(routeId: String, deliveryId: String, kind: ProofImage): ByteArray = api.bytes(stop(routeId, deliveryId, "proof/${kind.name.lowercase()}"))
    override suspend fun trackingLink(routeId: String, deliveryId: String): String = api.post<Link, Nothing>(stop(routeId, deliveryId, "track"), Nothing()).url
}

// region App state

private val AppModel.shown: List<RouteDto> get() = listOfNotNull(companyDraft, route)

/** The company of a stop on screen; null when it is on the driver's own route. */
fun AppModel.companyOf(d: DeliveryDto): NamedRef? = shown.firstOrNull { it.id == d.routeId }?.company

/** The stop as it is now: a page keeps the one it was opened with. */
fun AppModel.fresh(d: DeliveryDto): DeliveryDto = shown.flatMap { it.deliveries }.firstOrNull { it.id == d.id } ?: d

/** The company pays: its drivers need no Pro to prove a delivery. */
fun AppModel.proves(company: NamedRef?): Boolean = store.isPro || company != null

data class KnownDoor(val note: String?, val point: LatLng?, val by: String? = null)

/** What is known of the door: from the team on a company route, from this phone on the driver's own. */
fun AppModel.door(d: DeliveryDto): KnownDoor =
    if (companyOf(d) != null) fresh(d).door.let { KnownDoor(it?.note, it?.point, it?.by) }
    else records.place(d.placeKey).let { KnownDoor(it?.note, it?.point) }

suspend fun AppModel.saveDoor(d: DeliveryDto, note: String?, point: LatLng?): Boolean {
    if (companyOf(d) == null) {
        records.update(d.placeKey) { it.copy(note = note, lat = point?.lat, lng = point?.lng) }
        return true
    }
    return try {
        val saved = backend.setDoor(d.routeId, d.id, note, point)
        // Only the doors: this phone may have marks the server hasn't received yet.
        val doors = saved.deliveries.associate { it.id to it.door }
        fun with(r: RouteDto) = r.copy(deliveries = r.deliveries.map { if (it.id in doors) it.copy(door = doors[it.id]) else it })
        companyDraft?.takeIf { it.id == saved.id }?.let { companyDraft = with(it) }
        route?.takeIf { it.id == saved.id }?.let { updateRoute(with(it)) }
        true
    } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.needsNetwork; false }
}

/** The usual text promises to send it later, which isn't true of everything. */
val Exception.needsNetwork: String? get() = if ((this as? ApiError)?.code == "OFFLINE") "Sin conexión. Inténtalo cuando vuelva la red." else message

/** Proofs of company routes go to the company when there is network, one by one. */
suspend fun AppModel.sendProofs() {
    if (sendingProofs || session == AppModel.Session.SIGNED_OUT) return
    sendingProofs = true
    try {
        val account = me?.user?.id
        while (true) {
            val p = records.proofs.values.filter { it.sendTo != null }.minByOrNull { it.at } ?: return
            try {
                backend.sendProof(p.sendTo!!, p.id, withContext(Dispatchers.IO) { records.upload(p) })
            } catch (e: ApiError) {
                // The route is gone, or it is no longer this driver's. Anything else is tried again later.
                if (e.code !in setOf("NOT_FOUND", "FORBIDDEN", "ROUTE_NOT_EDITABLE", "VALIDATION")) return
            }
            if (me?.user?.id != account) return
            if (!records.sent(p.id)) return
        }
    } catch (e: CancellationException) { throw e } catch (_: Exception) {
        // Tried again with the next refresh.
    } finally { sendingProofs = false }
}

/** The link for the recipient of a company stop. Without network, the message goes without it. */
suspend fun AppModel.trackingLink(d: DeliveryDto): String? = if (companyOf(d) == null) null else runCatching { backend.trackingLink(d.routeId, d.id) }.getOrNull()

// endregion

/** The company's copy of the proof of a stop. */
val DeliveryDto.sharedProof: DeliveryProof?
    get() = proof?.let { p ->
        DeliveryProof(id, p.at, p.addedAt, listOf(line1, line2).filter { it.isNotEmpty() }.joinToString(", "), recipientName, p.receivedBy, p.hasPhoto, p.hasSignature)
    }

/** In base64, no longer than 1024 px: it travels over the phone's network. */
internal fun Bitmap.travel(format: Bitmap.CompressFormat, quality: Int): String {
    val k = minOf(1f, 1024f / maxOf(width, height))
    val small = if (k == 1f) this else Bitmap.createScaledBitmap(this, (width * k).toInt().coerceAtLeast(1), (height * k).toInt().coerceAtLeast(1), true)
    return ByteArrayOutputStream().also { small.compress(format, quality, it) }.toByteArray().let { Base64.encodeToString(it, Base64.NO_WRAP) }
}
