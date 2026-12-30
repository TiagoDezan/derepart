package app.rutea.android.core

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.serialization.Serializable
import java.io.File
import java.text.Normalizer
import java.time.Duration
import java.time.Instant

/** Proof that a parcel was handed over. Photo and signature are files next to the index. */
@Serializable
data class DeliveryProof(
    /** The delivery. */
    val id: String,
    /** When it was handed over. */
    val at: String,
    /** Set when the proof was added after the delivery: the sheet says so. */
    val addedAt: String? = null,
    val address: String,
    val recipient: String? = null,
    val receivedBy: String? = null,
    val hasPhoto: Boolean = false,
    val hasSignature: Boolean = false,
    /** The company that gets a copy. */
    val company: String? = null,
    /** Its route, while the copy hasn't arrived. */
    val sendTo: String? = null,
)

/** What the driver learned about an address, for the next time. */
@Serializable
data class PlaceMemory(val note: String? = null, val lat: Double? = null, val lng: Double? = null, val visits: Int = 0) {
    val point: LatLng? get() = if (lat != null && lng != null) LatLng(lat, lng) else null

    companion object {
        private val common = setOf("calle", "avenida", "avda", "paseo", "plaza", "pza", "camino", "carretera", "ctra", "urbanizacion", "urb", "lugar", "del", "las", "los")

        private fun fold(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase().trim()

        /** The building: the flat is left out because the door and its code are the same. */
        fun key(street: String?, number: String?, postalCode: String?, city: String?): String? {
            if (street.isNullOrBlank()) return null
            val words = fold(street).split(Regex("[^\\p{Alnum}]+")).filter { it.length >= 3 && it !in common }
            val town = listOf(postalCode, city).firstOrNull { !it.isNullOrBlank() }.orEmpty()
            return listOf(words.joinToString(" ").ifEmpty { fold(street) }, fold(number.orEmpty()), fold(town)).joinToString("|")
        }
    }
}

val DeliveryDto.placeKey: String? get() = PlaceMemory.key(street, number, postalCode, city)
val NewDelivery.placeKey: String? get() = PlaceMemory.key(street, number, postalCode, city)

/** Proofs and address notes. They stay on this phone, in a folder for each account. */
class LocalRecords(private val root: File) {
    val proofs = mutableStateMapOf<String, DeliveryProof>()
    val places = mutableStateMapOf<String, PlaceMemory>()
    private var folder: File? = null

    /** null when signed out: nothing is shown, nothing is lost. */
    fun use(account: String?) {
        val f = account?.let { a -> File(root, "records/" + a.filter { it.isLetterOrDigit() || it == '-' }) }
        if (f == folder) return
        folder = f
        proofs.clear()
        places.clear()
        if (f == null) return
        f.mkdirs()
        runCatching { proofs.putAll(json.decodeFromString<Map<String, DeliveryProof>>(File(f, "proofs.json").readText())) }
        runCatching { places.putAll(json.decodeFromString<Map<String, PlaceMemory>>(File(f, "places.json").readText())) }
        val limit = Instant.now().minus(Duration.ofDays(PROOF_DAYS.toLong()))
        proofs.values.filter { (Fmt.parse(it.at) ?: Instant.now()) < limit }.forEach { remove(it.id) }
    }

    fun eraseAll() {
        folder?.let { it.deleteRecursively(); it.mkdirs() }
        proofs.clear()
        places.clear()
    }

    /** False when the phone could not write it (no space left): the driver must know. */
    fun save(proof: DeliveryProof, photo: Bitmap?, signature: Bitmap?): Boolean {
        val f = folder ?: return false
        return runCatching {
            photo?.let { b -> File(f, "${proof.id}-photo.jpg").outputStream().use { check(b.compress(Bitmap.CompressFormat.JPEG, 70, it)) } }
            signature?.let { b -> File(f, "${proof.id}-signature.png").outputStream().use { check(b.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
            val saved = proof.copy(hasPhoto = photo != null, hasSignature = signature != null)
            write("proofs.json", json.encodeToString(proofs.toMap() + (proof.id to saved)))
            proofs[proof.id] = saved
        }.isSuccess
    }

    fun photo(p: DeliveryProof): Bitmap? = if (p.hasPhoto) image("${p.id}-photo.jpg") else null
    fun signature(p: DeliveryProof): Bitmap? = if (p.hasSignature) image("${p.id}-signature.png") else null

    fun upload(p: DeliveryProof) = ProofUpload(
        p.at, p.addedAt, p.receivedBy?.take(120), photo(p)?.travel(Bitmap.CompressFormat.JPEG, 60), signature(p)?.travel(Bitmap.CompressFormat.PNG, 100),
    )

    /** False when it could not be written: sending it again and again would never end. */
    fun sent(id: String): Boolean {
        val p = proofs[id] ?: return true
        proofs[id] = p.copy(sendTo = null)
        return runCatching { write("proofs.json", json.encodeToString(proofs.toMap())) }.isSuccess
    }

    fun remove(id: String) {
        if (proofs.remove(id) == null) return
        folder?.let { File(it, "$id-photo.jpg").delete(); File(it, "$id-signature.png").delete() }
        runCatching { write("proofs.json", json.encodeToString(proofs.toMap())) }
    }

    fun place(key: String?): PlaceMemory? = key?.let { places[it] }

    fun update(key: String?, change: (PlaceMemory) -> PlaceMemory) {
        if (key == null || folder == null) return
        places[key] = change(places[key] ?: PlaceMemory())
        runCatching { write("places.json", json.encodeToString(places.toMap())) }
    }

    private fun image(name: String): Bitmap? = folder?.let { BitmapFactory.decodeFile(File(it, name).path) }

    /** Through a second file, so that a full disk never leaves half an index. */
    private fun write(name: String, text: String) {
        val f = folder ?: return
        val tmp = File(f, "$name.tmp")
        tmp.writeText(text)
        check(tmp.renameTo(File(f, name)))
    }

    companion object {
        /** Same period the server keeps names and phones. */
        const val PROOF_DAYS = 90
    }
}
